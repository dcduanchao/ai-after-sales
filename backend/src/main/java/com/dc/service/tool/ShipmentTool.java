package com.dc.service.tool;

import com.dc.common.ApiProblem;
import com.dc.service.ShipmentService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

public final class ShipmentTool {
    private final String username;
    private final ShipmentService shipments;

    public ShipmentTool(String username, ShipmentService shipments) {
        this.username = username;
        this.shipments = shipments;
    }

    public record Result(String status, ShipmentService.Shipment data) { }

    @Tool(name = "find_my_shipment", description = "查询当前客户本人订单的演示物流状态。物流服务不可用时不得猜测。")
    public Result findShipment(
            @ToolParam(description = "订单ID（如1001）或订单号（如A-1001），不是商品明细ID或工单ID") String orderReference) {
        if (orderReference == null || !orderReference.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            return new Result("INVALID_REFERENCE", null);
        }
        try {
            ShipmentService.Shipment shipment = shipments.findByReference(orderReference, username);
            return "NOT_FOUND".equals(shipment.status())
                    ? new Result("NO_TRACKING", null)
                    : new Result("OK", shipment);
        } catch (ApiProblem problem) {
            return switch (problem.code()) {
                case "SHIPPING_UNAVAILABLE" -> new Result("SHIPPING_UNAVAILABLE", null);
                case "AMBIGUOUS_ORDER_REFERENCE" -> new Result("AMBIGUOUS_REFERENCE", null);
                case "NOT_FOUND" -> new Result("NOT_FOUND", null);
                default -> throw problem;
            };
        }
    }
}
