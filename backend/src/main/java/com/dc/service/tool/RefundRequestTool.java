package com.dc.service.tool;

import com.dc.common.ApiProblem;
import com.dc.dto.CurrentUser;
import com.dc.service.AssistantRefundService;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.http.HttpStatus;

/** Prepares a user-reviewable request; only the authenticated confirmation endpoint can write. */
public final class RefundRequestTool {
    private final CurrentUser user;
    private final AssistantRefundService refunds;
    private final CustomerSupportTools queries;
    private final AtomicReference<AssistantRefundService.Draft> draft = new AtomicReference<>();

    public RefundRequestTool(CurrentUser user, AssistantRefundService refunds, CustomerSupportTools queries) {
        this.user = user;
        this.refunds = refunds;
        this.queries = queries;
    }

    public record Result(String status, String message) { }

    @Tool(name = "create_refund_request", description = """
            用户明确要申请退款，且已选定本人一条商品明细时，生成待用户确认的申请卡片。
            必须先用 check_refund_eligibility 查资格。此工具不会创建工单、审批或打款。
            一轮只准备一条明细。不要猜测退款原因或补造备注；原因不明确可留给用户选。
            """)
    public Result prepare(
            @ToolParam(description = "已经核实的商品明细 ID，不是订单 ID") long orderItemId,
            @ToolParam(required = false, description = "仅根据用户明确说明建议：NOT_NEEDED / DAMAGED / WRONG_ITEM / OTHER") String reasonCode,
            @ToolParam(required = false, description = "用户已明确提供的备注摘要，不添加未经证实的信息") String remark) {
        if (orderItemId <= 0) return new Result("INVALID_REFERENCE", "请提供正确的商品明细 ID");
        if (!queries.checkedEligible(orderItemId))
            return new Result("CHECK_ELIGIBILITY_FIRST", "请先用 check_refund_eligibility 核实该明细符合条件");
        if (draft.get() != null) return new Result("CONFIRMATION_REQUIRED", "本轮已有待确认卡片，请用户先核对");
        try {
            draft.compareAndSet(null, refunds.prepare(user, orderItemId, reasonCode, remark));
            // Do not expose a confirmation token to the model or put it into model history.
            return new Result("CONFIRMATION_REQUIRED", "请用户在卡片里核对明细、金额和原因，点击确认后才会提交");
        } catch (ApiProblem problem) {
            if (problem.status() == HttpStatus.NOT_FOUND) return new Result("NOT_FOUND", "未找到该记录");
            if (problem.status() == HttpStatus.UNPROCESSABLE_CONTENT || problem.status() == HttpStatus.BAD_REQUEST)
                return new Result(problem.code(), problem.getMessage());
            throw problem;
        }
    }

    public AssistantRefundService.Draft draft() {
        return draft.get();
    }
}
