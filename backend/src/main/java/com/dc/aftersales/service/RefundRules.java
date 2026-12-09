package com.dc.aftersales.service;

import java.time.Duration;
import java.time.Instant;

final class RefundRules {
    static final int WINDOW_DAYS = 7;
    static final String VERSION = "DEMO_REFUND_V1";
    private RefundRules() { }

    static String reason(Instant signedAt, Instant now, long paidMinor) {
        if (signedAt == null || signedAt.isAfter(now)) return "NOT_DELIVERED";
        if (!now.isBefore(signedAt.plus(Duration.ofDays(WINDOW_DAYS)))) return "REFUND_WINDOW_EXPIRED";
        if (paidMinor <= 0) return "NO_REFUNDABLE_AMOUNT";
        return null;
    }
}
