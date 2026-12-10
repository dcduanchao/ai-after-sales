package com.dc.service;

import com.dc.dto.RefundReceipt;
import java.util.Optional;

/**
 * Refund provider boundary. The same refundNo must never move funds twice, even after a timeout.
 * A missing receipt means only that settlement has not been observed; a timeout is not a rejection.
 * A provider must bound lookup/execute latency and persist its idempotency key independently.
 */
public interface RefundGateway {
    Optional<RefundReceipt> lookup(String refundNo);

    RefundReceipt execute(String refundNo, long amount, String currency);
}
