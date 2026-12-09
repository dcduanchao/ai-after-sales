# 业务约束与数据设计

## 业务规则

首版仅限已签收商品的整行模拟退款。采用**演示规则**：签收后 7×24 小时内可申请，截止时刻不含；初始规则名 `DEMO_REFUND_V1`，非真实店铺政策。金额由订单明细的实付金额决定，统一最小货币单位与币种。已全退永久不可再申请；待审批、待退款、待核查均视为活跃；拒绝的工单可在资格仍有效时重新申请。审批遵循工单创建时记录的规则版本，不因知识库发布新文档自动改规则。

| 从 | 到 | 条件 |
|---|---|---|
| 无 | SUBMITTED | 客户本人明确提交，规则有效且没有活跃或已全退工单 |
| SUBMITTED | REFUND_PENDING | 本店审批人通过，版本匹配 |
| SUBMITTED | REJECTED | 本店审批人拒绝，有原因且版本匹配 |
| REFUND_PENDING | REFUNDED | 模拟网关确认成功 |
| REFUND_PENDING | REFUND_REVIEW | 结果不确定、不可恢复失败或超过重试上限 |
| REFUND_REVIEW | REFUNDED / REFUND_PENDING | 对账确认成功，或明确未执行后由授权人员恢复相同退款业务号 |

## 最小表约束

| 表 | 关联字段与关键索引 |
|---|---|
| app_user / store / user_store_role | 主键 id；登录名唯一；关联表唯一 (user_id, store_id, role) |
| sales_order / sales_order_item | 订单号在店铺内唯一；明细关联订单；客户读侧索引 (buyer_id, created_at, id) |
| after_sale_case | 订单明细 ID、店铺与买家、规则版本、金额与币种、version；索引 (order_item_id, status)、(store_id, status, created_at, id) |
| refund | case_id 唯一、refund_no 唯一；保存实际结果状态及流水，不依赖 Outbox 推断退款结果 |
| idempotency_record | 唯一 (actor_id, operation, request_key)，保存请求摘要与结果引用；成功才随业务事务固化 |
| outbox_event | 唯一 (aggregate_id, event_type, aggregate_version)，索引 (status, next_attempt_at, id)；租约 token 和到期时间 |
| audit_log | 追加写；索引 (aggregate_type, aggregate_id, created_at, id)；操作者、变更、trace_id |

所有表使用自增 BIGINT id 作为唯一主键。关联通过 ID 字段表示，数据库不创建外键约束；关联有效性由服务层校验，防重仍由业务唯一索引保障。金额非负且退款不能超过实付，由应用规则与持久化约束共同保证；时间按 UTC 保存。订单明细是退款并发控制锚点。事务内在同一加锁路径下做资格和重复检查，全部写入口遵守同一锁顺序；审批另用条件更新与退款唯一约束。涉及重复键并发时，重复方按唯一键读取已提交记录后再核对摘要，不依赖“先查是否存在”保证唯一。

## 异步执行和故障窗口

先用短事务领任务并提交，之后调模拟网关；回写时校验领取 token，旧 Worker 无法覆盖新结果。网关用固定 `refund_no` 幂等；本地演示网关使用持久化模拟台账与独立事务，才能覆盖“网关已成功，本地退款状态还没提交”的崩溃用例。结果不明先查询台账，不生成新退款号。终态更新和结果事件同事务，消费者去重。重试仅对暂时性错误启用，有次数上限和退避；拒绝、越权、参数错误不重试。
