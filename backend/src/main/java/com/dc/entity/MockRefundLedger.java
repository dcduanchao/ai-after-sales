package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 模拟退款网关台账
 * @TableName mock_refund_ledger
 */
@Data
public class MockRefundLedger implements Serializable {
    /**
     * 模拟退款台账自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 唯一退款业务号
     */
    private String refundNo;

    /**
     * 实际模拟退款金额（最小货币单位）
     */
    private Long amountMinor;

    /**
     * ISO 4217 币种代码
     */
    private String currency;

    /**
     * 模拟网关唯一流水号
     */
    private String gatewayReference;

    /**
     * 网关确认时间（UTC）
     */
    private Date createdAt;

    private static final long serialVersionUID = 1L;
}
