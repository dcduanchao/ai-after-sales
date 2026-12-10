package com.dc.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class FakeOpenAi implements AutoCloseable {
    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    final ConcurrentLinkedQueue<JsonNode> requests = new ConcurrentLinkedQueue<>();

    FakeOpenAi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(workers);
        server.createContext("/v1/chat/completions", this::handle);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @Override
    public void close() {
        server.stop(0);
        workers.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Connection", "close");
            JsonNode request = json.readTree(exchange.getRequestBody());
            requests.add(request);
            String question = "";
            List<JsonNode> results = new ArrayList<>();
            JsonNode messages = request.path("messages");
            int current = -1;
            for (int i = messages.size() - 1; i >= 0; i--) {
                if ("user".equals(messages.path(i).path("role").asText())) {
                    current = i;
                    question = messages.path(i).path("content").asText();
                    break;
                }
            }
            for (int i = current + 1; i < messages.size(); i++) {
                JsonNode message = messages.path(i);
                if ("tool".equals(message.path("role").asText())) results.add(json.readTree(message.path("content").asText()));
            }
            if (request.path("stream").asBoolean()) {
                stream(exchange, question, results);
                return;
            }
            if (question.contains("模拟上游故障")) {
                send(exchange, 400, Map.of("error", Map.of("message", "fake-private-error", "type", "invalid_request_error")));
                return;
            }
            if (question.contains("循环")) {
                tools(exchange, tool("loop", "find_my_order", Map.of("orderReference", "1001")));
            } else if (question.contains("另一位")) {
                if (results.isEmpty()) {
                    String caseId = question.substring(question.lastIndexOf(' ') + 1);
                    tools(exchange, tool("other-order", "find_my_order", Map.of("orderReference", "A-1001")),
                            tool("other-item", "check_refund_eligibility", Map.of("orderItemId", 10011)),
                            tool("other-case", "find_my_after_sale", Map.of("caseId", Long.parseLong(caseId))));
                } else {
                    answer(exchange, results.size() == 3 && results.stream().allMatch(result ->
                            "NOT_FOUND".equals(result.path("status").asText()) && result.path("data").isNull())
                            ? "未找到该记录。" : "测试错误：越权工具返回了数据。");
                }
            } else if (question.contains("退款进度")) {
                if (results.isEmpty()) tools(exchange, tool("case-list", "list_my_recent_after_sales", Map.of()));
                else answer(exchange, "真实工单状态：" + results.getFirst().path("data").path(0).path("status").asText());
            } else if (question.contains("A-1001")) {
                if (results.isEmpty()) {
                    tools(exchange, tool("order", "find_my_order", Map.of("orderReference", "A-1001")));
                } else if (results.size() == 1) {
                    long item = results.getFirst().path("data").path("items").path(0).path("id").asLong();
                    tools(exchange, tool("eligibility", "check_refund_eligibility", Map.of("orderItemId", item)));
                } else {
                    boolean eligible = results.getLast().path("data").path("eligible").asBoolean();
                    answer(exchange, eligible ? "A-1001 的商品可申请模拟退款，仍需人工审批。" : "不符合退款资格。");
                }
            } else {
                answer(exchange, "签收未满七天可咨询退款，实际资格以系统校验为准。");
            }
        }
    }

    private void stream(HttpExchange exchange, String question, List<JsonNode> results) throws IOException {
        if (question.contains("流故障")) {
            send(exchange, 400, Map.of("error", Map.of("message", "fake-provider-private-error", "type", "invalid_request_error")));
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.sendResponseHeaders(200, 0);
        if (question.equals("M2 模型卡住")) {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return;
        }
        if (question.equals("M2 模型参数损坏")) {
            chunk(exchange, Map.of("role", "assistant", "tool_calls", List.of(Map.of(
                    "index", 0, "id", "malformed", "type", "function", "function",
                    Map.of("name", "find_my_order", "arguments", "{private-invalid")))), null);
            chunk(exchange, Map.of(), "tool_calls");
            event(exchange, "[DONE]");
            return;
        }
        if (question.startsWith("申请退款测试") || question.startsWith("跳过资格测试")) {
            String reason = question.startsWith("申请退款测试") ? "NOT_NEEDED" : "";
            if (results.isEmpty() && !question.startsWith("跳过资格测试")) {
                if (question.contains("过期")) streamTool(exchange, "find_my_order", Map.of("orderReference", "1003"), 0);
                else streamTool(exchange, "find_my_order", Map.of("orderReference", "1001"), 0);
            } else if (results.size() == 1 && !question.startsWith("跳过资格测试")) {
                long itemId = question.contains("过期") ? 10031L : 10011L;
                streamTool(exchange, "check_refund_eligibility", Map.of("orderItemId", itemId), 1);
            } else if ((results.size() == 2 && !question.startsWith("跳过资格测试")) || results.isEmpty()) {
                long itemId = question.contains("过期") ? 10031L : 10011L;
                streamTool(exchange, "create_refund_request", Map.of("orderItemId", itemId, "reasonCode", reason, "remark", "示例备注"), 2);
            } else {
                String text = results.getLast().path("status").asText();
                chunk(exchange, Map.of("role", "assistant", "content", text), "stop");
            }
            event(exchange, "[DONE]");
            return;
        }
        if (results.isEmpty()) {
            chunk(exchange, Map.of("role", "assistant", "content", "正在核实。"), null);
            String reference = question.contains("他人") ? "A-1002" : "A-1001";
            String args = json.writeValueAsString(Map.of("orderReference", reference));
            int cut = args.length() / 2;
            chunk(exchange, Map.of("tool_calls", List.of(Map.of("index", 0, "id", "stream-order", "type", "function",
                    "function", Map.of("name", "find_my_order", "arguments", args.substring(0, cut))))), null);
            chunk(exchange, Map.of("tool_calls", List.of(Map.of("index", 0,
                    "function", Map.of("arguments", args.substring(cut))))), null);
            chunk(exchange, Map.of(), "tool_calls");
        } else {
            JsonNode result = results.getLast();
            String text = "OK".equals(result.path("status").asText())
                    ? "### 查询结果\n\n| 订单号 | 状态 |\n| --- | --- |\n| **"
                        + result.path("data").path("orderNo").asText() + "** | 已找到 |"
                    : "**未找到该记录。**";
            int cut = text.length() / 2;
            chunk(exchange, Map.of("role", "assistant", "content", text.substring(0, cut)), null);
            chunk(exchange, Map.of("content", text.substring(cut)), null);
            chunk(exchange, Map.of(), "stop");
        }
        event(exchange, "[DONE]");
    }

    private void streamTool(HttpExchange exchange, String name, Map<String, Object> args, int turn) throws IOException {
        Map<String, Object> call = new java.util.LinkedHashMap<>(tool("refund-tool-" + turn, name, args));
        call.put("index", 0);
        chunk(exchange, Map.of("role", "assistant", "tool_calls", List.of(call)), null);
        chunk(exchange, Map.of(), "tool_calls");
    }

    private void chunk(HttpExchange exchange, Map<String, Object> delta, String finish) throws IOException {
        Map<String, Object> choice = new java.util.LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("delta", delta);
        choice.put("finish_reason", finish);
        event(exchange, json.writeValueAsString(Map.of("id", "fake-stream", "object", "chat.completion.chunk",
                "created", 1800000000, "model", "offline-support-model", "choices", List.of(choice))));
    }

    private void event(HttpExchange exchange, String data) throws IOException {
        exchange.getResponseBody().write(("data: " + data + "\n\n").getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
    }

    private Map<String, Object> tool(String id, String name, Map<String, Object> args) {
        return Map.of("id", id, "type", "function", "function", Map.of("name", name, "arguments", json.writeValueAsString(args)));
    }

    @SafeVarargs
    private final void tools(HttpExchange exchange, Map<String, Object>... calls) throws IOException {
        completion(exchange, Map.of("role", "assistant", "content", "", "tool_calls", List.of(calls)), "tool_calls");
    }

    private void answer(HttpExchange exchange, String text) throws IOException {
        completion(exchange, Map.of("role", "assistant", "content", text), "stop");
    }

    private void completion(HttpExchange exchange, Map<String, Object> message, String finish) throws IOException {
        send(exchange, 200, Map.of("id", "fake-chat", "object", "chat.completion", "created", 1800000000,
                "model", "offline-support-model", "choices", List.of(Map.of("index", 0, "message", message, "finish_reason", finish)),
                "usage", Map.of("prompt_tokens", 20, "completion_tokens", 12, "total_tokens", 32)));
    }

    private void send(HttpExchange exchange, int status, Map<String, Object> response) throws IOException {
        byte[] bytes = json.writeValueAsString(response).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
