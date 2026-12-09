package com.dc.aftersales.dao;

import com.dc.aftersales.dto.RefundReceipt;
import java.time.Instant;
import org.apache.ibatis.annotations.*;

@Mapper
public interface MockLedgerMapper {
    @Insert("""
            INSERT INTO mock_refund_ledger(refund_no,amount_minor,currency,gateway_reference,created_at)
            VALUES(#{no},#{amount},#{currency},#{ref},#{now}) ON DUPLICATE KEY UPDATE refund_no=refund_no
            """)
    void record(@Param("no") String no, @Param("amount") long amount, @Param("currency") String currency,
                @Param("ref") String reference, @Param("now") Instant now);

    @Select("SELECT gateway_reference,amount_minor,currency FROM mock_refund_ledger WHERE refund_no=#{no}")
    RefundReceipt receipt(@Param("no") String number);
}
