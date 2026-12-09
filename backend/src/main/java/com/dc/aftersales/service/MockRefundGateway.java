package com.dc.aftersales.service;

import com.dc.aftersales.dao.MockLedgerMapper;
import com.dc.aftersales.dto.RefundReceipt;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class MockRefundGateway {
    private final MockLedgerMapper ledger;
    private final Clock clock;
    public MockRefundGateway(MockLedgerMapper ledger, Clock clock) { this.ledger = ledger; this.clock = clock; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RefundReceipt execute(String number, long amount, String currency) {
        if (amount <= 0) throw new IllegalArgumentException("Refund amount must be positive");
        ledger.record(number, amount, currency, "SIM-" + UUID.randomUUID(), clock.instant());
        RefundReceipt receipt = lookup(number).orElseThrow();
        if (!receipt.matches(amount, currency)) throw new IllegalStateException("Refund request does not match original ledger");
        return receipt;
    }

    public Optional<RefundReceipt> lookup(String number) {
        return Optional.ofNullable(ledger.receipt(number));
    }
}
