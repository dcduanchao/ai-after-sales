package com.dc.mapper;

import com.dc.entity.OutboxEvent;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.time.Instant;
import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【outbox_event(事务 Outbox 事件)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.OutboxEvent
*/
public interface OutboxEventMapper extends BaseMapper<OutboxEvent> {
    record Candidate(long eventId, long caseId, int attempts) { }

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
}
