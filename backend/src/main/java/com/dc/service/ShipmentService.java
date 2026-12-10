package com.dc.service;

import com.dc.common.ApiProblem;
import com.dc.dto.OrderView;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Service
public class ShipmentService {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final Set<String> STATUSES = Set.of("PENDING", "IN_TRANSIT", "OUT_FOR_DELIVERY", "DELIVERED", "NOT_FOUND");

    public record Shipment(long orderId, String status, String detail) { }

    private final OrderService orders;
    private final ObjectMapper json;
    private final ObjectReader reader;
    private final URI endpoint;
    private final Semaphore slots = new Semaphore(8);

    public ShipmentService(OrderService orders, ObjectMapper json, @Value("${app.shipping.mcp-url:}") String mcpUrl) {
        this.orders = orders;
        this.json = json;
        this.reader = json.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.endpoint = mcpUrl.isBlank() ? null : parseEndpoint(mcpUrl);
    }

    public Shipment find(long orderId, String username) {
        return remote(orders.find(orderId, username).id());
    }

    public Shipment findByReference(String reference, String username) {
        OrderView order = orders.findByReference(reference, username);
        return remote(order.id());
    }

    private Shipment remote(long orderId) {
        // This runs only after the local order ownership query has returned and ended its DB transaction.
        if (endpoint == null || !slots.tryAcquire()) throw unavailable();
        try {
            HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                    .builder(endpoint.getScheme() + "://" + endpoint.getRawAuthority())
                    .endpoint(endpoint.getRawPath())
                    .connectTimeout(TIMEOUT)
                    .requestBuilder(HttpRequest.newBuilder().timeout(TIMEOUT))
                    .openConnectionOnStartup(false)
                    .maxResponseSize(16_384)
                    .build();
            // Lazy per lookup so the backend can start or recover while the optional MCP process is down.
            try (McpSyncClient client = McpClient.sync(transport)
                    .initializationTimeout(TIMEOUT).requestTimeout(TIMEOUT).build()) {
                client.initialize();
                McpSchema.CallToolResult result = client.callTool(
                        new McpSchema.CallToolRequest("track_shipment", Map.of("orderId", orderId)));
                return decode(orderId, result);
            }
        } catch (RuntimeException error) {
            // Do not expose raw upstream responses, tool arguments or transport details.
            throw unavailable();
        } finally {
            slots.release();
        }
    }

    Shipment decode(long orderId, McpSchema.CallToolResult result) {
        if (result == null || Boolean.TRUE.equals(result.isError())) throw unavailable();
        JsonNode data;
        if (result.structuredContent() != null) {
            data = json.valueToTree(result.structuredContent());
        } else if (result.content().size() == 1 && result.content().getFirst() instanceof McpSchema.TextContent text) {
            data = reader.readValue(text.text());
        } else {
            throw unavailable();
        }
        if (data == null || !data.isObject()) throw unavailable();
        JsonNode id = data.path("orderId");
        JsonNode status = data.path("status");
        JsonNode detail = data.path("detail");
        if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() != orderId
                || !status.isString() || !STATUSES.contains(status.asString())
                || !detail.isString() || detail.asString().isBlank() || detail.asString().length() > 200) {
            throw unavailable();
        }
        return new Shipment(orderId, status.asString(), detail.asString());
    }

    private static URI parseEndpoint(String config) {
        URI uri = URI.create(config);
        if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null
                || uri.getRawPath().isBlank() || uri.getUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("app.shipping.mcp-url must be an HTTP(S) MCP endpoint");
        }
        return uri;
    }

    private static ApiProblem unavailable() {
        return new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "SHIPPING_UNAVAILABLE", "物流暂不可查，请稍后重试");
    }
}
