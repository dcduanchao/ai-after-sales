package com.dc.aftersales.dao;

import com.dc.aftersales.dto.AfterSaleCaseView;
import com.dc.aftersales.entity.CaseRow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AfterSaleMapper extends BaseMapper<CaseRow> {
    record Idempotency(String hash, Long caseId) { }
    record DecisionTarget(String status, long version) { }

    String VIEW = """
            SELECT c.id,c.status,c.version,c.order_item_id,c.amount_minor,c.currency,r.refund_no,
                (SELECT a.reason FROM audit_log a WHERE a.aggregate_id=c.id AND a.state_after='REJECTED'
                 ORDER BY a.id DESC LIMIT 1) decision_reason
            FROM after_sale_case c LEFT JOIN refund r ON r.case_id=c.id
            """;

    @Insert("""
            INSERT INTO idempotency_record(actor_id,operation_name,request_key,request_hash)
            VALUES (#{actor},'SUBMIT',#{key},#{hash}) ON DUPLICATE KEY UPDATE request_key=request_key
            """)
    void reserve(@Param("actor") long actor, @Param("key") String key, @Param("hash") String hash);

    @Select("""
            SELECT request_hash,case_id FROM idempotency_record
            WHERE actor_id=#{actor} AND operation_name='SUBMIT' AND request_key=#{key} FOR UPDATE
            """)
    Idempotency lockIdempotency(@Param("actor") long actor, @Param("key") String key);

    @Update("""
            UPDATE idempotency_record SET case_id=#{id} WHERE actor_id=#{actor}
                AND operation_name='SUBMIT' AND request_key=#{key}
            """)
    void link(@Param("id") long id, @Param("actor") long actor, @Param("key") String key);

    @Select(VIEW + " WHERE c.id=#{id} AND c.buyer_id=#{buyer}")
    AfterSaleCaseView findMine(@Param("id") long id, @Param("buyer") long buyer);

    @Select(VIEW + " WHERE c.buyer_id=#{buyer} ORDER BY c.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<AfterSaleCaseView> listMine(@Param("buyer") long buyer, @Param("offset") int offset, @Param("limit") int limit);

    @Select("<script>" + VIEW + """
            WHERE EXISTS (SELECT 1 FROM user_store_role s WHERE s.user_id=#{staff}
                AND s.store_id=c.store_id AND s.role_name='STAFF')
            <if test="status != null">AND c.status=#{status}</if>
            ORDER BY c.id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AfterSaleCaseView> listStaff(@Param("staff") long staff, @Param("status") String status,
                                            @Param("offset") int offset, @Param("limit") int limit);

    @Select("""
            SELECT c.status,c.version FROM after_sale_case c WHERE c.id=#{id}
            AND EXISTS (SELECT 1 FROM user_store_role r WHERE r.user_id=#{actor}
                         AND r.store_id=c.store_id AND r.role_name='STAFF') FOR UPDATE
            """)
    DecisionTarget lockForDecision(@Param("id") long id, @Param("actor") long actor);

    @Update("""
            UPDATE after_sale_case SET status=#{status},version=version+1
            WHERE id=#{id} AND version=#{version} AND status='SUBMITTED'
            """)
    int decide(@Param("status") String status, @Param("id") long id, @Param("version") long version);

    @Insert("INSERT INTO refund(case_id,refund_no,status) VALUES (#{id},#{number},'PENDING')")
    void createRefund(@Param("id") long id, @Param("number") String number);

    @Insert("""
            INSERT INTO audit_log(aggregate_id,actor_id,state_before,state_after,reason,trace_id,created_at)
            VALUES(#{id},#{actor,jdbcType=BIGINT},#{old,jdbcType=VARCHAR},#{state},#{reason,jdbcType=VARCHAR},#{trace},#{now})
            """)
    void audit(@Param("id") long id, @Param("actor") Long actor, @Param("old") String old,
               @Param("state") String state, @Param("reason") String reason, @Param("trace") String trace,
               @Param("now") Instant now);

    @Insert("""
            INSERT INTO outbox_event(aggregate_id,event_type,aggregate_version,status,next_attempt_at)
            VALUES(#{id},#{type},#{version},#{status},#{now})
            """)
    void emit(@Param("id") long id, @Param("type") String type, @Param("version") long version,
              @Param("status") String status, @Param("now") Instant now);

    @Select(VIEW + " WHERE c.id=#{id}")
    AfterSaleCaseView view(@Param("id") long id);

    @Select("""
            SELECT status FROM after_sale_case WHERE order_item_id=#{item}
            AND status IN ('SUBMITTED','REFUND_PENDING','REFUND_REVIEW','REFUNDED')
            ORDER BY CASE WHEN status='REFUNDED' THEN 0 ELSE 1 END LIMIT 1
            """)
    String blockingStatus(@Param("item") long item);
}
