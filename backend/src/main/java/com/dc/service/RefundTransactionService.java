package com.dc.service;

import com.dc.mapper.AfterSaleCaseMapper;
import com.dc.mapper.OutboxEventMapper;
import com.dc.mapper.RefundMapper;
import com.dc.dto.AfterSaleCaseView;
import com.dc.dto.RefundReceipt;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundTransactionService {
    public static final int MAX_ATTEMPTS = 5;
    public record Job(long eventId, long caseId, String refundNo, long amount, String currency, int attempt, String lease) { }

    private final RefundMapper refunds;
    private final OutboxEventMapper outbox;
    private final AfterSaleCaseMapper caseMapper;
    private final AfterSaleService cases;
    private final Clock clock;

    public RefundTransactionService(RefundMapper refunds, OutboxEventMapper outbox, AfterSaleCaseMapper caseMapper,
                                    AfterSaleService cases, Clock clock) {
        this.refunds = refunds;
        this.outbox = outbox;
        this.caseMapper = caseMapper;
        this.cases = cases;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<Job> claim() {
        Instant now = clock.instant();
        String lease = UUID.randomUUID().toString();
        // Plain InnoDB FOR UPDATE supports MySQL 5.7. Lock only the outbox row.
        OutboxEventMapper.Candidate next = outbox.lockNext(now);
        if (next == null) return Optional.empty();
        int attempt = next.attempts() + 1;
        outbox.claim(lease, now.plusSeconds(30), attempt, next.eventId());
        RefundMapper.Instruction instruction = refunds.instruction(next.caseId());
        return Optional.of(new Job(next.eventId(), next.caseId(), instruction.refundNo(),
                instruction.amount(), instruction.currency(), attempt, lease));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void complete(Job job, RefundReceipt receipt) {
        if (!receipt.matches(job.amount(), job.currency())) {
            review(job, "LEDGER_MISMATCH");
            return;
        }
        if (!finishLease(job, "DONE")) return;
        setCase(job, "REFUNDED");
        refunds.succeeded(job.caseId(), receipt.reference());
        AfterSaleCaseView state = cases.view(job.caseId());
        cases.audit(job.caseId(), null, "REFUND_PENDING", "REFUNDED", null);
        cases.emit(job.caseId(), "RefundSucceeded", state.version(), "READY");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retry(Job job, String code) {
        long backoff = Math.min(60, 1L << Math.min(job.attempt(), 6));
        int changed = outbox.retry(job.eventId(), job.lease(), clock.instant().plusSeconds(backoff));
        if (changed != 0) refunds.lastError(job.caseId(), code);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void review(Job job, String code) {
        if (!finishLease(job, "REVIEW")) return;
        setCase(job, "REFUND_REVIEW");
        refunds.review(job.caseId(), code);
        AfterSaleCaseView state = cases.view(job.caseId());
        cases.audit(job.caseId(), null, "REFUND_PENDING", "REFUND_REVIEW", code);
        cases.emit(job.caseId(), "RefundNeedsReview", state.version(), "READY");
    }

    private boolean finishLease(Job job, String state) {
        return outbox.finishLease(job.eventId(), job.lease(), state) == 1;
    }

    private void setCase(Job job, String state) {
        if (caseMapper.setCase(job.caseId(), state) != 1) throw new IllegalStateException("Refund case is not pending");
    }
}
