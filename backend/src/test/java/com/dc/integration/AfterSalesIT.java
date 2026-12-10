package com.dc.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.dc.common.ApiProblem;
import com.dc.dto.AfterSaleCaseView;
import com.dc.dto.CurrentUser;
import com.dc.dto.OrderView;
import com.dc.dto.RefundReceipt;
import com.dc.service.AfterSaleService;
import com.dc.service.MockRefundGateway;
import com.dc.service.RefundGateway;
import com.dc.service.OrderService;
import com.dc.service.tool.CustomerSupportTools;
import com.dc.service.RefundTransactionService;
import com.dc.service.SupportConversationService;
import com.dc.worker.RefundWorker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.sql.Timestamp;
import org.springframework.dao.QueryTimeoutException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "app.worker.enabled=false",
        "app.ai.idle-timeout=1500ms",
        "app.auth.jwt-secret=",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema/mysql57.sql",
        "spring.datasource.hikari.connection-init-sql=SET @after_sales_seed_demo=1, @after_sales_demo_now='2026-12-09 00:00:00'"
})
@AutoConfigureMockMvc
class AfterSalesIT {
    private static FakeOpenAi fakeOpenAi;
    private static final String PASSWORD = "123456";
    private static final String ROOT = "/api/v1";
    private static final String BODY = """
            {"orderItemId":10011,"reasonCode":"NOT_NEEDED","remark":"demo"}
            """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate sql;
    @Autowired AfterSaleService cases;
    @Autowired OrderService orders;
    @Autowired RefundTransactionService transactions;
    @Autowired SupportConversationService conversations;
    @Autowired MockRefundGateway gateway;
    @Autowired Clock clock;

    @TestConfiguration
    static class FixedTime {
        @Bean @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry registry) throws IOException {
        fakeOpenAi = new FakeOpenAi();
        registry.add("spring.ai.model.chat", () -> "openai");
        registry.add("spring.ai.model.embedding", () -> "none");
        registry.add("spring.ai.openai.base-url", fakeOpenAi::url);
        registry.add("spring.ai.openai.api-key", () -> "offline-not-a-real-key");
        registry.add("spring.ai.openai.chat.model", () -> "offline-support-model");
        registry.add("spring.ai.openai.timeout", () -> "5s");
        registry.add("spring.ai.openai.max-retries", () -> "0");
        registry.add("spring.ai.openai.chat.api", () -> "chat-completions");
        String jdbcUrl = System.getenv("M1_TEST_JDBC_URL");
        if (jdbcUrl != null && !jdbcUrl.isBlank()) {
            java.net.URI target = java.net.URI.create(jdbcUrl.substring("jdbc:".length()));
            if (!"mysql".equals(target.getScheme()) || !"/after_sales_it".equals(target.getPath()) || target.getUserInfo() != null)
                throw new IllegalStateException("External tests must target the dedicated after_sales_it database");
            String user = System.getenv("M1_TEST_DB_USER");
            String password = System.getenv("M1_TEST_DB_PASSWORD");
            if (user == null || password == null)
                throw new IllegalStateException("Explicit disposable MySQL test credentials are required");
            registry.add("spring.datasource.url", () -> jdbcUrl);
            registry.add("spring.datasource.username", () -> user);
            registry.add("spring.datasource.password", () -> password);
        } else {
            MySQLContainer db = new MySQLContainer(System.getenv().getOrDefault("M1_TEST_MYSQL_IMAGE", "mysql:5.7.44"));
            db.withDatabaseName("after_sales_it");
            db.withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci");
            db.start();
            registry.add("spring.datasource.url", db::getJdbcUrl);
            registry.add("spring.datasource.username", db::getUsername);
            registry.add("spring.datasource.password", db::getPassword);
        }
    }

    @AfterAll
    static void stopMockProvider() {
        if (fakeOpenAi != null) fakeOpenAi.close();
    }

    @BeforeEach
    void cleanTransactions() {
        fakeOpenAi.requests.clear();
        sql.update("DELETE FROM AI_SESSION");
        for (String table : List.of("support_message", "support_conversation", "audit_log", "outbox_event", "mock_refund_ledger", "refund", "idempotency_record", "after_sale_case")) {
            sql.update("DELETE FROM " + table);
        }
    }

