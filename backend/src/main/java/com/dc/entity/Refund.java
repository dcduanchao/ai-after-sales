package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import lombok.Data;

/**
 * 退款记录
 * @TableName refund
 */
@Data
public class Refund implements Serializable {
    /**
     * 退款记录自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 关联售后工单主键
     */
    private Long caseId;

    /**
     * 全局唯一退款业务号，也是网关防重键
     */
    private String refundNo;

    /**
     * 退款执行状态
     */
    private String status;

    /**
     * 模拟网关生成的流水号
     */
    private String gatewayReference;

    /**
     * 最近一次失败或待核查的原因编码
     */
    private String lastError;

    private static final long serialVersionUID = 1L;
}
