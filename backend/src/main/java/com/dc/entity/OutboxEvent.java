package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 事务 Outbox 事件
 * @TableName outbox_event
 */
@Data
public class OutboxEvent implements Serializable {
    /**
     * 事件自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 业务聚合主键（本项目为工单 ID）
     */
    private Long aggregateId;

    /**
     * 事件类型
     */
    private String eventType;

    /**
     * 产生事件时的聚合版本
     */
    private Long aggregateVersion;

    /**
     * 事件投递状态
     */
    private String status;

    /**
     * 当前 Worker 的租约令牌
     */
    private String leaseToken;

    /**
     * Worker 租约到期时间（UTC）
     */
    private Date leaseUntil;

    /**
     * 已领取尝试次数
     */
    private Integer attempts;

    /**
     * 允许下次执行时间（UTC）
     */
    private Date nextAttemptAt;

    private static final long serialVersionUID = 1L;
}
