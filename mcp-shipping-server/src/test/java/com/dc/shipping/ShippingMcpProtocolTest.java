package com.dc.shipping;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ShippingMcpProtocolTest {

    private static HttpClient http;
    private static ConfigurableApplicationContext application;
    private static int port;
    private final JsonMapper json = JsonMapper.builder().build();

    private String sessionId;
    private String protocolVersion;
    private int callId = 2;

    @BeforeAll
    static void startServer() {
        application = SpringApplication.run(ShippingMcpApplication.class, "--server.port=0", "--server.address=127.0.0.1");
        port = ((WebServerApplicationContext) application).getWebServer().getPort();
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterAll
    static void stopServer() {
        if (http != null) {
            http.close();
        }
        if (application != null) {
            application.close();
        }
    }

    @BeforeEach
    void openSession() throws Exception {
        HttpResponse<String> response = post("""
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                  "protocolVersion":"2025-06-18","capabilities":{},
                  "clientInfo":{"name":"after-sales-protocol-test","version":"1.0"}
                }}
                """);
        JsonNode initialized = body(response);
        assertThat(initialized.path("id").asInt()).isEqualTo(1);
        assertThat(initialized.path("result").path("serverInfo").path("name").stringValue())
                .isEqualTo("after-sales-shipping");
        JsonNode capabilities = initialized.path("result").path("capabilities");
        assertThat(capabilities.has("tools")).isTrue();
        assertThat(capabilities.has("resources")).isFalse();
        assertThat(capabilities.has("prompts")).isFalse();
        protocolVersion = initialized.path("result").path("protocolVersion").stringValue();
        assertThat(protocolVersion).isNotBlank();
        sessionId = response.headers().firstValue("Mcp-Session-Id").orElseThrow();
        assertThat(post("""
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """).statusCode()).isEqualTo(202);
    }

    @Test
    void listsOnlyReadOnlyShippingToolAndRequiredIntegerId() throws Exception {
        JsonNode listed = body(post("""
                {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                """));
        assertThat(listed.path("id").asInt()).isEqualTo(2);
        JsonNode tools = listed.path("result").path("tools");
        assertThat(tools.size()).isEqualTo(1);
        JsonNode tool = tools.get(0);
        assertThat(tool.path("name").stringValue()).isEqualTo("track_shipment");
        assertThat(tool.path("annotations").path("readOnlyHint").asBoolean()).isTrue();
        JsonNode schema = tool.path("inputSchema");
        assertThat(schema.path("properties").path("orderId").path("type").stringValue()).isEqualTo("integer");
        assertThat(schema.path("required").get(0).stringValue()).isEqualTo("orderId");
    }

    @Test
    void returnsStableStatusesForBothDemoOrders() throws Exception {
        assertShipment(1001, "IN_TRANSIT", "已从上海分拨中心发出");
        assertShipment(1002, "DELIVERED", "包裹已签收");
    }

    @Test
    void reportsMissingOrderWithoutInventingTrackingInformation() throws Exception {
        assertShipment(1003, "NOT_FOUND", "暂无物流记录");
    }

    @Test
    void rejectsNonpositiveOrderId() throws Exception {
        JsonNode error = call(0);
        assertThat(error.has("error") || error.path("result").path("isError").asBoolean()).isTrue();
    }

    private void assertShipment(long orderId, String status, String detail) throws Exception {
        JsonNode response = call(orderId);
        assertThat(response.path("id").asInt()).isEqualTo(callId);
        assertThat(response.has("error")).isFalse();
        JsonNode result = response.path("result");
        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("content").size()).isEqualTo(1);
        JsonNode content = result.path("content").get(0);
        assertThat(content.path("type").stringValue()).isEqualTo("text");
        JsonNode shipment = json.readTree(content.path("text").stringValue());
        assertThat(shipment.path("orderId").asLong()).isEqualTo(orderId);
        assertThat(shipment.path("status").stringValue()).isEqualTo(status);
        assertThat(shipment.path("detail").stringValue()).isEqualTo(detail);
        assertThat(shipment.size()).isEqualTo(3);
    }

    private JsonNode call(long orderId) throws Exception {
        return body(post("""
                {"jsonrpc":"2.0","id":%d,"method":"tools/call","params":{
                  "name":"track_shipment","arguments":{"orderId":%d}
                }}
                """.formatted(++callId, orderId)));
    }

    private HttpResponse<String> post(String payload) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload));
        if (sessionId != null) {
            request.header("Mcp-Session-Id", sessionId).header("MCP-Protocol-Version", protocolVersion);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String raw = response.body();
        if (response.headers().firstValue("Content-Type").orElse("").contains("text/event-stream")) {
            raw = raw.lines().filter(line -> line.startsWith("data:"))
                    .map(line -> line.substring(5).trim()).filter(line -> !line.isEmpty())
                    .findFirst().orElseThrow();
        }
        return json.readTree(raw);
    }
}
