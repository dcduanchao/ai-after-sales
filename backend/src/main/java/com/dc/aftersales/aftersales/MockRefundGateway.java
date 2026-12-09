package com.dc.aftersales.aftersales;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class MockRefundGateway {
    public record Receipt(String reference, long amountMinor, String currency) {
        public boolean matches(long amount, String code) {
            return amountMinor == amount && currency.equals(code);
        }
    }

    private final MockLedgerMapper ledger;
    private final Clock clock;
    public MockRefundGateway(MockLedgerMapper ledger, Clock clock) { this.ledger = ledger; this.clock = clock; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Receipt execute(String number, long amount, String currency) {
        if (amount <= 0) throw new IllegalArgumentException("Refund amount must be positive");
        ledger.record(number, amount, currency, "SIM-" + UUID.randomUUID(), clock.instant());
        Receipt receipt = lookup(number).orElseThrow();
        if (!receipt.matches(amount, currency)) throw new IllegalStateException("Refund request does not match original ledger");
        return receipt;
    }

    public Optional<Receipt> lookup(String number) {
        return Optional.ofNullable(ledger.receipt(number));
    }
}
