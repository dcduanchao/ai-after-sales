-- MySQL 5.7.44 / InnoDB。请先选中新的专用空库，再手动执行本文件。
-- 这是唯一的新库建表脚本，不是升级脚本；不要对已有表覆盖执行。
-- 表统一自增 ID；关联字段不建外键约束，应用校验关系，业务唯一索引仍用于防重。
-- 默认只建表。开发库若要导入演示数据，在同一 IDEA SQL 控制台先执行：
-- SET @after_sales_seed_demo = 1;
SET @after_sales_seed_demo = COALESCE(@after_sales_seed_demo, 0);

CREATE TABLE store (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '店铺主键',
 name VARCHAR(120) NOT NULL COMMENT '店铺名称'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='店铺';
CREATE TABLE app_user (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '用户主键',
 username VARCHAR(80) NOT NULL UNIQUE COMMENT '登录用户名',
 password_hash VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码哈希',
 enabled BOOLEAN NOT NULL DEFAULT TRUE COMMENT '是否允许登录'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统用户';
CREATE TABLE user_store_role (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '用户店铺角色自增主键',
 user_id BIGINT NOT NULL COMMENT '用户主键',
 store_id BIGINT NOT NULL COMMENT '店铺主键',
 role_name VARCHAR(20) NOT NULL COMMENT '角色编码（CUSTOMER 或 STAFF）',
 UNIQUE KEY uk_user_store_role (user_id, store_id, role_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户店铺角色';
CREATE TABLE sales_order (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '订单主键',
 store_id BIGINT NOT NULL COMMENT '所属店铺主键',
 buyer_id BIGINT NOT NULL COMMENT '买家用户主键',
 order_no VARCHAR(50) NOT NULL COMMENT '店铺内唯一订单号',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '订单创建时间（UTC）',
 UNIQUE (store_id, order_no),
 INDEX idx_buyer (buyer_id, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='销售订单';
CREATE TABLE sales_order_item (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '订单明细主键',
 order_id BIGINT NOT NULL COMMENT '所属订单主键',
 product_name VARCHAR(160) NOT NULL COMMENT '商品快照名称',
 paid_minor BIGINT UNSIGNED NOT NULL COMMENT '实付金额（最小货币单位）',
 currency CHAR(3) NOT NULL COMMENT 'ISO 4217 币种代码',
 signed_at TIMESTAMP(6) NULL DEFAULT NULL COMMENT '签收时间（UTC），NULL 表示未签收',
 INDEX idx_item_order (order_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='销售订单明细';
CREATE TABLE after_sale_case (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '售后工单自增主键',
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
 INDEX idx_case_buyer (buyer_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后工单';
CREATE TABLE refund (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '退款记录自增主键',
 case_id BIGINT NOT NULL UNIQUE COMMENT '关联售后工单主键',
 refund_no CHAR(36) NOT NULL UNIQUE COMMENT '全局唯一退款业务号，也是网关防重键',
 status VARCHAR(30) NOT NULL COMMENT '退款执行状态',
 gateway_reference VARCHAR(100) COMMENT '模拟网关生成的流水号',
 last_error VARCHAR(80) COMMENT '最近一次失败或待核查的原因编码'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='退款记录';
CREATE TABLE idempotency_record (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '幂等记录自增主键',
 actor_id BIGINT NOT NULL COMMENT '请求所属用户主键',
 operation_name VARCHAR(30) NOT NULL COMMENT '需要防重的操作编码',
 request_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '调用方传入的幂等键',
 request_hash CHAR(64) NOT NULL COMMENT 'SHA-256 请求摘要',
 case_id BIGINT NULL COMMENT '请求对应的售后工单主键',
 UNIQUE KEY uk_idempotency_request (actor_id, operation_name, request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='接口幂等记录';
CREATE TABLE outbox_event (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '事件自增主键',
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
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '审计日志自增主键',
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
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '模拟退款台账自增主键',
 refund_no CHAR(36) NOT NULL UNIQUE COMMENT '唯一退款业务号',
 amount_minor BIGINT UNSIGNED NOT NULL COMMENT '实际模拟退款金额（最小货币单位）',
 currency CHAR(3) NOT NULL COMMENT 'ISO 4217 币种代码',
 gateway_reference VARCHAR(100) NOT NULL UNIQUE COMMENT '模拟网关唯一流水号',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '网关确认时间（UTC）'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟退款网关台账';

-- 可选演示数据：仅供专用空的开发库。要导入，见文件顶部的会话变量说明。
-- 演示账号不受 Spring Profile 限制，密码均为 123456；只在隔离的本地演示库导入，正式库保持种子关闭。
SET @after_sales_demo_base = COALESCE(@after_sales_demo_now, CURRENT_TIMESTAMP(6));

START TRANSACTION;

INSERT INTO store (id, name)
SELECT d.id, d.name
FROM (SELECT 1 AS id, '店铺 A' AS name UNION ALL SELECT 2, '店铺 B') d
WHERE @after_sales_seed_demo = 1;

INSERT INTO app_user (id, username, password_hash, enabled)
SELECT d.id, d.username, '$2a$10$9RSQxq5JkxeGWvOXIxs46u8qdtn3mceEE0K8tydFjD8AdCx83dCba', TRUE
FROM (
 SELECT 11 AS id, 'a1' AS username
 UNION ALL SELECT 12, 'a2'
 UNION ALL SELECT 21, 's1'
 UNION ALL SELECT 22, 's2'
) d
WHERE @after_sales_seed_demo = 1;

INSERT INTO user_store_role (user_id, store_id, role_name)
SELECT d.user_id, d.store_id, d.role_name
FROM (
 SELECT 11 AS user_id, 1 AS store_id, 'CUSTOMER' AS role_name
 UNION ALL SELECT 12, 1, 'CUSTOMER'
 UNION ALL SELECT 21, 1, 'STAFF'
 UNION ALL SELECT 22, 2, 'STAFF'
) d
WHERE @after_sales_seed_demo = 1;

INSERT INTO sales_order (id, store_id, buyer_id, order_no, created_at)
SELECT d.id, 1, d.buyer_id, d.order_no, DATE_SUB(@after_sales_demo_base, INTERVAL 10 DAY)
FROM (
 SELECT 1001 AS id, 11 AS buyer_id, 'A-1001' AS order_no
 UNION ALL SELECT 1002, 12, 'A-1002'
 UNION ALL SELECT 1003, 11, 'A-1003'
) d
WHERE @after_sales_seed_demo = 1;

INSERT INTO sales_order_item (id, order_id, product_name, paid_minor, currency, signed_at)
SELECT d.id, d.order_id, d.product_name, d.paid_minor, 'CNY',
       DATE_SUB(@after_sales_demo_base, INTERVAL d.signed_days DAY)
FROM (
 SELECT 10011 AS id, 1001 AS order_id, '空调' AS product_name, 299900 AS paid_minor, 3 AS signed_days
 UNION ALL SELECT 10021, 1002, '电风扇', 15900, 3
 UNION ALL SELECT 10031, 1003, '空气净化器', 99900, 8
) d
WHERE @after_sales_seed_demo = 1;

COMMIT;

-- M2 开始：已有库只执行本区块（可重复执行），不要重跑 M0–M1 初始化。
CREATE TABLE IF NOT EXISTS support_conversation (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '会话自增主键',
 customer_id BIGINT NOT NULL COMMENT '客户用户主键',
 mode VARCHAR(16) NOT NULL DEFAULT 'AI' COMMENT 'AI、WAITING 或 HUMAN',
 store_id BIGINT NULL COMMENT '人工服务店铺主键',
 staff_id BIGINT NULL COMMENT '已接管坐席用户主键',
 handoff_key CHAR(36) NULL COMMENT '本轮人工会话标识',
 ai_lease CHAR(36) NULL COMMENT '当前 AI 回复租约',
 ai_until DATETIME(6) NULL COMMENT 'AI 租约过期时间（UTC）',
 updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '最近状态更新时间',
 UNIQUE KEY uk_support_customer (customer_id),
 KEY idx_support_store_queue (store_id, mode, updated_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后聊天会话及人工接管状态';

CREATE TABLE IF NOT EXISTS support_message (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '聊天消息自增主键',
 conversation_id BIGINT NOT NULL COMMENT '聊天会话主键',
 handoff_key CHAR(36) NULL COMMENT '人工段标识，NULL 是仅客户可见的 AI 历史',
 speaker VARCHAR(16) NOT NULL COMMENT '发言方 USER、AI 或 STAFF',
 content MEDIUMTEXT NOT NULL COMMENT '消息文本',
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '消息创建时间（UTC）',
 KEY idx_support_history (conversation_id, id),
 KEY idx_support_handoff_messages (conversation_id, handoff_key, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后聊天消息';
-- M2 结束

-- M3 开始：已有 M2 库可以只执行本区块（可重复执行）。
-- 专用演示库如需补充两店政策和 B 店演示订单，请先在同一会话 SET @after_sales_seed_demo = 1;
SET @after_sales_seed_demo = COALESCE(@after_sales_seed_demo, 0);

CREATE TABLE IF NOT EXISTS support_policy_version (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '政策版本自增主键',
 store_id BIGINT NOT NULL COMMENT '发布店铺主键',
 version_code VARCHAR(40) NOT NULL COMMENT '店内版本标识，发布后不可复用',
 title VARCHAR(120) NOT NULL COMMENT '政策文档标题',
 effective_from DATE NOT NULL COMMENT '政策生效日期（UTC）',
 published BOOLEAN NOT NULL DEFAULT FALSE COMMENT '是否已发布；草稿永不参与自动问答',
 UNIQUE KEY uk_policy_store_version (store_id, version_code),
 KEY idx_policy_effective (store_id, published, effective_from, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='店铺售后政策版本';

CREATE TABLE IF NOT EXISTS support_policy_clause (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '政策条款自增主键',
 version_id BIGINT NOT NULL COMMENT '所属政策版本主键',
 topic_code VARCHAR(40) NOT NULL COMMENT '互斥条款主题，同范围同结论时使用相同主题编码',
 section_code VARCHAR(40) NOT NULL COMMENT '供引用核查的章节编号',
 keywords VARCHAR(300) NOT NULL COMMENT '用竖线分隔的检索关键词',
 body VARCHAR(1000) NOT NULL COMMENT '政策条款原文',
 UNIQUE KEY uk_policy_version_section (version_id, section_code),
 KEY idx_policy_version_topic (version_id, topic_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后政策分段及关键词';

START TRANSACTION;

-- a1 仍只允许 A 店；a2 的 B 店订单使两个店铺的演示可在同一会话中复现。
INSERT INTO sales_order (store_id, buyer_id, order_no, created_at)
SELECT s.id, u.id, 'B-1004', DATE_SUB(COALESCE(@after_sales_demo_now, CURRENT_TIMESTAMP(6)), INTERVAL 10 DAY)
FROM store s JOIN app_user u ON u.id=12 AND u.username='a2'
WHERE @after_sales_seed_demo = 1 AND s.id=2 AND s.name='店铺 B'
  AND NOT EXISTS (SELECT 1 FROM sales_order o WHERE o.store_id=s.id AND o.order_no='B-1004');

INSERT INTO sales_order_item (order_id, product_name, paid_minor, currency, signed_at)
SELECT o.id, '台灯', 6900, 'CNY', DATE_SUB(COALESCE(@after_sales_demo_now, CURRENT_TIMESTAMP(6)), INTERVAL 3 DAY)
FROM sales_order o JOIN store s ON s.id=o.store_id AND s.id=2 AND s.name='店铺 B'
JOIN app_user u ON u.id=o.buyer_id AND u.id=12 AND u.username='a2'
WHERE @after_sales_seed_demo = 1 AND o.order_no='B-1004'
  AND NOT EXISTS (SELECT 1 FROM sales_order_item i WHERE i.order_id=o.id);

INSERT INTO support_policy_version (store_id, version_code, title, effective_from, published)
SELECT s.id, demo.version_code, '售后服务政策（演示）', demo.effective_from, TRUE
FROM (
 SELECT 1 AS store_id, '店铺 A' AS store_name, 'A-v1' AS version_code, '2026-10-01' AS effective_from
 UNION ALL SELECT 1, '店铺 A', 'A-v2', '2026-11-01'
 UNION ALL SELECT 2, '店铺 B', 'B-v1', '2026-10-01'
 UNION ALL SELECT 2, '店铺 B', 'B-v2', '2026-11-01'
) demo JOIN store s ON s.id=demo.store_id AND s.name=demo.store_name
WHERE @after_sales_seed_demo = 1 AND NOT EXISTS (
 SELECT 1 FROM support_policy_version v WHERE v.store_id=s.id AND v.version_code=demo.version_code);

INSERT INTO support_policy_clause (version_id, topic_code, section_code, keywords, body)
SELECT v.id, demo.topic_code, demo.section_code, demo.keywords, demo.body
FROM (
 SELECT 1 AS store_id, 'A-v1' AS version_code, 'RETURN_WINDOW' AS topic_code, '§1 退货期限' AS section_code,
        '退货期限|退货时限|几天内退|多少天内退|多久能退货|多久可以退货|无理由退货' AS keywords,
        '店铺 A 旧版示例：普通商品自签收之日起 10 个自然日内可申请无理由退货。' AS body
 UNION ALL SELECT 1, 'A-v2', 'RETURN_WINDOW', '§1 退货期限',
        '退货期限|退货时限|几天内退|多少天内退|多久能退货|多久可以退货|无理由退货',
        '店铺 A 当前示例：普通商品自签收之日起 7 个自然日内可申请无理由退货，以商品与订单实际资格为准。'
 UNION ALL SELECT 2, 'B-v1', 'RETURN_WINDOW', '§1 退货期限',
        '退货期限|退货时限|几天内退|多少天内退|多久能退货|多久可以退货|无理由退货',
        '店铺 B 旧版示例：普通商品自签收之日起 5 个自然日内可申请无理由退货。'
 UNION ALL SELECT 2, 'B-v2', 'RETURN_WINDOW', '§1 退货期限',
        '退货期限|退货时限|几天内退|多少天内退|多久能退货|多久可以退货|无理由退货',
        '店铺 B 当前示例：普通商品自签收之日起 15 个自然日内可申请无理由退货，以商品与订单实际资格为准。'
 UNION ALL SELECT 1, 'A-v1', 'RETURN_SHIPPING', '§2 退回运费',
        '退货运费|退回运费|运费谁承担|寄回运费',
        '店铺 A 旧版示例：退回运费由店铺与客户另行协商。'
 UNION ALL SELECT 1, 'A-v2', 'RETURN_SHIPPING', '§2 退回运费',
        '退货运费|退回运费|运费谁承担|寄回运费',
        '店铺 A 当前示例：非质量问题的退回运费通常由客户承担，有运费保障的以订单页面为准。'
 UNION ALL SELECT 2, 'B-v1', 'RETURN_SHIPPING', '§2 退回运费',
        '退货运费|退回运费|运费谁承担|寄回运费',
        '店铺 B 旧版示例：退回运费由客户自行承担。'
) demo JOIN support_policy_version v ON v.store_id=demo.store_id AND v.version_code=demo.version_code
JOIN store s ON s.id=v.store_id AND ((s.id=1 AND s.name='店铺 A') OR (s.id=2 AND s.name='店铺 B'))
WHERE @after_sales_seed_demo = 1 AND NOT EXISTS (
 SELECT 1 FROM support_policy_clause c WHERE c.version_id=v.id AND c.section_code=demo.section_code);

COMMIT;

-- 恢复会话变量，避免再运行脚本时误导入演示数据。
SET @after_sales_seed_demo = NULL, @after_sales_demo_now = NULL, @after_sales_demo_base = NULL;
-- M3 结束
