package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dto.OrderView;
import com.dc.service.tool.ShipmentTool;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShipmentServiceTest {
    private final OrderService orders = mock(OrderService.class);
    private final ShipmentService disabled = new ShipmentService(orders, JsonMapper.builder().build(), "");

    @Test
    void ownershipIsCheckedBeforeTryingEvenAnUnavailableProvider() {
        when(orders.find(1002, "a1")).thenThrow(ApiProblem.missing());
        when(orders.find(1001, "a1")).thenReturn(new OrderView(1001, "A-1001", List.of()));
        assertEquals("NOT_FOUND", assertThrows(ApiProblem.class, () -> disabled.find(1002, "a1")).code());
        assertEquals("SHIPPING_UNAVAILABLE", assertThrows(ApiProblem.class, () -> disabled.find(1001, "a1")).code());
    }

    @Test
    void decodesOnlyExpectedResultForThisOrder() {
        McpSchema.CallToolResult text = McpSchema.CallToolResult.builder(List.of(
                new McpSchema.TextContent("""
                        {"orderId":1001,"status":"IN_TRANSIT","detail":"已发出"}
                        """))).build();
        assertEquals(new ShipmentService.Shipment(1001, "IN_TRANSIT", "已发出"), disabled.decode(1001, text));
        assertEquals("SHIPPING_UNAVAILABLE", assertThrows(ApiProblem.class, () -> disabled.decode(1002, text)).code());

        McpSchema.CallToolResult bogus = McpSchema.CallToolResult.builder()
                .structuredContent(Map.of("orderId", 1001, "status", "INVALID", "detail", "不支持"))
                .build();
        assertThrows(ApiProblem.class, () -> disabled.decode(1001, bogus));
    }

    @Test
    void chatToolBindsTheAuthenticatedCustomerAndKeepsFailuresLocal() {
        when(orders.findByReference("A-1001", "a1")).thenReturn(new OrderView(1001, "A-1001", List.of()));
        when(orders.findByReference("B-1002", "a1")).thenThrow(ApiProblem.missing());
        ShipmentTool tool = new ShipmentTool("a1", disabled);
        assertEquals("SHIPPING_UNAVAILABLE", tool.findShipment("A-1001").status());
        assertEquals("NOT_FOUND", tool.findShipment("B-1002").status());
        assertEquals("INVALID_REFERENCE", tool.findShipment("https://elsewhere").status());
        verify(orders).findByReference("B-1002", "a1");
    }
}
