-- MySQL 5.7.44 / InnoDB。请先选中新的专用空库，再手动执行本文件。
-- 这是新库建表脚本，不是升级脚本；不要对已有表覆盖执行。

CREATE TABLE store (
 id BIGINT PRIMARY KEY COMMENT '店铺主键',
 name VARCHAR(120) NOT NULL COMMENT '店铺名称'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='店铺';
CREATE TABLE app_user (
 id BIGINT PRIMARY KEY COMMENT '用户主键',
 username VARCHAR(80) NOT NULL UNIQUE COMMENT '登录用户名',
 password_hash VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码哈希',
 enabled BOOLEAN NOT NULL DEFAULT TRUE COMMENT '是否允许登录'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统用户';
CREATE TABLE user_store_role (
 user_id BIGINT NOT NULL COMMENT '用户主键',
 store_id BIGINT NOT NULL COMMENT '店铺主键',
 role_name VARCHAR(20) NOT NULL COMMENT '角色编码（CUSTOMER 或 STAFF）',
 PRIMARY KEY (user_id, store_id, role_name),
 FOREIGN KEY (user_id) REFERENCES app_user(id),
 FOREIGN KEY (store_id) REFERENCES store(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户店铺角色';
CREATE TABLE sales_order (
 id BIGINT PRIMARY KEY COMMENT '订单主键',
 store_id BIGINT NOT NULL COMMENT '所属店铺主键',
 buyer_id BIGINT NOT NULL COMMENT '买家用户主键',
 order_no VARCHAR(50) NOT NULL COMMENT '店铺内唯一订单号',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '订单创建时间（UTC）',
 UNIQUE (store_id, order_no),
 INDEX idx_buyer (buyer_id, created_at, id),
 FOREIGN KEY (store_id) REFERENCES store(id),
 FOREIGN KEY (buyer_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='销售订单';
CREATE TABLE sales_order_item (
 id BIGINT PRIMARY KEY COMMENT '订单明细主键',
 order_id BIGINT NOT NULL COMMENT '所属订单主键',
 product_name VARCHAR(160) NOT NULL COMMENT '商品快照名称',
 paid_minor BIGINT UNSIGNED NOT NULL COMMENT '实付金额（最小货币单位）',
 currency CHAR(3) NOT NULL COMMENT 'ISO 4217 币种代码',
 signed_at TIMESTAMP(6) NULL DEFAULT NULL COMMENT '签收时间（UTC），NULL 表示未签收',
 FOREIGN KEY (order_id) REFERENCES sales_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='销售订单明细';
CREATE TABLE after_sale_case (
 id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '售后工单自增主键',
 order_item_id BIGINT NOT NULL COMMENT '关联订单明细主键',
 store_id BIGINT NOT NULL COMMENT '所属店铺主键',
 buyer_id BIGINT NOT NULL COMMENT '申请客户用户主键',
 reason_code VARCHAR(50) NOT NULL COMMENT '申请原因编码',
 remark VARCHAR(1000) COMMENT '客户备注',
 status VARCHAR(30) NOT NULL COMMENT '工单状态',
 amount_minor BIGINT UNSIGNED NOT NULL COMMENT '整行退款金额（最小货币单位）',
 currency CHAR(3) NOT NULL COMMENT 'ISO 4217 币种代码',
 rule_version VARCHAR(40) NOT NULL COMMENT '提交时采用的售后规则版本',
 version BIGINT NOT NULL DEFAULT 0 COMMENT '用于审批并发校验的版本号',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '工单提交时间（UTC）',
 INDEX idx_item_status (order_item_id, status),
 INDEX idx_staff_queue (store_id, status, created_at, id),
 FOREIGN KEY (order_item_id) REFERENCES sales_order_item(id),
 FOREIGN KEY (store_id) REFERENCES store(id),
 FOREIGN KEY (buyer_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后工单';
CREATE TABLE refund (
 id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '退款记录自增主键',
 case_id BIGINT NOT NULL UNIQUE COMMENT '关联售后工单主键',
 refund_no CHAR(36) NOT NULL UNIQUE COMMENT '全局唯一退款业务号，也是网关防重键',
 status VARCHAR(30) NOT NULL COMMENT '退款执行状态',
 gateway_reference VARCHAR(100) COMMENT '模拟网关生成的流水号',
 last_error VARCHAR(80) COMMENT '最近一次失败或待核查的原因编码',
 FOREIGN KEY (case_id) REFERENCES after_sale_case(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='退款记录';
CREATE TABLE idempotency_record (
 actor_id BIGINT NOT NULL COMMENT '请求所属用户主键',
 operation_name VARCHAR(30) NOT NULL COMMENT '需要防重的操作编码',
 request_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '调用方传入的幂等键',
 request_hash CHAR(64) NOT NULL COMMENT 'SHA-256 请求摘要',
 case_id BIGINT NULL COMMENT '请求对应的售后工单主键',
 PRIMARY KEY (actor_id, operation_name, request_key),
 FOREIGN KEY (actor_id) REFERENCES app_user(id),
 FOREIGN KEY (case_id) REFERENCES after_sale_case(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='接口幂等记录';
CREATE TABLE outbox_event (
 id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '事件自增主键',
 aggregate_id BIGINT NOT NULL COMMENT '业务聚合主键（本项目为工单 ID）',
 event_type VARCHAR(40) NOT NULL COMMENT '事件类型',
 aggregate_version BIGINT NOT NULL COMMENT '产生事件时的聚合版本',
 status VARCHAR(20) NOT NULL COMMENT '事件投递状态',
 lease_token CHAR(36) COMMENT '当前 Worker 的租约令牌',
 lease_until TIMESTAMP(6) NULL DEFAULT NULL COMMENT 'Worker 租约到期时间（UTC）',
 attempts INT NOT NULL DEFAULT 0 COMMENT '已领取尝试次数',
 next_attempt_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '允许下次执行时间（UTC）',
 UNIQUE (aggregate_id, event_type, aggregate_version),
 INDEX idx_outbox_poll (event_type, status, next_attempt_at, id),
 INDEX idx_outbox_expired (event_type, status, lease_until, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='事务 Outbox 事件';
CREATE TABLE audit_log (
 id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '审计日志自增主键',
 aggregate_id BIGINT NOT NULL COMMENT '业务聚合主键（本项目为工单 ID）',
 actor_id BIGINT NULL COMMENT '操作者用户主键，NULL 表示系统',
 state_before VARCHAR(30) COMMENT '变更前的工单状态',
 state_after VARCHAR(30) NOT NULL COMMENT '变更后的工单状态',
 reason VARCHAR(500) COMMENT '拒绝原因或异常说明',
 trace_id VARCHAR(80) NOT NULL COMMENT '用于排查问题的追踪标识',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '审计记录时间（UTC）',
 INDEX idx_audit_case (aggregate_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后状态审计';
CREATE TABLE mock_refund_ledger (
 refund_no CHAR(36) PRIMARY KEY COMMENT '唯一退款业务号',
 amount_minor BIGINT UNSIGNED NOT NULL COMMENT '实际模拟退款金额（最小货币单位）',
 currency CHAR(3) NOT NULL COMMENT 'ISO 4217 币种代码',
 gateway_reference VARCHAR(100) NOT NULL UNIQUE COMMENT '模拟网关唯一流水号',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '网关确认时间（UTC）'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟退款网关台账';
