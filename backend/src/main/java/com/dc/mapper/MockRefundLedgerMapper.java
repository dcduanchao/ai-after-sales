package com.dc.mapper;

import com.dc.entity.MockRefundLedger;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.time.Instant;
import org.apache.ibatis.annotations.*;

/**
* @author duan
* @description 针对表【mock_refund_ledger(模拟退款网关台账)】的数据库操作Mapper
* @createDate 2026-12-09 17:29:52
* @Entity com.dc.entity.MockRefundLedger
*/
public interface MockRefundLedgerMapper extends BaseMapper<MockRefundLedger> {
    @Insert("""
            INSERT INTO mock_refund_ledger(refund_no,amount_minor,currency,gateway_reference,created_at)
            VALUES(#{no},#{amount},#{currency},#{ref},#{now}) ON DUPLICATE KEY UPDATE refund_no=refund_no
            """)
    void record(@Param("no") String no, @Param("amount") long amount, @Param("currency") String currency,
                @Param("ref") String reference, @Param("now") Instant now);
}
