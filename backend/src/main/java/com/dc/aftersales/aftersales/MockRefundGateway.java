package com.dc.aftersales.aftersales;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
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

    private final JdbcClient jdbc;
    private final Clock clock;
    public MockRefundGateway(JdbcClient jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Receipt execute(String number, long amount, String currency) {
        if (amount <= 0) throw new IllegalArgumentException("Refund amount must be positive");
        jdbc.sql("""
                INSERT INTO mock_refund_ledger(refund_no,amount_minor,currency,gateway_reference,created_at)
                VALUES(:no,:amount,:currency,:ref,:now) ON DUPLICATE KEY UPDATE refund_no=refund_no
                """).param("no", number).param("amount", amount).param("currency", currency)
                .param("ref", "SIM-" + UUID.randomUUID()).param("now", Timestamp.from(clock.instant())).update();
        Receipt receipt = lookup(number).orElseThrow();
        if (!receipt.matches(amount, currency)) throw new IllegalStateException("Refund request does not match original ledger");
        return receipt;
    }

    public java.util.Optional<Receipt> lookup(String number) {
        return jdbc.sql("SELECT gateway_reference,amount_minor,currency FROM mock_refund_ledger WHERE refund_no=:no")
                .param("no", number).query((rs, row) -> new Receipt(rs.getString(1), rs.getLong(2), rs.getString(3))).optional();
    }
}
