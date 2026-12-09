package com.dc.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import java.io.Serializable;
import java.util.Date;
import lombok.Data;

/**
 * 售后状态审计
 * @TableName audit_log
 */
@Data
public class AuditLog implements Serializable {
    /**
     * 审计日志自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 业务聚合主键（本项目为工单 ID）
     */
    private Long aggregateId;

    /**
     * 操作者用户主键，NULL 表示系统
     */
    private Long actorId;

    /**
     * 变更前的工单状态
     */
    private String stateBefore;

    /**
     * 变更后的工单状态
     */
    private String stateAfter;

    /**
     * 拒绝原因或异常说明
     */
    private String reason;

    /**
     * 用于排查问题的追踪标识
     */
    private String traceId;

    /**
     * 审计记录时间（UTC）
     */
    private Date createdAt;

    private static final long serialVersionUID = 1L;
}
