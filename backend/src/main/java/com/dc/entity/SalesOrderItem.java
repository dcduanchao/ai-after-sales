package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 销售订单明细
 * @TableName sales_order_item
 */
@Data
public class SalesOrderItem implements Serializable {
    /**
     * 订单明细主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属订单主键
     */
    private Long orderId;

    /**
     * 商品快照名称
     */
    private String productName;

    /**
     * 实付金额（最小货币单位）
     */
    private Long paidMinor;

    /**
     * ISO 4217 币种代码
     */
    private String currency;

    /**
     * 签收时间（UTC），NULL 表示未签收
     */
    private Date signedAt;

    private static final long serialVersionUID = 1L;
}
