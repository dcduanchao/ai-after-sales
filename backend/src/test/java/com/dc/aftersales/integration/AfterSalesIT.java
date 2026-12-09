package com.dc.aftersales.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.dc.aftersales.common.ApiProblem;
import com.dc.aftersales.dto.AfterSaleCaseView;
import com.dc.aftersales.dto.RefundReceipt;
import com.dc.aftersales.service.AfterSaleService;
import com.dc.aftersales.service.MockRefundGateway;
import com.dc.aftersales.service.RefundTransactionService;
import com.dc.aftersales.worker.RefundWorker;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "app.worker.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema/mysql57.sql",
        "spring.datasource.hikari.connection-init-sql=SET @after_sales_seed_demo=1, @after_sales_demo_now='2026-12-09 00:00:00'"
})
@AutoConfigureMockMvc
class AfterSalesIT {
    private static final String PASSWORD = "123456";
    private static final String ROOT = "/api/v1";
    private static final String BODY = """
            {"orderItemId":10011,"reasonCode":"NOT_NEEDED","remark":"demo"}
            """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate sql;
    @Autowired AfterSaleService cases;
    @Autowired RefundTransactionService transactions;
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
    static void config(DynamicPropertyRegistry registry) {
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

    @BeforeEach
    void cleanTransactions() {
        for (String table : List.of("audit_log", "outbox_event", "mock_refund_ledger", "refund", "idempotency_record", "after_sale_case")) {
            sql.update("DELETE FROM " + table);
        }
    }

    @Test
    void schemaUsesAutoIncrementIdsWithoutForeignKeysAndPreservesComments() {
        assertEquals(3L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND COLUMN_TYPE LIKE '%unsigned'
                AND ((TABLE_NAME='sales_order_item' AND COLUMN_NAME='paid_minor')
                     OR (TABLE_NAME IN ('after_sale_case','mock_refund_ledger') AND COLUMN_NAME='amount_minor'))
                """, Long.class));
        assertEquals(11L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA=DATABASE() AND ENGINE='InnoDB'
                """, Long.class));
        assertEquals(11L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND COLUMN_NAME='id'
                  AND COLUMN_KEY='PRI' AND EXTRA LIKE '%auto_increment%'
                """, Long.class));
        assertEquals(11L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA=DATABASE() AND CONSTRAINT_NAME='PRIMARY'
                """, Long.class));
        assertEquals(0L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS
                WHERE CONSTRAINT_SCHEMA=DATABASE()
                """, Long.class));
        assertEquals(0L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND COLUMN_COMMENT=''
                """, Long.class));
        assertEquals(0L, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_COMMENT=''
                """, Long.class));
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
