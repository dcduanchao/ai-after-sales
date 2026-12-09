package com.dc.aftersales.aftersales;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RefundRulesTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");

    @Test
    void signedThreeDaysAgoIsEligible() {
        assertNull(RefundRules.reason(NOW.minus(Duration.ofDays(3)), NOW, 299900));
    }

    @Test
    void observesExclusiveCutoff() {
        Instant cutoff = NOW.minus(Duration.ofDays(7));
        assertNull(RefundRules.reason(cutoff.plusMillis(1), NOW, 1));
        assertEquals("REFUND_WINDOW_EXPIRED", RefundRules.reason(cutoff, NOW, 1));
    }

    @Test
    void rejectsMissingOrFutureDelivery() {
        assertEquals("NOT_DELIVERED", RefundRules.reason(null, NOW, 1));
        assertEquals("NOT_DELIVERED", RefundRules.reason(NOW.plusSeconds(1), NOW, 1));
    }

    @Test
    void rejectsNoPaidAmount() {
        assertEquals("NO_REFUNDABLE_AMOUNT", RefundRules.reason(NOW, NOW, 0));
    }
}