    @Test
    void schemaUsesAutoIncrementIdsWithoutForeignKeysAndPreservesComments() {
        // Spring AI manages AI_SESSION* separately from the fifteen business tables.
        assertEquals(3L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND COLUMN_TYPE LIKE '%unsigned'
                AND ((TABLE_NAME='sales_order_item' AND COLUMN_NAME='paid_minor')
                     OR (TABLE_NAME IN ('after_sale_case','mock_refund_ledger') AND COLUMN_NAME='amount_minor'))
                """, Long.class));
        assertEquals(15L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA=DATABASE() AND ENGINE='InnoDB'
                  AND LOWER(TABLE_NAME) NOT IN ('ai_session','ai_session_index','ai_session_event')
                """, Long.class));
        assertEquals(15L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND LOWER(TABLE_NAME) NOT IN ('ai_session','ai_session_index','ai_session_event')
                  AND COLUMN_NAME='id'
                  AND COLUMN_KEY='PRI' AND EXTRA LIKE '%auto_increment%'
                """, Long.class));
        assertEquals(15L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA=DATABASE() AND CONSTRAINT_NAME='PRIMARY'
                  AND LOWER(TABLE_NAME) NOT IN ('ai_session','ai_session_index','ai_session_event')
                """, Long.class));
        assertEquals(0L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS
                WHERE CONSTRAINT_SCHEMA=DATABASE()
                  AND LOWER(TABLE_NAME) NOT IN ('ai_session','ai_session_index','ai_session_event')
                """, Long.class));
        assertEquals(0L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND COLUMN_COMMENT=''
                  AND LOWER(TABLE_NAME) NOT IN ('ai_session','ai_session_index','ai_session_event')
                """, Long.class));
        assertEquals(0L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_COMMENT=''
                  AND LOWER(TABLE_NAME) NOT IN ('ai_session','ai_session_index','ai_session_event')
                """, Long.class));
    }

    @Test
    void assistantPageUsesVersionedAssetsAndRevalidatesCachedCopies() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/app.js?v=assistant-5")));
        mvc.perform(get("/app.js").queryParam("v", "assistant-5")).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/assistant.js?v=assistant-5")));
        mvc.perform(get("/assistant.js").queryParam("v", "assistant-5")).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("assistant-panel")));
    }

    @Test
    void browserEntryPointAndRealLoginThenRefund() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk());
        String buyer = login("a1");
        mvc.perform(get(ROOT + "/orders/1001").header(HttpHeaders.AUTHORIZATION, buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].paidMinor").value(299900));
        MvcResult submitted = mvc.perform(post(ROOT + "/after-sales").header(HttpHeaders.AUTHORIZATION, buyer)
                        .header("Idempotency-Key", "browser").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("SUBMITTED")).andReturn();
        long id = json.readTree(submitted.getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(post(ROOT + "/staff/after-sales/" + id + "/decision").header(HttpHeaders.AUTHORIZATION, login("s1"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\",\"expectedVersion\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUND_PENDING"));
        new RefundWorker(transactions, gateway).tick();
        mvc.perform(get(ROOT + "/after-sales/" + id).header(HttpHeaders.AUTHORIZATION, buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"))
                .andExpect(jsonPath("$.refundNo").isString());
    }

    @Test
    void deniesAnonymousCrossCustomerWrongRoleAndCrossStore() throws Exception {
        long id = start().id();
        mvc.perform(get(ROOT + "/orders/1001")).andExpect(status().isUnauthorized());
        mvc.perform(get(ROOT + "/orders/1002").header(HttpHeaders.AUTHORIZATION, login("a1"))).andExpect(status().isNotFound());
        mvc.perform(get(ROOT + "/after-sales/" + id).header(HttpHeaders.AUTHORIZATION, login("a2"))).andExpect(status().isNotFound());
        mvc.perform(post(ROOT + "/after-sales")
                .header("Idempotency-Key", "auth-required").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(ROOT + "/staff/after-sales/" + id + "/decision").header(HttpHeaders.AUTHORIZATION, login("a1"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\",\"expectedVersion\":0}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(ROOT + "/staff/after-sales/" + id + "/decision").header(HttpHeaders.AUTHORIZATION, login("s2"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\",\"expectedVersion\":0}"))
                .andExpect(status().isNotFound());
        assertTrue(cases.listStaff("s2", null, 0, 25).isEmpty());
        assertEquals(id, cases.listStaff("s1", "SUBMITTED", 0, 25).getFirst().id());
    }

    @Test
    void oneOrderReturnsEveryLineAndRecentOrdersAreBuyerScoped() throws Exception {
        sql.update("""
                INSERT INTO sales_order_item(id, order_id, product_name, paid_minor, currency, signed_at)
                VALUES (10012, 1001, '空调安装服务', 12000, 'CNY', NULL)
                """);
        try {
            mvc.perform(get(ROOT + "/orders/1001").header(HttpHeaders.AUTHORIZATION, login("a1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(2))
                    .andExpect(jsonPath("$.items[0].id").value(10011))
                    .andExpect(jsonPath("$.items[1].id").value(10012))
                    .andExpect(jsonPath("$.items[1].orderId").value(1001))
                    .andExpect(jsonPath("$.items[1].signedAt").doesNotExist());
            List<OrderView> latest = orders.findTenOrder("a1");
            OrderView parent = latest.stream().filter(order -> order.id() == 1001).findFirst().orElseThrow();
            assertEquals(2, parent.items().size());
            assertTrue(latest.stream().noneMatch(order -> order.id() == 1002));
            CustomerSupportTools.Result<List<CustomerSupportTools.OrderSummary>> recent =
                    new CustomerSupportTools("a2", orders, cases).recentOrders();
            assertEquals("OK", recent.status());
            assertEquals(Set.of(1002L, 1004L), recent.data().stream().map(CustomerSupportTools.OrderSummary::id).collect(java.util.stream.Collectors.toSet()));
        } finally {
            sql.update("DELETE FROM sales_order_item WHERE id=10012");
        }
    }

    @Test
    void checksEligibilityAndRejectsExpiredSubmission() throws Exception {
        mvc.perform(post(ROOT + "/after-sales/eligibility").header(HttpHeaders.AUTHORIZATION, login("a1"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"orderItemId\":10031}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.reason").value("REFUND_WINDOW_EXPIRED"));
        ApiProblem error = assertThrows(ApiProblem.class, () -> cases.submit("a1", 10031, "OTHER", null, "too-late"));
        assertEquals(422, error.status().value());
        assertEquals(0, count("idempotency_record"));
    }

    @Test
    void sameKeyConcurrentReplayAndConflict() throws Exception {
        List<Object> outcomes = parallel(
                () -> cases.submit("a1", 10011, "OTHER", null, "same"),
                () -> cases.submit("a1", 10011, "OTHER", null, "same"));
        assertInstanceOf(AfterSaleCaseView.class, outcomes.getFirst());
        assertEquals(outcomes.getFirst(), outcomes.getLast());
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", assertThrows(ApiProblem.class,
                () -> cases.submit("a1", 10011, "OTHER", "different", "same")).code());
        assertEquals(1, count("after_sale_case"));
    }

    @Test
    void differentKeysCannotDuplicateActiveOrAlreadyRefunded() throws Exception {
        List<Object> outcomes = parallel(
                () -> cases.submit("a1", 10011, "OTHER", null, "left"),
                () -> cases.submit("a1", 10011, "OTHER", null, "right"));
        assertEquals(1, outcomes.stream().filter(AfterSaleCaseView.class::isInstance).count());
        assertTrue(outcomes.contains("ACTIVE_CASE_EXISTS"));
        long id = cases.listMine("a1", 0, 10).getFirst().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        new RefundWorker(transactions, gateway).tick();
        assertEquals("ALREADY_REFUNDED", assertThrows(ApiProblem.class,
                () -> cases.submit("a1", 10011, "OTHER", null, "new-after-refund")).code());
        assertEquals(1, count("mock_refund_ledger"));
    }

    @Test
    void twoApproversCreateOneRefundOneEventAndOneApprovalAudit() throws Exception {
        long id = start().id();
        List<Object> outcomes = parallel(() -> cases.decide("s1", id, "APPROVE", 0, null),
                () -> cases.decide("s1", id, "APPROVE", 0, null));
        assertEquals(1, outcomes.stream().filter(AfterSaleCaseView.class::isInstance).count());
        assertTrue(outcomes.contains("CASE_STATE_CONFLICT"));
        assertEquals(1, count("refund"));
        assertEquals(1, count("outbox_event"));
        assertEquals(2, count("audit_log"));
    }

    @Test
    void rejectRequiresReasonAndExposesItToCustomer() {
        long id = start().id();
        assertEquals(400, assertThrows(ApiProblem.class, () -> cases.decide("s1", id, "REJECT", 0, " ")).status().value());
        cases.decide("s1", id, "REJECT", 0, "缺少材料");
        assertEquals("缺少材料", cases.findMine("a1", id).decisionReason());
        assertEquals(0, count("refund"));
    }

    @Test
    void twoWorkersCannotClaimTheSameOutboxEvent() throws Exception {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        List<Object> outcomes = parallel(
                () -> transactions.claim().isPresent(), () -> transactions.claim().isPresent());
        assertEquals(1, outcomes.stream().filter(Boolean.TRUE::equals).count());
        assertEquals(1, sql.queryForObject("SELECT attempts FROM outbox_event WHERE event_type='RefundRequested'", Integer.class));
    }

    @Test
    void expiredLeaseReconcilesRetainedGatewayReceiptAndIgnoresStaleWorker() {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        RefundTransactionService.Job old = transactions.claim().orElseThrow();
        RefundReceipt receipt = gateway.execute(old.refundNo(), old.amount(), old.currency());
        assertEquals("REFUND_PENDING", cases.findMine("a1", id).status());
        sql.update("UPDATE outbox_event SET lease_until=? WHERE id=?", java.sql.Timestamp.from(clock.instant()), old.eventId());
        new RefundWorker(transactions, gateway).tick();
        transactions.complete(old, receipt);
        assertEquals("REFUNDED", cases.findMine("a1", id).status());
        assertEquals(1, count("mock_refund_ledger"));
        assertEquals(2, count("outbox_event"));
        assertEquals(3, count("audit_log"));
    }

    @Test
    void crashBeforeProviderCallReclaimsAndSettles() {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        RefundTransactionService.Job crashed = transactions.claim().orElseThrow();
        assertEquals(0, count("mock_refund_ledger"));

        RefundWorker worker = new RefundWorker(transactions, gateway);
        worker.tick();
        assertEquals("REFUND_PENDING", cases.findMine("a1", id).status());

        sql.update("UPDATE outbox_event SET lease_until=? WHERE id=?", Timestamp.from(clock.instant()), crashed.eventId());
        worker.tick();

        assertEquals("REFUNDED", cases.findMine("a1", id).status());
        assertEquals(1, count("mock_refund_ledger"));
    }

    @Test
    void providerTimeoutAfterCommitReconcilesWithoutResending() {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        java.util.concurrent.atomic.AtomicInteger sends = new java.util.concurrent.atomic.AtomicInteger();
        RefundGateway lostResponse = new RefundGateway() {
            @Override
            public Optional<RefundReceipt> lookup(String refundNo) {
                return gateway.lookup(refundNo);
            }

            @Override
            public RefundReceipt execute(String refundNo, long amount, String currency) {
                sends.incrementAndGet();
                gateway.execute(refundNo, amount, currency);
                throw new QueryTimeoutException("simulated response timeout after provider commit");
            }
        };
        RefundWorker worker = new RefundWorker(transactions, lostResponse);

        worker.tick();
        assertEquals("REFUND_PENDING", cases.findMine("a1", id).status());
        assertEquals(1, count("mock_refund_ledger"));
        assertEquals("READY", sql.queryForObject("SELECT status FROM outbox_event WHERE event_type='RefundRequested'", String.class));
        assertEquals(Timestamp.from(clock.instant().plusSeconds(2)), sql.queryForObject(
                "SELECT next_attempt_at FROM outbox_event WHERE event_type='RefundRequested'", Timestamp.class));

        worker.tick();
        assertEquals("REFUND_PENDING", cases.findMine("a1", id).status());
        makeRefundRetryDue();

        worker.tick();
        assertEquals("REFUNDED", cases.findMine("a1", id).status());
        assertEquals(1, sends.get());
        assertEquals(1, count("mock_refund_ledger"));
    }

    @Test
    void exhaustedRefundDoesOneLastLookupAndRoutesUnknownResultToReview() {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        java.util.concurrent.atomic.AtomicInteger lookups = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger sends = new java.util.concurrent.atomic.AtomicInteger();
        RefundGateway alwaysTimesOut = new RefundGateway() {
            @Override
            public Optional<RefundReceipt> lookup(String refundNo) {
                lookups.incrementAndGet();
                return Optional.empty();
            }

            @Override
            public RefundReceipt execute(String refundNo, long amount, String currency) {
                sends.incrementAndGet();
                throw new QueryTimeoutException("simulated provider timeout");
            }
        };
        RefundWorker worker = new RefundWorker(transactions, alwaysTimesOut);
        for (int attempt = 1; attempt <= RefundTransactionService.MAX_ATTEMPTS; attempt++) {
            makeRefundRetryDue();
            worker.tick();
            assertEquals("REFUND_PENDING", cases.findMine("a1", id).status());
        }
        makeRefundRetryDue();
        worker.tick();
        worker.tick();

        assertEquals("REFUND_REVIEW", cases.findMine("a1", id).status());
        assertEquals(RefundTransactionService.MAX_ATTEMPTS + 1, lookups.get());
        assertEquals(RefundTransactionService.MAX_ATTEMPTS, sends.get());
        assertEquals(0, count("mock_refund_ledger"));
        assertEquals("RETRY_EXHAUSTED", sql.queryForObject("SELECT last_error FROM refund WHERE case_id=?", String.class, id));
    }

    @Test
    void duplicateEventsShareIdempotentProviderResultAndOneTerminalTransition() {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        sql.update("""
                INSERT INTO outbox_event (aggregate_id, event_type, aggregate_version, status, next_attempt_at)
                VALUES (?, 'RefundRequested', 2, 'READY', ?), (?, 'RefundRequested', 3, 'READY', ?)
                """, id, Timestamp.from(clock.instant()), id, Timestamp.from(clock.instant()));
        RefundTransactionService.Job first = transactions.claim().orElseThrow();
        RefundTransactionService.Job duplicate = transactions.claim().orElseThrow();
        assertEquals(first.refundNo(), duplicate.refundNo());

        RefundReceipt receipt = gateway.execute(first.refundNo(), first.amount(), first.currency());
        RefundReceipt duplicateReceipt = gateway.execute(duplicate.refundNo(), duplicate.amount(), duplicate.currency());
        transactions.complete(first, receipt);
        transactions.complete(duplicate, duplicateReceipt);
        new RefundWorker(transactions, gateway).tick();

        assertEquals(receipt.reference(), duplicateReceipt.reference());
        assertEquals("REFUNDED", cases.findMine("a1", id).status());
        assertEquals(1, count("mock_refund_ledger"));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM audit_log WHERE state_after='REFUNDED'", Integer.class));
        assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type='RefundSucceeded'", Integer.class));
        assertEquals(3, sql.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE event_type='RefundRequested' AND status='DONE'", Integer.class));
    }

    private void makeRefundRetryDue() {
        sql.update("UPDATE outbox_event SET next_attempt_at=? WHERE event_type='RefundRequested'",
                Timestamp.from(clock.instant()));
    }

    @Test
    void rejectsInvalidCredentialsAndInvalidTokensWithoutSession() throws Exception {
        mvc.perform(post(ROOT + "/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"a1\",\"password\":\"incorrect\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        String buyer = login("a1");
        mvc.perform(get(ROOT + "/auth/me").header(HttpHeaders.AUTHORIZATION, buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("CUSTOMER"));
        int signatureStart = buyer.lastIndexOf('.') + 1;
        String tampered = buyer.substring(0, signatureStart) + (buyer.charAt(signatureStart) == 'A' ? "B" : "A")
                + buyer.substring(signatureStart + 1);
        for (String bearer : List.of("Bearer malformed", tampered)) {
            mvc.perform(get(ROOT + "/auth/me").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    @Test
    void changesToRolesAndEnabledTakeEffectOnAlreadyIssuedTokens() throws Exception {
        String staff = login("s1");
        sql.update("UPDATE user_store_role SET role_name='CUSTOMER' WHERE user_id=21");
        try {
            mvc.perform(get(ROOT + "/staff/after-sales").header(HttpHeaders.AUTHORIZATION, staff))
                    .andExpect(status().isForbidden());
        } finally {
            sql.update("UPDATE user_store_role SET role_name='STAFF' WHERE user_id=21");
        }
        sql.update("UPDATE app_user SET enabled=0 WHERE id=21");
        try {
            mvc.perform(get(ROOT + "/auth/me").header(HttpHeaders.AUTHORIZATION, staff))
                    .andExpect(status().isUnauthorized());
        } finally {
            sql.update("UPDATE app_user SET enabled=1 WHERE id=21");
        }
    }

    @Test
    void assistantUsesOpenAiToolCallingToCheckOrderAndRefundEligibility() throws Exception {
        ask(login("a1"), "订单 A-1001 能退款吗？").andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("A-1001 的商品可申请模拟退款，仍需人工审批。"));
        assertEquals(3, fakeOpenAi.requests.size());
        JsonNode request = fakeOpenAi.requests.element();
        assertEquals("offline-support-model", request.path("model").asText());
        Set<String> tools = new HashSet<>();
        for (JsonNode entry : request.path("tools")) {
            JsonNode fn = entry.path("function");
            tools.add(fn.path("name").asText());
            assertFalse(fn.path("parameters").path("properties").has("username"));
            assertFalse(fn.path("parameters").path("properties").has("userId"));
        }
        assertEquals(Set.of("find_my_order", "find_my_all_order", "check_refund_eligibility", "find_my_after_sale", "list_my_recent_after_sales", "find_my_shipment"), tools);
        assertEquals(0, count("after_sale_case"));
        assertEquals(0, count("refund"));
    }

    @Test
    void assistantHasNoAccessToAnotherCustomersOrderItemOrCase() throws Exception {
        long caseId = start().id();
        ask(login("a2"), "查看另一位买家的订单、明细和工单 " + caseId).andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("未找到该记录。"));
        assertEquals(2, fakeOpenAi.requests.size());
        assertEquals(1, count("after_sale_case"));
        assertEquals(0, count("refund"));
    }

    @Test
    void assistantShowsCurrentCaseStatusAndRequiresCustomerJwt() throws Exception {
        long id = start().id();
        cases.decide("s1", id, "APPROVE", 0, null);
        mvc.perform(post(ROOT + "/assistant/chat").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("message", "退款进度"))))
                .andExpect(status().isUnauthorized());
        ask(login("s1"), "退款进度").andExpect(status().isForbidden());
        ask(login("a1"), "  ").andExpect(status().isBadRequest());
        assertTrue(fakeOpenAi.requests.isEmpty());
        ask(login("a1"), "我的退款进度").andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("真实工单状态：REFUND_PENDING"));
    }

    @Test
    void assistantCapsToolRoundsAndHidesProviderErrors() throws Exception {
        String buyer = login("a1");
        ask(buyer, "测试循环").andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_UNAVAILABLE"));
        assertEquals(4, fakeOpenAi.requests.size());
        ask(buyer, "模拟上游故障").andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("智能客服暂时无法回答，可以先在工作台查询订单或售后"));
        assertEquals(5, fakeOpenAi.requests.size());
    }

    @Test
    void streamsRealModelDeltasAndContinuesAfterSplitToolArguments() throws Exception {
        String body = streamAssistant(login("a1"), "流式查询 A-1001");
        assertTrue(body.contains("event:start"));
        assertTrue(body.contains("event:reset"), "Discard the pre-tool draft");
        assertTrue(body.contains("### 查询结果"));
        assertTrue(body.contains("**A-1001**"));
        assertTrue(body.contains("event:done"));
        assertFalse(body.contains("event:error"));
        assertEquals(2, fakeOpenAi.requests.size());
        assertTrue(fakeOpenAi.requests.stream().allMatch(request -> request.path("stream").asBoolean()));
        assertEquals(0, count("after_sale_case"));
    }

    @Test
    void streamingSessionReusesOnlyTheSignedInCustomersHistory() throws Exception {
        String firstQuestion = "会话回归：查询 A-1001";
        String buyer = login("a1");
        assertTrue(streamAssistant(buyer, firstQuestion).contains("event:done"));

        fakeOpenAi.requests.clear();
        assertTrue(streamAssistant(buyer, "同一客户继续查询").contains("event:done"));
        assertTrue(hasUserMessage(fakeOpenAi.requests.element(), firstQuestion));

        fakeOpenAi.requests.clear();
        assertTrue(streamAssistant(login("a2"), "查询他人订单").contains("event:done"));
        assertFalse(hasUserMessage(fakeOpenAi.requests.element(), firstQuestion));
    }

    private static boolean hasUserMessage(JsonNode request, String content) {
        for (JsonNode message : request.path("messages")) {
            if ("user".equals(message.path("role").asText()) && content.equals(message.path("content").asText())) {
                return true;
            }
        }
        return false;
    }

    @Test
    void streamKeepsCustomerScopeAndSanitizesFailures() throws Exception {
        String buyer = login("a1");
        String blocked = streamAssistant(buyer, "查询他人订单");
        assertTrue(blocked.contains("event:done"));
        assertFalse(blocked.contains("A-1002"));
        String error = streamAssistant(buyer, "测试流故障");
        assertTrue(error.contains("event:error"));
        assertTrue(error.contains("AI_UNAVAILABLE"));
        assertFalse(error.contains("fake-provider-private-error"));
        assertFalse(error.contains("event:done"));
        mvc.perform(post(ROOT + "/assistant/chat/stream").contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM).header(HttpHeaders.AUTHORIZATION, login("s1"))
                        .content(json.writeValueAsString(Map.of("message", "查看工单"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void assistantChecksEligibilityAndOnlyConfirmedCustomerCanCreateOneCase() throws Exception {
        String buyer = login("a1");
        String body = streamAssistant(buyer, "申请退款测试：不再需要");
        JsonNode draft = refundDraft(body);
        assertEquals("10011", draft.path("orderItemId").asText());
        assertEquals("NOT_NEEDED", draft.path("suggestedReason").asText());
        assertTrue(draft.path("reasons").size() > 1);
        String token = draft.path("confirmationToken").asText();
        assertFalse(token.isBlank());
        assertTrue(fakeOpenAi.requests.stream().noneMatch(request -> request.toString().contains(token)));
        assertEquals(0, count("after_sale_case"));
        assertEquals(0, count("outbox_event"));

        confirmRefund(login("a2"), token, "NOT_NEEDED").andExpect(status().isNotFound());
        confirmRefund(login("s1"), token, "NOT_NEEDED").andExpect(status().isForbidden());
        confirmRefund(buyer, token + "invalid", "NOT_NEEDED").andExpect(status().isConflict());
        confirmRefund(buyer, token, "GUESS").andExpect(status().isBadRequest());
        assertEquals(0, count("after_sale_case"));

        MvcResult first = confirmRefund(buyer, token, "NOT_NEEDED").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUBMITTED")).andReturn();
        long id = json.readTree(first.getResponse().getContentAsString()).path("id").asLong();
        confirmRefund(buyer, token, "NOT_NEEDED").andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(id));
        confirmRefund(buyer, token, "OTHER").andExpect(status().isConflict());
        assertEquals(1, count("after_sale_case"));
        assertEquals(0, count("refund"));
        assertEquals(0, count("outbox_event"));
    }

    @Test
    void assistantDoesNotOfferConfirmationForSkippedOrFailedEligibility() throws Exception {
        String buyer = login("a1");
        String skipped = streamAssistant(buyer, "跳过资格测试");
        assertTrue(skipped.contains("CHECK_ELIGIBILITY_FIRST"));
        assertFalse(skipped.contains("event:refund_confirmation"));
        String expired = streamAssistant(buyer, "申请退款测试：过期");
        assertFalse(expired.contains("event:refund_confirmation"));
        String otherBuyer = streamAssistant(login("a2"), "申请退款测试：他人明细");
        assertFalse(otherBuyer.contains("event:refund_confirmation"));
        assertEquals(0, count("after_sale_case"));
    }

    @Test
    void confirmingAQuoteRechecksTheAmountAndCurrentEligibility() throws Exception {
        String buyer = login("a1");
        String token = refundDraft(streamAssistant(buyer, "申请退款测试：金额变动")).path("confirmationToken").asText();
        sql.update("UPDATE sales_order_item SET paid_minor=paid_minor+1 WHERE id=10011");
        try {
            confirmRefund(buyer, token, "NOT_NEEDED").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("REFUND_QUOTE_CHANGED"));
            assertEquals(0, count("after_sale_case"));
        } finally {
            sql.update("UPDATE sales_order_item SET paid_minor=paid_minor-1 WHERE id=10011");
        }
        confirmRefund(buyer, token, "NOT_NEEDED").andExpect(status().isCreated());
    }

    private JsonNode refundDraft(String body) throws Exception {
        assertTrue(body.contains("event:done"));
        for (String line : body.split("\r?\n")) {
            if (!line.startsWith("data:")) continue;
            JsonNode event = json.readTree(line.substring(5).trim());
            if ("refund_confirmation".equals(event.path("type").asText())) return event.path("draft");
        }
        throw new AssertionError("No refund confirmation event");
    }

    private ResultActions confirmRefund(String bearer, String token, String reason) throws Exception {
        return mvc.perform(post(ROOT + "/assistant/refunds/confirm").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .content(json.writeValueAsString(Map.of("confirmationToken", token, "reasonCode", reason, "remark", "本人核对后的备注"))));
    }

    @Test
    void conversationRestoresFinalHistoryAndDoesNotExposeAnotherCustomersMessages() throws Exception {
        String buyer = login("a1");
        String question = "历史恢复测试 A-1001";
        assertTrue(streamAssistant(buyer, question).contains("event:done"));
        mvc.perform(get(ROOT + "/assistant/conversation").header(HttpHeaders.AUTHORIZATION, login("a1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].content").value(question))
                .andExpect(jsonPath("$.messages[1].content").value(org.hamcrest.Matchers.containsString("A-1001")))
                .andExpect(jsonPath("$.messages[1].content").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("正在核实"))));
        mvc.perform(get(ROOT + "/assistant/conversation").header(HttpHeaders.AUTHORIZATION, login("a2")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages").isEmpty());
        mvc.perform(get(ROOT + "/assistant/conversation")).andExpect(status().isUnauthorized());
    }

    @Test
    void handoffIsStoreScopedAndNeverAnswersWithAiUntilHumanFinishes() throws Exception {
        String buyer = login("a1");
        String staff = login("s1");
        String otherStore = login("s2");
        assertTrue(streamAssistant(buyer, "先前的私聊 A-1001").contains("event:done"));

        chatPost(buyer, "/assistant/conversation/handoff", Map.of("storeId", 2, "message", "他店"))
                .andExpect(status().isNotFound());
        chatPost(buyer, "/assistant/conversation/handoff", Map.of("storeId", 1, "message", "给店铺看的问题"))
                .andExpect(status().isNoContent());
        int modelCalls = fakeOpenAi.requests.size();
        assertTrue(streamAssistant(buyer, "人工阶段不走模型").contains("HUMAN_ACTIVE"));
        ask(buyer, "同步入口也不能回答").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HUMAN_ACTIVE"));
        assertEquals(modelCalls, fakeOpenAi.requests.size());

        String list = mvc.perform(get(ROOT + "/staff/conversations").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        JsonNode row = json.readTree(list).path(0);
        String key = row.path("handoffKey").asText();
        String staffPath = "/staff/conversations/" + row.path("id").asLong() + "/" + key;
        mvc.perform(get(ROOT + "/staff/conversations").header(HttpHeaders.AUTHORIZATION, otherStore))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        chatPost(otherStore, staffPath + "/claim", Map.of()).andExpect(status().isNotFound());
        chatPost(staff, staffPath + "/messages", Map.of("handoffKey", key, "message", "未接管"))
                .andExpect(status().isConflict());
        chatPost(staff, staffPath + "/claim", Map.of()).andExpect(status().isNoContent());
        chatPost(buyer, "/assistant/conversation/messages", Map.of("handoffKey", key, "message", "补充给人工"))
                .andExpect(status().isNoContent());
        chatPost(staff, staffPath + "/messages", Map.of("handoffKey", key, "message", "人工回复"))
                .andExpect(status().isNoContent());
        mvc.perform(get(ROOT + staffPath).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(3))
                .andExpect(jsonPath("$.messages[0].content").value("给店铺看的问题"));
        mvc.perform(get(ROOT + "/assistant/conversation").header(HttpHeaders.AUTHORIZATION, buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("HUMAN"))
                .andExpect(jsonPath("$.messages[4].content").value("人工回复"));
        assertEquals(modelCalls, fakeOpenAi.requests.size());
        chatPost(staff, staffPath + "/resolve", Map.of()).andExpect(status().isNoContent());
        assertTrue(streamAssistant(buyer, "恢复后的问题 A-1001").contains("event:done"));
        chatPost(buyer, "/assistant/conversation/handoff", Map.of("storeId", 1, "message", "第二次人工"))
                .andExpect(status().isNoContent());
        chatPost(staff, staffPath + "/claim", Map.of()).andExpect(status().isConflict());
    }

    @Test
    void policyLookupCitesOnlyTheSelectedStoreAndCurrentVersion() throws Exception {
        String buyer = login("a2");
        String question = "无理由退货期限是多久？";
        askPolicy(buyer, 1, question).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ANSWERED"))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("7 个自然日")))
                .andExpect(jsonPath("$.citations.length()").value(1))
                .andExpect(jsonPath("$.citations[0].storeName").value("店铺 A"))
                .andExpect(jsonPath("$.citations[0].title").value("售后服务政策（演示）"))
                .andExpect(jsonPath("$.citations[0].version").value("A-v2"))
                .andExpect(jsonPath("$.citations[0].section").value("§1 退货期限"))
                .andExpect(jsonPath("$.citations[0].effectiveFrom").value("2026-11-01"))
                .andExpect(jsonPath("$.citations[0].excerpt").value(org.hamcrest.Matchers.containsString("7 个自然日")));
        MvcResult other = askPolicy(buyer, 2, question).andExpect(status().isOk())
                .andExpect(jsonPath("$.citations.length()").value(1))
                .andExpect(jsonPath("$.citations[0].storeName").value("店铺 B"))
                .andExpect(jsonPath("$.citations[0].version").value("B-v2"))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("15 个自然日")))
                .andReturn();
        String body = other.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(body.contains("店铺 A"));
        assertFalse(body.contains("B-v1"));
        assertFalse(body.contains("5 个自然日内可申请无理由退货。"));
        mvc.perform(get(ROOT + "/assistant/conversation").header(HttpHeaders.AUTHORIZATION, buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("AI"))
                .andExpect(jsonPath("$.messages[1].content").value(org.hamcrest.Matchers.containsString("A-v2")))
                .andExpect(jsonPath("$.messages[3].content").value(org.hamcrest.Matchers.containsString("B-v2")));
        askPolicy(login("a1"), 2, question).andExpect(status().isNotFound());
        askPolicy(login("s2"), 2, question).andExpect(status().isForbidden());
        assertEquals(0, fakeOpenAi.requests.size());
    }

    @Test
    void emptyPolicyDoesNotFallBackToOlderOrOtherStoreAndSwitchesToScopedHumanQueue() throws Exception {
        String buyer = login("a2");
        String question = "退货运费谁承担？"; // B-v1 and A-v2 have answers; B-v2 does not.
        askPolicy(buyer, 2, question).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("NO_POLICY"))
                .andExpect(jsonPath("$.citations").isEmpty());
        expectPolicyHandoff(buyer, 2, question);
        askPolicy(buyer, 1, "退货期限？").andExpect(status().isConflict());
        assertEquals(0, fakeOpenAi.requests.size());
    }

    @Test
    void competingPolicyClausesAndSimultaneousActiveVersionsHandOffWithoutQuotingEither() throws Exception {
        String question = "无理由退货期限是多久？";
        String buyerA = login("a1");
        sql.update("""
                INSERT INTO support_policy_clause(version_id,topic_code,section_code,keywords,body)
                SELECT id,'RETURN_WINDOW','临时条款','退货时限','矛盾限制：一律不可退。'
                FROM support_policy_version WHERE store_id=1 AND version_code='A-v2'
                """);
        try {
            askPolicy(buyerA, 1, question).andExpect(status().isOk())
                    .andExpect(jsonPath("$.outcome").value("POLICY_CONFLICT"))
                    .andExpect(jsonPath("$.citations").isEmpty())
                    .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("不可退"))));
            expectPolicyHandoff(buyerA, 1, question);
        } finally {
            sql.update("DELETE FROM support_policy_clause WHERE section_code='临时条款'");
        }

        String buyerB = login("a2");
        sql.update("""
                INSERT INTO support_policy_version(store_id,version_code,title,effective_from,published)
                VALUES(2,'B-conflicting', '重复生效的政策','2026-11-01',TRUE)
                """);
        try {
            askPolicy(buyerB, 2, question).andExpect(status().isOk())
                    .andExpect(jsonPath("$.outcome").value("POLICY_CONFLICT"))
                    .andExpect(jsonPath("$.citations").isEmpty());
            expectPolicyHandoff(buyerB, 2, question);
        } finally {
            sql.update("DELETE FROM support_policy_version WHERE store_id=2 AND version_code='B-conflicting'");
        }
    }

    @Test
    void unpublishedAndFuturePolicyVersionsAreNeverSelected() throws Exception {
        sql.update("""
                INSERT INTO support_policy_version(store_id,version_code,title,effective_from,published) VALUES
                (1,'A-draft','未发布稿','2026-12-01',FALSE),
                (1,'A-future','未来版本','2036-12-01',TRUE)
                """);
        try {
            askPolicy(login("a1"), 1, "退货期限？").andExpect(status().isOk())
                    .andExpect(jsonPath("$.citations[0].version").value("A-v2"));
        } finally {
            sql.update("DELETE FROM support_policy_version WHERE store_id=1 AND version_code IN ('A-draft','A-future')");
        }
    }

    private ResultActions askPolicy(String auth, long store, String question) throws Exception {
        return chatPost(auth, "/assistant/policies/ask", Map.of("storeId", store, "question", question));
    }

    private void expectPolicyHandoff(String buyer, int store, String question) throws Exception {
        mvc.perform(get(ROOT + "/assistant/conversation").header(HttpHeaders.AUTHORIZATION, buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("WAITING"))
                .andExpect(jsonPath("$.messages[0].content").value(question));
        String staff = login("s" + store);
        MvcResult result = mvc.perform(get(ROOT + "/staff/conversations").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].storeId").value(store)).andReturn();
        JsonNode row = json.readTree(result.getResponse().getContentAsString()).get(0);
        String path = ROOT + "/staff/conversations/" + row.path("id").asLong() + "/" + row.path("handoffKey").asText();
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(1))
                .andExpect(jsonPath("$.messages[0].content").value(question));
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, login("s" + (3 - store))))
                .andExpect(status().isNotFound());
    }

    @Test
    void handoffCannotStartWhileAnAiTurnHoldsTheConversation() throws Exception {
        String buyer = login("a1");
        SupportConversationService.Lease lease = conversations.beginAi(new CurrentUser(11, "a1", List.of("CUSTOMER")), "活动中的请求");
        try {
            chatPost(buyer, "/assistant/conversation/handoff", Map.of("storeId", 1, "message", "转人工"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHAT_BUSY"));
            assertTrue(streamAssistant(buyer, "重复发送").contains("CHAT_BUSY"));
            assertTrue(fakeOpenAi.requests.isEmpty());
        } finally {
            conversations.abortAi(lease);
        }
        chatPost(buyer, "/assistant/conversation/handoff", Map.of("storeId", 1, "message", "已停止，转人工"))
                .andExpect(status().isNoContent());
    }

    @Test
    void mockTimeoutAndMalformedStructuredToolOutputDoNotSaveAnAiAnswerOrLockChat() throws Exception {
        String buyer = login("a1");
        String timeout = streamAssistant(buyer, "M2 模型卡住");
        assertTrue(timeout.contains("AI_TIMEOUT"));
        assertFalse(timeout.contains("event:done"));
        String malformed = streamAssistant(buyer, "M2 模型参数损坏");
        assertTrue(malformed.contains("AI_TOOL_OUTPUT_INVALID"));
        assertFalse(malformed.contains("private-invalid"));
        assertFalse(malformed.contains("event:done"));
        mvc.perform(get(ROOT + "/assistant/conversation").header(HttpHeaders.AUTHORIZATION, buyer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].speaker").value("USER"))
                .andExpect(jsonPath("$.messages[1].speaker").value("USER"));
        assertTrue(streamAssistant(buyer, "模型恢复后继续查 A-1001").contains("event:done"));
        chatPost(buyer, "/assistant/conversation/handoff", Map.of("storeId", 1, "message", "异常后转人工"))
                .andExpect(status().isNoContent());
    }

    private ResultActions chatPost(String bearer, String path, Map<String, Object> data) throws Exception {
        return mvc.perform(post(ROOT + path).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(data)));
    }

    private String streamAssistant(String bearer, String question) throws Exception {
        MvcResult started = mvc.perform(post(ROOT + "/assistant/chat/stream").contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM).header(HttpHeaders.AUTHORIZATION, bearer)
                        .content(json.writeValueAsString(Map.of("message", question))))
                .andExpect(request().asyncStarted())
                .andExpect(header().string("X-Accel-Buffering", "no")).andReturn();
        started.getAsyncResult(10000);
        return mvc.perform(asyncDispatch(started)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private ResultActions ask(String bearer, String message) throws Exception {
        return mvc.perform(post(ROOT + "/assistant/chat").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .content(json.writeValueAsString(Map.of("message", message))));
    }

    private String login(String name) throws Exception {
        MvcResult result = mvc.perform(post(ROOT + "/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("username", name, "password", PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(name))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(1800))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE)).andReturn();
        assertNull(result.getRequest().getSession(false));
        return "Bearer " + json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private AfterSaleCaseView start() {
        return cases.submit("a1", 10011, "OTHER", null, "initial");
    }

    private long count(String table) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private static List<Object> parallel(Callable<Object> a, Callable<Object> b) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Object> first = executor.submit(() -> race(barrier, a));
            Future<Object> second = executor.submit(() -> race(barrier, b));
            return List.of(first.get(12, TimeUnit.SECONDS), second.get(12, TimeUnit.SECONDS));
        }
    }

    private static Object race(CyclicBarrier barrier, Callable<Object> action) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            return action.call();
        } catch (ApiProblem error) {
            return error.code();
        }
    }
}
