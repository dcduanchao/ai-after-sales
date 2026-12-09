package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.entity.AfterSaleCase;
import com.dc.entity.AuditLog;
import com.dc.entity.IdempotencyRecord;
import com.dc.entity.OutboxEvent;
import com.dc.entity.Refund;
import com.dc.mapper.AfterSaleCaseMapper;
import com.dc.mapper.AuditLogMapper;
import com.dc.mapper.IdempotencyRecordMapper;
import com.dc.mapper.OutboxEventMapper;
import com.dc.mapper.RefundMapper;
import com.dc.dto.AfterSaleCaseView;
import com.dc.dto.OrderItemView;
import com.dc.dto.RefundEligibility;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AfterSaleService {

    private final AfterSaleCaseMapper mapper;
    private final IdempotencyRecordMapper idempotency;
    private final RefundMapper refunds;
    private final AuditLogMapper audits;
    private final OutboxEventMapper outbox;
    private final ActorService actors;
    private final OrderService orders;
    private final Clock clock;

    public AfterSaleService(AfterSaleCaseMapper mapper, IdempotencyRecordMapper idempotency,
                            RefundMapper refunds, AuditLogMapper audits, OutboxEventMapper outbox,
                            ActorService actors, OrderService orders, Clock clock) {
        this.mapper = mapper;
        this.idempotency = idempotency;
        this.refunds = refunds;
        this.audits = audits;
        this.outbox = outbox;
        this.actors = actors;
        this.orders = orders;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public RefundEligibility eligibility(String username, long itemId) {
        OrderService.OwnedItem owned = orders.ownedItem(itemId, actors.id(username), false);
        String reason = blockReason(owned);
        if (reason == null) reason = RefundRules.reason(owned.item().signedAt(), clock.instant(), owned.item().paidMinor());
        return new RefundEligibility(reason == null, reason, owned.item().paidMinor(), owned.item().currency(), RefundRules.VERSION);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AfterSaleCaseView submit(String username, long itemId, String reasonCode, String remark, String key) {
        return submit(username, itemId, reasonCode, remark, key, null);
    }

    public record RefundQuote(long amountMinor, String currency) { }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AfterSaleCaseView submitConfirmed(String username, long itemId, String reasonCode, String remark,
                                             String key, RefundQuote quote) {
        return submit(username, itemId, reasonCode, remark, key, Objects.requireNonNull(quote));
    }

    private AfterSaleCaseView submit(String username, long itemId, String reasonCode, String remark, String key,
                                     RefundQuote quote) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,100}")) throw ApiProblem.invalid("需要有效的 Idempotency-Key");
        long actor = actors.id(username);
        String hash = hash(itemId, reasonCode, remark);
        idempotency.reserve(actor, key, hash);
        IdempotencyRecord record = idempotency.lockIdempotency(actor, key);
        if (!hash.equals(record.getRequestHash())) throw ApiProblem.conflict("IDEMPOTENCY_KEY_CONFLICT", "同一请求键不能用于不同申请");
        if (record.getCaseId() != null) {
            AfterSaleCaseView old = view(record.getCaseId());
            return submitted(old.id(), old.orderItemId(), old.amountMinor(), old.currency());
        }
        OrderService.OwnedItem owned = orders.ownedItem(itemId, actor, true);
        String blocked = blockReason(owned);
        if (blocked != null) throw ApiProblem.conflict(blocked, "该明细已有售后申请或已退款");
        OrderItemView item = owned.item();
        if (quote != null && (quote.amountMinor() != item.paidMinor() || !quote.currency().equals(item.currency()))) {
            throw ApiProblem.conflict("REFUND_QUOTE_CHANGED", "退款金额已经变化，请重新核对");
        }
        String ineligible = RefundRules.reason(item.signedAt(), clock.instant(), item.paidMinor());
        if (ineligible != null) throw new ApiProblem(HttpStatus.UNPROCESSABLE_CONTENT, ineligible, "订单不满足退款资格");
        AfterSaleCase row = new AfterSaleCase();
        row.setOrderItemId(itemId);
        row.setStoreId(owned.storeId());
        row.setBuyerId(actor);
        row.setReasonCode(reasonCode);
        row.setRemark(remark);
        row.setStatus("SUBMITTED");
        row.setAmountMinor(item.paidMinor());
        row.setCurrency(item.currency());
        row.setRuleVersion(RefundRules.VERSION);
        row.setVersion(0L);
        row.setCreatedAt(Date.from(clock.instant()));
        mapper.insert(row);
        long id = Objects.requireNonNull(row.getId());
        record.setCaseId(id);
        idempotency.updateById(record);
        audit(id, actor, null, "SUBMITTED", null);
        return submitted(id, itemId, item.paidMinor(), item.currency());
    }

    @Transactional(readOnly = true)
    public AfterSaleCaseView findMine(String username, long id) {
        AfterSaleCaseView found = mapper.findMine(id, actors.id(username));
        if (found == null) throw ApiProblem.missing();
        return found;
    }

    @Transactional(readOnly = true)
    public List<AfterSaleCaseView> listMine(String username, int offset, int limit) {
        return mapper.listMine(actors.id(username), offset, limit);
    }

    @Transactional(readOnly = true)
    public List<AfterSaleCaseView> listStaff(String username, String status, int offset, int limit) {
        return mapper.listStaff(actors.id(username), status, offset, limit);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AfterSaleCaseView decide(String username, long id, String decision, long expectedVersion, String reason) {
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision)) throw ApiProblem.invalid("审批动作无效");
        if ("REJECT".equals(decision) && (reason == null || reason.isBlank())) throw ApiProblem.invalid("拒绝必须填写原因");
        long actor = actors.id(username);
        AfterSaleCaseMapper.DecisionTarget target = mapper.lockForDecision(id, actor);
        if (target == null) throw ApiProblem.missing();
        if (!"SUBMITTED".equals(target.status()) || target.version() != expectedVersion)
            throw ApiProblem.conflict("CASE_STATE_CONFLICT", "工单已更新，请刷新后重试");
        boolean approve = "APPROVE".equals(decision);
        String next = approve ? "REFUND_PENDING" : "REJECTED";
        int changed = mapper.decide(next, id, expectedVersion);
        if (changed != 1) throw ApiProblem.conflict("CASE_STATE_CONFLICT", "工单已更新，请刷新后重试");
        if (approve) {
            Refund refund = new Refund();
            refund.setCaseId(id);
            refund.setRefundNo(UUID.randomUUID().toString());
            refund.setStatus("PENDING");
            refunds.insert(refund);
            emit(id, "RefundRequested", expectedVersion + 1, "READY");
        }
        audit(id, actor, "SUBMITTED", next, reason);
        return view(id);
    }

    void audit(long id, Long actor, String old, String state, String reason) {
        AuditLog entry = new AuditLog();
        entry.setAggregateId(id);
        entry.setActorId(actor);
        entry.setStateBefore(old);
        entry.setStateAfter(state);
        entry.setReason(reason);
        entry.setTraceId(UUID.randomUUID().toString());
        entry.setCreatedAt(Date.from(clock.instant()));
        audits.insert(entry);
    }

    void emit(long id, String type, long version, String state) {
        OutboxEvent event = new OutboxEvent();
        event.setAggregateId(id);
        event.setEventType(type);
        event.setAggregateVersion(version);
        event.setStatus(state);
        event.setNextAttemptAt(Date.from(clock.instant()));
        outbox.insert(event);
    }

    AfterSaleCaseView view(long id) {
        AfterSaleCaseView found = mapper.view(id);
        if (found == null) throw ApiProblem.missing();
        return found;
    }

    private static AfterSaleCaseView submitted(long id, long item, long amount, String currency) {
        return new AfterSaleCaseView(id, "SUBMITTED", 0, item, amount, currency, null, null);
    }

    private String blockReason(OrderService.OwnedItem owned) {
        String status = mapper.blockingStatus(owned.item().id());
        if (status == null) return null;
        return "REFUNDED".equals(status) ? "ALREADY_REFUNDED" : "ACTIVE_CASE_EXISTS";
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
