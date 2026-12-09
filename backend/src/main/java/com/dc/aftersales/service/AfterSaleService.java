package com.dc.aftersales.service;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dao.AfterSaleMapper;
import com.dc.aftersales.dto.AfterSaleCaseView;
import com.dc.aftersales.dto.OrderItemView;
import com.dc.aftersales.dto.RefundEligibility;
import com.dc.aftersales.entity.CaseRow;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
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

    private final AfterSaleMapper mapper;
    private final ActorService actors;
    private final OrderService orders;
    private final Clock clock;

    public AfterSaleService(AfterSaleMapper mapper, ActorService actors, OrderService orders, Clock clock) {
        this.mapper = mapper;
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
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,100}")) throw ApiProblem.invalid("需要有效的 Idempotency-Key");
        long actor = actors.id(username);
        String hash = hash(itemId, reasonCode, remark);
        mapper.reserve(actor, key, hash);
        AfterSaleMapper.Idempotency record = mapper.lockIdempotency(actor, key);
        if (!hash.equals(record.hash())) throw ApiProblem.conflict("IDEMPOTENCY_KEY_CONFLICT", "同一请求键不能用于不同申请");
        if (record.caseId() != null) {
            AfterSaleCaseView old = view(record.caseId());
            return submitted(old.id(), old.orderItemId(), old.amountMinor(), old.currency());
        }
        OrderService.OwnedItem owned = orders.ownedItem(itemId, actor, true);
        String blocked = blockReason(owned);
        if (blocked != null) throw ApiProblem.conflict(blocked, "该明细已有售后申请或已退款");
        OrderItemView item = owned.item();
        String ineligible = RefundRules.reason(item.signedAt(), clock.instant(), item.paidMinor());
        if (ineligible != null) throw new ApiProblem(HttpStatus.UNPROCESSABLE_CONTENT, ineligible, "订单不满足退款资格");
        CaseRow row = new CaseRow(itemId, owned.storeId(), actor, reasonCode, remark,
                item.paidMinor(), item.currency(), RefundRules.VERSION, clock.instant());
        mapper.insert(row);
        long id = Objects.requireNonNull(row.getId());
        mapper.link(id, actor, key);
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
        AfterSaleMapper.DecisionTarget target = mapper.lockForDecision(id, actor);
        if (target == null) throw ApiProblem.missing();
        if (!"SUBMITTED".equals(target.status()) || target.version() != expectedVersion)
            throw ApiProblem.conflict("CASE_STATE_CONFLICT", "工单已更新，请刷新后重试");
        boolean approve = "APPROVE".equals(decision);
        String next = approve ? "REFUND_PENDING" : "REJECTED";
        int changed = mapper.decide(next, id, expectedVersion);
        if (changed != 1) throw ApiProblem.conflict("CASE_STATE_CONFLICT", "工单已更新，请刷新后重试");
        if (approve) {
            mapper.createRefund(id, UUID.randomUUID().toString());
            emit(id, "RefundRequested", expectedVersion + 1, "READY");
        }
        audit(id, actor, "SUBMITTED", next, reason);
        return view(id);
    }

    void audit(long id, Long actor, String old, String state, String reason) {
        mapper.audit(id, actor, old, state, reason, UUID.randomUUID().toString(), clock.instant());
    }

    void emit(long id, String type, long version, String state) {
        mapper.emit(id, type, version, state, clock.instant());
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
