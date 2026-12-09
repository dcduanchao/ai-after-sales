package com.dc.aftersales.aftersales;

import java.time.Duration;
import java.time.Instant;

final class RefundRules {
    static final String VERSION = "DEMO_REFUND_V1";
    private RefundRules() { }

    static String reason(Instant signedAt, Instant now, long paidMinor) {
        if (signedAt == null || signedAt.isAfter(now)) return "NOT_DELIVERED";
        if (!now.isBefore(signedAt.plus(Duration.ofDays(7)))) return "REFUND_WINDOW_EXPIRED";
        if (paidMinor <= 0) return "NO_REFUNDABLE_AMOUNT";
        return null;
    }
}
