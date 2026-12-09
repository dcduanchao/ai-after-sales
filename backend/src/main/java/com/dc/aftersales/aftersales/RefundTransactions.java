package com.dc.aftersales.aftersales;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundTransactions {
    static final int MAX_ATTEMPTS = 5;
    private record Candidate(long eventId, long caseId, int attempt) { }
    record Job(long eventId, long caseId, String refundNo, long amount, String currency, int attempt, String lease) { }

    private final JdbcClient jdbc;
    private final AfterSaleService cases;
    private final Clock clock;

    public RefundTransactions(JdbcClient jdbc, AfterSaleService cases, Clock clock) {
        this.jdbc = jdbc;
        this.cases = cases;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<Job> claim() {
        Instant now = clock.instant();
        String lease = UUID.randomUUID().toString();
        // Plain InnoDB FOR UPDATE supports MySQL 5.7. Lock only the outbox row.
        // Competing workers can wait briefly; the gateway runs after this transaction commits.
        Optional<Candidate> candidate = jdbc.sql("""
                SELECT e.id,e.aggregate_id,e.attempts FROM outbox_event e
                WHERE e.event_type='RefundRequested'
                  AND ((e.status='READY' AND e.next_attempt_at<=:now)
                    OR (e.status='CLAIMED' AND e.lease_until<=:now))
                ORDER BY e.id LIMIT 1 FOR UPDATE
                """).param("now", Timestamp.from(now))
                .query((rs, row) -> new Candidate(rs.getLong(1), rs.getLong(2), rs.getInt(3) + 1)).optional();
        if (candidate.isEmpty()) return Optional.empty();
        Candidate next = candidate.get();
        jdbc.sql("""
                UPDATE outbox_event SET status='CLAIMED',lease_token=:token,lease_until=:until,attempts=:attempt
                WHERE id=:id
                """).param("token", lease).param("until", Timestamp.from(now.plusSeconds(30)))
                .param("attempt", next.attempt()).param("id", next.eventId()).update();
        return Optional.of(jdbc.sql("""
                SELECT r.refund_no,c.amount_minor,c.currency
                FROM refund r JOIN after_sale_case c ON c.id=r.case_id WHERE c.id=:id
                """).param("id", next.caseId())
                .query((rs, row) -> new Job(next.eventId(), next.caseId(), rs.getString(1),
                        rs.getLong(2), rs.getString(3), next.attempt(), lease)).single());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void complete(Job job, MockRefundGateway.Receipt receipt) {
        if (!receipt.matches(job.amount(), job.currency())) {
            review(job, "LEDGER_MISMATCH");
            return;
        }
        if (!finishLease(job, "DONE")) return;
        setCase(job, "REFUNDED");
        jdbc.sql("UPDATE refund SET status='SUCCEEDED',gateway_reference=:ref,last_error=NULL WHERE case_id=:id")
                .param("ref", receipt.reference()).param("id", job.caseId()).update();
        AfterSaleService.CaseView state = cases.view(job.caseId());
        cases.audit(job.caseId(), null, "REFUND_PENDING", "REFUNDED", null);
        cases.emit(job.caseId(), "RefundSucceeded", state.version(), "READY");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retry(Job job, String code) {
        long backoff = Math.min(60, 1L << Math.min(job.attempt(), 6));
        int changed = jdbc.sql("""
                UPDATE outbox_event SET status='READY',lease_token=NULL,lease_until=NULL,next_attempt_at=:next
                WHERE id=:event AND status='CLAIMED' AND lease_token=:token
                """).param("event", job.eventId()).param("token", job.lease())
                .param("next", Timestamp.from(clock.instant().plusSeconds(backoff))).update();
        if (changed != 0) jdbc.sql("UPDATE refund SET last_error=:code WHERE case_id=:id")
                .param("code", code).param("id", job.caseId()).update();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void review(Job job, String code) {
        if (!finishLease(job, "REVIEW")) return;
        setCase(job, "REFUND_REVIEW");
        jdbc.sql("UPDATE refund SET status='REVIEW',last_error=:code WHERE case_id=:id")
                .param("code", code).param("id", job.caseId()).update();
        AfterSaleService.CaseView state = cases.view(job.caseId());
        cases.audit(job.caseId(), null, "REFUND_PENDING", "REFUND_REVIEW", code);
        cases.emit(job.caseId(), "RefundNeedsReview", state.version(), "READY");
    }

    private boolean finishLease(Job job, String state) {
        return jdbc.sql("""
                UPDATE outbox_event SET status=:state,lease_token=NULL,lease_until=NULL
                WHERE id=:event AND status='CLAIMED' AND lease_token=:token
                """).param("state", state).param("event", job.eventId()).param("token", job.lease()).update() == 1;
    }

    private void setCase(Job job, String state) {
        int changed = jdbc.sql("""
                UPDATE after_sale_case SET status=:state,version=version+1 WHERE id=:id AND status='REFUND_PENDING'
                """).param("state", state).param("id", job.caseId()).update();
        if (changed != 1) throw new IllegalStateException("Refund case is not pending");
    }
}
