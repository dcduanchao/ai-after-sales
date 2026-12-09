package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 售后工单
 * @TableName after_sale_case
 */
@Data
public class AfterSaleCase implements Serializable {
    /**
     * 售后工单自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 关联订单明细主键
     */
    private Long orderItemId;

    /**
     * 所属店铺主键
     */
    private Long storeId;

    /**
     * 申请客户用户主键
     */
    private Long buyerId;

    /**
     * 申请原因编码
     */
    private String reasonCode;

    /**
     * 客户备注
     */
    private String remark;

    /**
     * 工单状态
     */
    private String status;

    /**
     * 整行退款金额（最小货币单位）
     */
    private Long amountMinor;

    /**
     * ISO 4217 币种代码
     */
    private String currency;

    /**
     * 提交时采用的售后规则版本
     */
    private String ruleVersion;

    /**
     * 用于审批并发校验的版本号
     */
    private Long version;

    /**
     * 工单提交时间（UTC）
     */
    private Date createdAt;

    private static final long serialVersionUID = 1L;
}
