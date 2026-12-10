package com.dc.service;

import com.dc.mapper.SupportPolicyMapper.Clause;
import com.dc.mapper.SupportPolicyMapper.Version;
import com.dc.service.PolicyVectorIndex.Chunk;
import com.dc.service.SupportPolicyService.Corpus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class PolicyRagTest {
    private final Clause clause = new Clause("RETURN_WINDOW", "§1", "退货",
            "普通商品自签收日起 7 个自然日内可申请退货。");
    private final Corpus corpus = new Corpus(1, new Version(11, "店铺 A", "售后政策", "A-v2",
            LocalDate.of(2026, 11, 1)), List.of(clause), null, null);
    private final List<Chunk> retrieved = List.of(new Chunk(clause, clause.body()));
    private final PolicyRagService rag = new PolicyRagService(null, null,
            new StaticListableBeanFactory().getBeanProvider(ChatModel.class), JsonMapper.builder().build());

    @Test
    void buildsCitationFromCurrentDatabaseChunk() {
        PolicyRagService.Decision answer = rag.parse(corpus, retrieved, """
                {"status":"ANSWERED","answer":"普通商品可以在 7 天内申请。","evidence":[
                  {"id":1,"quote":"签收日起 7 个自然日内可申请退货"}
                ]}
                """);
        assertEquals("ANSWERED", answer.outcome());
        assertEquals("A-v2", answer.citations().getFirst().version());
        assertEquals(clause.body(), answer.citations().getFirst().excerpt());
    }

    @Test
    void rejectsInventedQuoteAndOutOfScopeId() {
        assertThrows(RuntimeException.class, () -> rag.parse(corpus, retrieved, """
                {"status":"ANSWERED","answer":"可以在 14 天内申请。","evidence":[{"id":1,"quote":"14 天内都可以"}]}
                """));
        assertThrows(RuntimeException.class, () -> rag.parse(corpus, retrieved, """
                {"status":"ANSWERED","answer":"可以申请。","evidence":[{"id":2,"quote":"可申请退货"}]}
                """));
    }

    @Test
    void rejectsUnsupportedNumbersEvenWhenQuoteIsReal() {
        assertThrows(RuntimeException.class, () -> rag.parse(corpus, retrieved, """
                {"status":"ANSWERED","answer":"可以在 １４ 天内申请。","evidence":[
                  {"id":1,"quote":"签收日起 7 个自然日内可申请退货"}
                ]}
                """));
    }

    @Test
    void handlesInsufficientEvidenceAndRejectsGarbageAfterJson() {
        String refused = """
                {"status":"INSUFFICIENT","answer":"","evidence":[]}
                """;
        assertEquals("NO_POLICY", rag.parse(corpus, retrieved, refused).outcome());
        assertThrows(RuntimeException.class, () -> rag.parse(corpus, retrieved, refused + "{}"));
    }
}
