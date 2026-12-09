package com.dc.aftersales.aftersales;

import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.worker.enabled", havingValue = "true", matchIfMissing = true)
public class RefundWorker {
    private final RefundTransactions transactions;
    private final MockRefundGateway gateway;

    public RefundWorker(RefundTransactions transactions, MockRefundGateway gateway) {
        this.transactions = transactions;
        this.gateway = gateway;
    }

    @Scheduled(fixedDelayString = "${app.worker.delay-ms:500}")
    public void tick() {
        Optional<RefundTransactions.Job> pending = transactions.claim();
        if (pending.isEmpty()) return;
        RefundTransactions.Job job = pending.get();
        MockRefundGateway.Receipt receipt;
        try {
            Optional<MockRefundGateway.Receipt> known = gateway.lookup(job.refundNo());
            if (known.isPresent()) {
                receipt = known.get();
            } else if (job.attempt() > RefundTransactions.MAX_ATTEMPTS) {
                transactions.review(job, "RETRY_EXHAUSTED");
                return;
            } else {
                receipt = gateway.execute(job.refundNo(), job.amount(), job.currency());
            }
        } catch (TransientDataAccessException temporary) {
            // The next claim checks the ledger first, including the last reconciliation-only claim.
            if (job.attempt() <= RefundTransactions.MAX_ATTEMPTS) transactions.retry(job, "TEMPORARY_GATEWAY_ERROR");
            else transactions.review(job, "GATEWAY_RESULT_UNKNOWN");
            return;
        } catch (RuntimeException unknown) {
            // An exception is not evidence that money did not move.
            if (job.attempt() <= RefundTransactions.MAX_ATTEMPTS) transactions.retry(job, "GATEWAY_RESULT_UNKNOWN");
            else transactions.review(job, "GATEWAY_RESULT_UNKNOWN");
            return;
        }
        transactions.complete(job, receipt);
    }
}
