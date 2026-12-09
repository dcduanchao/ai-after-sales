package com.dc.aftersales.aftersales;

import java.time.Instant;
import org.apache.ibatis.annotations.*;

@Mapper
public interface RefundMapper {
    record Candidate(long eventId, long caseId, int attempts) { }
    record Instruction(String refundNo, long amount, String currency) { }

    @Select("""
            SELECT e.id,e.aggregate_id,e.attempts FROM outbox_event e
            WHERE e.event_type='RefundRequested'
              AND ((e.status='READY' AND e.next_attempt_at<=#{now})
                OR (e.status='CLAIMED' AND e.lease_until<=#{now}))
            ORDER BY e.id LIMIT 1 FOR UPDATE
            """)
    Candidate lockNext(@Param("now") Instant now);

    @Update("""
            UPDATE outbox_event SET status='CLAIMED',lease_token=#{lease},lease_until=#{until},attempts=#{attempt}
            WHERE id=#{id}
            """)
    void claim(@Param("lease") String lease, @Param("until") Instant until, @Param("attempt") int attempt, @Param("id") long id);

    @Select("""
            SELECT r.refund_no,c.amount_minor,c.currency
            FROM refund r JOIN after_sale_case c ON c.id=r.case_id WHERE c.id=#{id}
            """)
    Instruction instruction(@Param("id") long id);

    @Update("""
            UPDATE outbox_event SET status='READY',lease_token=NULL,lease_until=NULL,next_attempt_at=#{next}
            WHERE id=#{event} AND status='CLAIMED' AND lease_token=#{token}
            """)
    int retry(@Param("event") long event, @Param("token") String token, @Param("next") Instant next);

    @Update("""
            UPDATE outbox_event SET status=#{status},lease_token=NULL,lease_until=NULL
            WHERE id=#{event} AND status='CLAIMED' AND lease_token=#{token}
            """)
    int finishLease(@Param("event") long event, @Param("token") String token, @Param("status") String status);

    @Update("UPDATE after_sale_case SET status=#{state},version=version+1 WHERE id=#{id} AND status='REFUND_PENDING'")
    int setCase(@Param("id") long id, @Param("state") String state);

    @Update("UPDATE refund SET status='SUCCEEDED',gateway_reference=#{ref},last_error=NULL WHERE case_id=#{id}")
    void succeeded(@Param("id") long id, @Param("ref") String reference);

    @Update("UPDATE refund SET status='REVIEW',last_error=#{code} WHERE case_id=#{id}")
    void review(@Param("id") long id, @Param("code") String code);

    @Update("UPDATE refund SET last_error=#{code} WHERE case_id=#{id}")
    void lastError(@Param("id") long id, @Param("code") String code);
}
