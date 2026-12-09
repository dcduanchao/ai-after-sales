package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import lombok.Data;

/**
 * 接口幂等记录
 * @TableName idempotency_record
 */
@Data
public class IdempotencyRecord implements Serializable {
    /**
     * 幂等记录自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 请求所属用户主键
     */
    private Long actorId;

    /**
     * 需要防重的操作编码
     */
    private String operationName;

    /**
     * 调用方传入的幂等键
     */
    private String requestKey;

    /**
     * SHA-256 请求摘要
     */
    private String requestHash;

    /**
     * 请求对应的售后工单主键
     */
    private Long caseId;

    private static final long serialVersionUID = 1L;
}
