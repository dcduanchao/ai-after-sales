package com.dc.mapper;

import com.dc.entity.AfterSaleCase;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import com.dc.dto.AfterSaleCaseView;
import java.util.List;
import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【after_sale_case(售后工单)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.AfterSaleCase
*/
public interface AfterSaleCaseMapper extends BaseMapper<AfterSaleCase> {
    record DecisionTarget(String status, long version) { }

    String VIEW = """
            SELECT c.id,c.status,c.version,c.order_item_id,c.amount_minor,c.currency,r.refund_no,
                (SELECT a.reason FROM audit_log a WHERE a.aggregate_id=c.id AND a.state_after='REJECTED'
                 ORDER BY a.id DESC LIMIT 1) decision_reason
            FROM after_sale_case c LEFT JOIN refund r ON r.case_id=c.id
            """;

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

    @Select(VIEW + " WHERE c.id=#{id}")
    AfterSaleCaseView view(@Param("id") long id);

    @Select("""
            SELECT status FROM after_sale_case WHERE order_item_id=#{item}
            AND status IN ('SUBMITTED','REFUND_PENDING','REFUND_REVIEW','REFUNDED')
            ORDER BY CASE WHEN status='REFUNDED' THEN 0 ELSE 1 END LIMIT 1
            """)
    String blockingStatus(@Param("item") long item);

    @Update("UPDATE after_sale_case SET status=#{state},version=version+1 WHERE id=#{id} AND status='REFUND_PENDING'")
    int setCase(@Param("id") long id, @Param("state") String state);
}
