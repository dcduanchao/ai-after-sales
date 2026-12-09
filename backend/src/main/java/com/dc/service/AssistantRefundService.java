package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dto.AfterSaleCaseView;
import com.dc.dto.CurrentUser;
import com.dc.dto.RefundEligibility;
import com.dc.security.JwtTokens;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssistantRefundService {
    public record Reason(String code, String label, String suggestion) { }

    public record Draft(String confirmationToken, String orderItemId, String productName, long amountMinor,
                        String currency, long expiresInSeconds, String suggestedReason, String suggestedRemark,
                        List<Reason> reasons) { }

    private static final List<Reason> REASONS = List.of(
            new Reason("NOT_NEEDED", "不再需要", "可以说明为什么不再需要商品。"),
            new Reason("DAMAGED", "商品有损坏", "可以说明损坏部位和发现的时间。"),
            new Reason("WRONG_ITEM", "商品发错", "可以说明实际收到的商品或规格。"),
            new Reason("OTHER", "其他原因", "请简要说明情况，不要填写支付账号或验证码。"));

    private final ActorService actors;
    private final OrderService orders;
    private final AfterSaleService cases;
    private final JwtTokens tokens;

    public AssistantRefundService(ActorService actors, OrderService orders, AfterSaleService cases, JwtTokens tokens) {
        this.actors = actors;
        this.orders = orders;
        this.cases = cases;
        this.tokens = tokens;
    }

    @Transactional(readOnly = true)
    public Draft prepare(CurrentUser user, long orderItemId, String suggestedReason, String suggestedRemark) {
        OrderService.OwnedItem owned = orders.ownedItem(orderItemId, actors.id(user.username()), false);
        RefundEligibility eligibility = cases.eligibility(user.username(), orderItemId);
        if (!eligibility.eligible()) {
            throw new ApiProblem(HttpStatus.UNPROCESSABLE_CONTENT, eligibility.reason(), "该商品明细暂不符合退款申请条件");
        }
        String reason = knownReason(suggestedReason) ? suggestedReason : null;
        String remark = suggestedRemark == null ? "" : suggestedRemark.strip();
        if (remark.length() > 1000) throw ApiProblem.invalid("备注不能超过 1000 字");
        String token = tokens.issueRefundConfirmation(user.id(), orderItemId, eligibility.amountMinor(), eligibility.currency());
        return new Draft(token, Long.toString(orderItemId), owned.item().productName(), eligibility.amountMinor(), eligibility.currency(),
                JwtTokens.REFUND_CONFIRMATION_LIFETIME.toSeconds(), reason, remark, REASONS);
    }

    public AfterSaleCaseView confirm(CurrentUser user, String token, String reasonCode, String remark) {
        JwtTokens.RefundConfirmation confirmation = tokens.verifyRefundConfirmation(token, user.id());
        if (!knownReason(reasonCode)) throw ApiProblem.invalid("请选择退款原因");
        String normalized = remark == null ? "" : remark.strip();
        return cases.submitConfirmed(user.username(), confirmation.orderItemId(), reasonCode, normalized, confirmation.idempotencyKey(),
                new AfterSaleService.RefundQuote(confirmation.amountMinor(), confirmation.currency()));
    }

    private static boolean knownReason(String code) {
        return REASONS.stream().anyMatch(reason -> reason.code().equals(code));
    }
}
