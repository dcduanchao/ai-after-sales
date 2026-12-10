# M4：异步退款 Worker

当前退款网关是 **Mock**，不会真实扣款。审批接口在同一事务中写入退款意图与 `RefundRequested` Outbox；审批成功返回 `REFUND_PENDING`，不等付款。

1. Worker 使用 MySQL 5.7 的 `FOR UPDATE` 领取一条到期事件，提交 30 秒租约和唯一令牌。网关调用不占用领取事务；旧 Worker 的令牌被替换后不能写回。
2. 每次领取先按稳定的 `refund_no` 查网关台账。能查到并且金额、币种匹配，直接补记成功，不重复退款。没查到才执行，网关也按同一退款号去重。Mock 台账单独提交，可复现「网关已经成功，应用没有看到响应」。
3. Mock 的查询、执行分别使用 10 秒 Spring 事务超时，驱动/JDBC 语句在事务内受剩余时限约束；这不是任意 Java 方法或第三方 HTTP 的硬终止保证。执行异常后按 2/4/8/16/32 秒退避，最多 5 次发送，第 6 次只对账。终态重复事件直接收尾、不再调用网关；已并发领取的事件仍共享同一网关幂等号，且只产生一条成功审计和出站事件。
4. 最终仍没有匹配的结果、台账不一致或网关结果持续未知时，转 `REFUND_REVIEW`。在真实支付场景，不能把超时或查不到当作退款失败，更不能重新生成退款号重打款。

## 在 IDEA 验证

运行后端 `AfterSalesIT`，使用一次性 MySQL 5.7.44 库或 Testcontainers。测试覆盖：停在领取后、停在网关提交后、已提交但返回超时、退避及最后一次对账、重复事件和旧 Worker 写回。单独观察应用时，可以通过 `app.worker.enabled=false` 暂停定时领取，重启后过期租约会被接手。M4 退款 Worker 不需要修改数据库表。

只读排查示例，替换参数 `?` 为工单 ID：

```sql
SELECT r.refund_no, r.status, r.last_error,
       e.status AS event_status, e.attempts, e.next_attempt_at, e.lease_until,
       l.gateway_reference AS provider_reference, l.amount_minor, l.currency
FROM refund r
JOIN outbox_event e ON e.aggregate_id = r.case_id AND e.event_type = 'RefundRequested'
LEFT JOIN mock_refund_ledger l ON l.refund_no = r.refund_no
WHERE r.case_id = ?
ORDER BY e.id;
```

接真实网关时必须在 HTTP 客户端设置连接和请求时限，并验证提供方支持同键幂等及按商户退款号查询。这个 Mock 不代表真实渠道已对接。
