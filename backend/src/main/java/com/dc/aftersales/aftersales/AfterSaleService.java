package com.dc.aftersales.aftersales;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.identity.Actors;
import com.dc.aftersales.order.Orders;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AfterSaleService {
    private static final String VIEW = """
            SELECT c.id,c.status,c.version,c.order_item_id,c.amount_minor,c.currency,r.refund_no,
                (SELECT a.reason FROM audit_log a WHERE a.aggregate_id=c.id AND a.state_after='REJECTED' ORDER BY a.id DESC LIMIT 1) decision_reason
            FROM after_sale_case c LEFT JOIN refund r ON r.case_id=c.id
            """;
    private static final RowMapper<CaseView> CASE_MAPPER = (rs, ignored) ->
            new CaseView(rs.getLong("id"), rs.getString("status"), rs.getLong("version"),
                    rs.getLong("order_item_id"), rs.getLong("amount_minor"), rs.getString("currency"),
                    rs.getString("refund_no"), rs.getString("decision_reason"));
    private record Idempotency(String hash, Long caseId) { }
    private record DecisionTarget(String status, long version) { }
    public record CaseView(long id, String status, long version, long orderItemId, long amountMinor, String currency,
            String refundNo, String decisionReason) { }
    public record Eligibility(boolean eligible, String reason, long amountMinor, String currency, String ruleVersion) { }

    private final JdbcClient jdbc;
    private final Actors actors;
    private final Orders orders;
    private final Clock clock;

    public AfterSaleService(JdbcClient jdbc, Actors actors, Orders orders, Clock clock) {
        this.jdbc = jdbc;
        this.actors = actors;
        this.orders = orders;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Eligibility eligibility(String username, long itemId) {
        Orders.OwnedItem owned = orders.ownedItem(itemId, actors.id(username), false);
        String reason = blockReason(owned);
        if (reason == null) reason = RefundRules.reason(owned.item().signedAt(), clock.instant(), owned.item().paidMinor());
        return new Eligibility(reason == null, reason, owned.item().paidMinor(), owned.item().currency(), RefundRules.VERSION);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CaseView submit(String username, long itemId, String reasonCode, String remark, String key) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,100}")) throw ApiProblem.invalid("需要有效的 Idempotency-Key");
        long actor = actors.id(username);
        String hash = hash(itemId, reasonCode, remark);
        jdbc.sql("""
                INSERT INTO idempotency_record(actor_id,operation_name,request_key,request_hash)
                VALUES (:actor,'SUBMIT',:key,:hash) ON DUPLICATE KEY UPDATE request_key=request_key
                """).param("actor", actor).param("key", key).param("hash", hash).update();
        Idempotency record = jdbc.sql("""
                SELECT request_hash,case_id FROM idempotency_record
                WHERE actor_id=:actor AND operation_name='SUBMIT' AND request_key=:key FOR UPDATE
                """).param("actor", actor).param("key", key)
                .query((rs, row) -> new Idempotency(rs.getString(1), rs.getObject(2, Long.class))).single();
        if (!hash.equals(record.hash())) throw ApiProblem.conflict("IDEMPOTENCY_KEY_CONFLICT", "同一请求键不能用于不同申请");
        if (record.caseId() != null) {
            CaseView old = view(record.caseId());
            return submitted(old.id(), old.orderItemId(), old.amountMinor(), old.currency());
        }
        Orders.OwnedItem owned = orders.ownedItem(itemId, actor, true);
        String blocked = blockReason(owned);
        if (blocked != null) throw ApiProblem.conflict(blocked, "该明细已有售后申请或已退款");
        Orders.Item item = owned.item();
        String ineligible = RefundRules.reason(item.signedAt(), clock.instant(), item.paidMinor());
        if (ineligible != null) throw new ApiProblem(HttpStatus.UNPROCESSABLE_CONTENT, ineligible, "订单不满足退款资格");
        KeyHolder generated = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO after_sale_case(order_item_id,store_id,buyer_id,reason_code,remark,status,
                    amount_minor,currency,rule_version,created_at)
                VALUES(:item,:store,:buyer,:reason,:remark,'SUBMITTED',:amount,:currency,:rule,:now)
                """).param("item", itemId).param("store", owned.storeId()).param("buyer", actor)
                .param("reason", reasonCode).param("remark", remark).param("amount", item.paidMinor())
                .param("currency", item.currency()).param("rule", RefundRules.VERSION).param("now", now())
                .update(generated, "id");
        long id = Objects.requireNonNull(generated.getKey()).longValue();
        jdbc.sql("""
                UPDATE idempotency_record SET case_id=:id WHERE actor_id=:actor
                    AND operation_name='SUBMIT' AND request_key=:key
                """).param("id", id).param("actor", actor).param("key", key).update();
        audit(id, actor, null, "SUBMITTED", null);
        return submitted(id, itemId, item.paidMinor(), item.currency());
    }

    @Transactional(readOnly = true)
    public CaseView findMine(String username, long id) {
        return jdbc.sql(VIEW + " WHERE c.id=:id AND c.buyer_id=:buyer")
                .param("id", id).param("buyer", actors.id(username)).query(CASE_MAPPER).optional()
                .orElseThrow(ApiProblem::missing);
    }

    @Transactional(readOnly = true)
    public List<CaseView> listMine(String username, int offset, int limit) {
        return jdbc.sql(VIEW + " WHERE c.buyer_id=:buyer ORDER BY c.id DESC LIMIT :limit OFFSET :offset")
                .param("buyer", actors.id(username)).param("offset", offset).param("limit", limit)
                .query(CASE_MAPPER).list();
    }

    @Transactional(readOnly = true)
    public List<CaseView> listStaff(String username, String status, int offset, int limit) {
        return jdbc.sql(VIEW + """
                 WHERE EXISTS (SELECT 1 FROM user_store_role s WHERE s.user_id=:staff
                    AND s.store_id=c.store_id AND s.role_name='STAFF')
                """ + (status == null ? "" : " AND c.status=:status") + " ORDER BY c.id DESC LIMIT :limit OFFSET :offset")
                .param("staff", actors.id(username)).param("offset", offset).param("limit", limit)
                .params(status == null ? java.util.Map.of() : java.util.Map.of("status", status))
                .query(CASE_MAPPER).list();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CaseView decide(String username, long id, String decision, long expectedVersion, String reason) {
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision)) throw ApiProblem.invalid("审批动作无效");
        if ("REJECT".equals(decision) && (reason == null || reason.isBlank())) throw ApiProblem.invalid("拒绝必须填写原因");
        long actor = actors.id(username);
        DecisionTarget target = jdbc.sql("""
                SELECT c.status,c.version FROM after_sale_case c WHERE c.id=:id
                AND EXISTS (SELECT 1 FROM user_store_role r WHERE r.user_id=:actor
                             AND r.store_id=c.store_id AND r.role_name='STAFF')
                FOR UPDATE
                """).param("id", id).param("actor", actor)
                .query((rs, n) -> new DecisionTarget(rs.getString(1), rs.getLong(2)))
                .optional().orElseThrow(ApiProblem::missing);
        if (!"SUBMITTED".equals(target.status()) || target.version() != expectedVersion)
            throw ApiProblem.conflict("CASE_STATE_CONFLICT", "工单已更新，请刷新后重试");
        boolean approve = "APPROVE".equals(decision);
        String next = approve ? "REFUND_PENDING" : "REJECTED";
        int changed = jdbc.sql("""
                UPDATE after_sale_case SET status=:status,version=version+1
                WHERE id=:id AND version=:version AND status='SUBMITTED'
                """).param("status", next).param("id", id).param("version", expectedVersion).update();
        if (changed != 1) throw ApiProblem.conflict("CASE_STATE_CONFLICT", "工单已更新，请刷新后重试");
        if (approve) {
            jdbc.sql("INSERT INTO refund(case_id,refund_no,status) VALUES (:id,:no,'PENDING')")
                    .param("id", id).param("no", UUID.randomUUID().toString()).update();
            emit(id, "RefundRequested", expectedVersion + 1, "READY");
        }
        audit(id, actor, "SUBMITTED", next, reason);
        return view(id);
    }

    void audit(long id, Long actor, String old, String state, String reason) {
        jdbc.sql("""
                INSERT INTO audit_log(aggregate_id,actor_id,state_before,state_after,reason,trace_id,created_at)
                VALUES(:id,:actor,:old,:state,:reason,:trace,:now)
                """).param("id", id).param("actor", actor).param("old", old).param("state", state)
                .param("reason", reason).param("trace", UUID.randomUUID().toString()).param("now", now()).update();
    }

    void emit(long id, String type, long version, String state) {
        jdbc.sql("""
                INSERT INTO outbox_event(aggregate_id,event_type,aggregate_version,status,next_attempt_at)
                VALUES(:id,:type,:version,:status,:now)
                """).param("id", id).param("type", type).param("version", version)
                .param("status", state).param("now", now()).update();
    }

    CaseView view(long id) {
        return jdbc.sql(VIEW + " WHERE c.id=:id").param("id", id).query(CASE_MAPPER).optional().orElseThrow(ApiProblem::missing);
    }

    private static CaseView submitted(long id, long item, long amount, String currency) {
        return new CaseView(id, "SUBMITTED", 0, item, amount, currency, null, null);
    }

    private String blockReason(Orders.OwnedItem owned) {
        return jdbc.sql("""
                SELECT status FROM after_sale_case WHERE order_item_id=:item
                AND status IN ('SUBMITTED','REFUND_PENDING','REFUND_REVIEW','REFUNDED')
                ORDER BY CASE WHEN status='REFUNDED' THEN 0 ELSE 1 END LIMIT 1
                """).param("item", owned.item().id()).query(String.class).optional()
                .map(state -> "REFUNDED".equals(state) ? "ALREADY_REFUNDED" : "ACTIVE_CASE_EXISTS").orElse(null);
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static String hash(long item, String reason, String remark) {
        String material = item + ":" + reason.length() + ":" + reason + ":" + Objects.toString(remark, "");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
