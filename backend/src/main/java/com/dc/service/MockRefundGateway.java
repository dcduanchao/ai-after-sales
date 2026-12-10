package com.dc.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dc.entity.MockRefundLedger;
import com.dc.mapper.MockRefundLedgerMapper;
import com.dc.dto.RefundReceipt;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class MockRefundGateway implements RefundGateway {
    private final MockRefundLedgerMapper ledger;
    private final Clock clock;
    public MockRefundGateway(MockRefundLedgerMapper ledger, Clock clock) { this.ledger = ledger; this.clock = clock; }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public RefundReceipt execute(String number, long amount, String currency) {
        if (amount <= 0) throw new IllegalArgumentException("Refund amount must be positive");
        ledger.record(number, amount, currency, "SIM-" + UUID.randomUUID(), clock.instant());
        RefundReceipt receipt = lookup(number).orElseThrow();
        if (!receipt.matches(amount, currency)) throw new IllegalStateException("Refund request does not match original ledger");
        return receipt;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public Optional<RefundReceipt> lookup(String number) {
        MockRefundLedger receipt = ledger.selectOne(Wrappers.<MockRefundLedger>lambdaQuery()
                .eq(MockRefundLedger::getRefundNo, number));
        return Optional.ofNullable(receipt)
                .map(row -> new RefundReceipt(row.getGatewayReference(), row.getAmountMinor(), row.getCurrency()));
    }
}
