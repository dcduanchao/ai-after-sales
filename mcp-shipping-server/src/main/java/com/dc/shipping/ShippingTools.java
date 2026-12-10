package com.dc.shipping;

import java.util.Map;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ShippingTools {

    private static final Map<Long, Shipment> FIXTURES = Map.of(
            1001L, new Shipment(1001L, "IN_TRANSIT", "已从上海分拨中心发出"),
            1002L, new Shipment(1002L, "DELIVERED", "包裹已签收"));

    private final JsonMapper json;

    public ShippingTools(JsonMapper json) {
        this.json = json;
    }

    @McpTool(name = "track_shipment",
            description = "Look up demo shipment status for an order already authorized by the host application",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true,
                    destructiveHint = false, openWorldHint = false))
    public String trackShipment(
            @McpToolParam(description = "Authorized positive business order ID", required = true) long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("orderId must be positive");
        }
        Shipment result = FIXTURES.getOrDefault(orderId, new Shipment(orderId, "NOT_FOUND", "暂无物流记录"));
        return json.writeValueAsString(result);
    }

    private record Shipment(long orderId, String status, String detail) {
    }
}
