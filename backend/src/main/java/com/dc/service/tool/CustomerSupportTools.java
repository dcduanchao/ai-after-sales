package com.dc.service.tool;

import com.dc.common.ApiProblem;
import com.dc.dto.AfterSaleCaseView;
import com.dc.dto.OrderItemView;
import com.dc.dto.OrderView;
import com.dc.dto.RefundEligibility;
import com.dc.service.AfterSaleService;
import com.dc.service.OrderService;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.http.HttpStatus;

public final class CustomerSupportTools {
    private final String username;
    private final OrderService orders;
    private final AfterSaleService cases;
    private final Set<Long> eligibleItems = ConcurrentHashMap.newKeySet();

    public CustomerSupportTools(String username, OrderService orders, AfterSaleService cases) {
        this.username = username;
        this.orders = orders;
        this.cases = cases;
    }

    public record Result<T>(String status, T data) { }
    public record OrderSummary(long id, String orderNo, List<OrderItemView> items, boolean moreItems) { }
    public record CaseSummary(long id, String status, long orderItemId, long amountMinor, String currency) { }


    @Tool(name = "find_my_all_order", description = "查询当前客户最近10笔订单。返回订单号、商品明细ID、实付金额和签收时间。" +
            "金额为最小货币单位。最多只返回近10条")
    public Result<List<OrderSummary>> recentOrders() {
        return lookup(() -> orders.findTenOrder(username).stream().map(CustomerSupportTools::summary).toList());
    }

    @Tool(name = "find_my_order", description = "查询当前客户自己的订单。返回订单号、商品明细ID、实付金额和签收时间。金额为最小货币单位。")
    public Result<OrderSummary> findOrder(
            @ToolParam(description = "订单ID（如1001）或订单号（如A-1001），不要传商品明细ID或工单ID") String orderReference) {
        if (orderReference == null || !orderReference.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            return new Result<>("INVALID_REFERENCE", null);
        }
        return lookup(() -> summary(orders.findByReference(orderReference, username)));
    }

    private static OrderSummary summary(OrderView order) {
        return new OrderSummary(order.id(), order.orderNo(), order.items().stream().limit(15).toList(),
                order.items().size() > 15);
    }

    @Tool(name = "check_refund_eligibility", description = "按真实售后规则检查本人的商品明细可否申请退款。只查资格，不创建工单。")
    public Result<RefundEligibility> checkEligibility(
            @ToolParam(description = "订单商品明细ID，一般先从 find_my_order 获取，不是订单ID") long orderItemId) {
        if (orderItemId <= 0) return new Result<>("INVALID_REFERENCE", null);
        return lookup(() -> {
            RefundEligibility eligibility = cases.eligibility(username, orderItemId);
            if (eligibility.eligible()) eligibleItems.add(orderItemId);
            else eligibleItems.remove(orderItemId);
            return eligibility;
        });
    }

    boolean checkedEligible(long orderItemId) {
        return eligibleItems.contains(orderItemId);
    }

    @Tool(name = "find_my_after_sale", description = "用工单ID查询本人的售后/模拟退款进度。不是订单ID。")
    public Result<CaseSummary> findCase(
            @ToolParam(description = "用户提供的售后工单ID") long caseId) {
        if (caseId <= 0) return new Result<>("INVALID_REFERENCE", null);
        return lookup(() -> summary(cases.findMine(username, caseId)));
    }

    @Tool(name = "list_my_recent_after_sales", description = "查询本人的最近五条售后工单。用户没给工单ID时用于查看进度。")
    public Result<List<CaseSummary>> recentCases() {
        return lookup(() -> cases.listMine(username, 0, 5).stream().map(CustomerSupportTools::summary).toList());
    }

    private static CaseSummary summary(AfterSaleCaseView view) {
        return new CaseSummary(view.id(), view.status(), view.orderItemId(), view.amountMinor(), view.currency());
    }

    private static <T> Result<T> lookup(Supplier<T> query) {
        try {
            return new Result<>("OK", query.get());
        } catch (ApiProblem error) {
            if ("AMBIGUOUS_ORDER_REFERENCE".equals(error.code())) return new Result<>("AMBIGUOUS_REFERENCE", null);
            if (error.status() != HttpStatus.NOT_FOUND) throw error;
            // Return the same result for a missing record and a record owned by another account.
            return new Result<>("NOT_FOUND", null);
        }
    }
}
