package com.dc.service;

import com.dc.mapper.SupportPolicyMapper.Clause;
import com.dc.mapper.SupportPolicyMapper.Version;
import com.dc.service.SupportPolicyService.Corpus;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PolicyVectorIndexTest {
    private static final String BASE = "http://127.0.0.1:6333/collections/rag_test";
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://127.0.0.1:6333");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final EmbeddingModel model = mock(EmbeddingModel.class);
    private final OllamaEmbeddingOptions options = OllamaEmbeddingOptions.builder().model("qwen3-embedding:0.6b")
            .truncate(false).build();
    private final Clause clause = new Clause("RETURN_WINDOW", "§1", "退货", "普通商品签收后 7 天内可申请退货。");
    private final Corpus corpus = new Corpus(1, new Version(22, "A", "售后政策", "A-v2", LocalDate.of(2026, 11, 1)),
            List.of(clause), null, null);

    @Test
    void coldIndexIsChunkedUpsertedAndQueriedWithCurrentScopeAndCanonicalId() {
        stubEmbeddings();
        AtomicReference<String> id = new AtomicReference<>();
        server.expect(requestTo(BASE + "/points/count")).andExpect(method(HttpMethod.POST)).andRespond(withResourceNotFound());
        server.expect(requestTo(BASE)).andExpect(method(HttpMethod.PUT)).andExpect(jsonPath("$.vectors.size").value(2))
                .andRespond(withSuccess("{\"status\":\"ok\",\"result\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"status":"ok","result":{"config":{"params":{"vectors":{"size":2,"distance":"Cosine"}}}}}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/points?wait=true")).andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.points[0].payload.store_id").value(1))
                .andExpect(jsonPath("$.points[0].payload.version_id").value(22))
                .andRespond(request -> {
                    org.springframework.mock.http.client.MockClientHttpRequest sent =
                            (org.springframework.mock.http.client.MockClientHttpRequest) request;
                    JsonNode payload = JsonMapper.builder().build().readTree(sent.getBodyAsBytes());
                    id.set(payload.path("points").get(0).path("id").asString());
                    return withSuccess("""
                            {"status":"ok","result":{"status":"completed"}}
                            """, MediaType.APPLICATION_JSON).createResponse(request);
                });
        server.expect(requestTo(BASE + "/points/count")).andRespond(withSuccess(countOne(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/points/query")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.filter.must[?(@.key == 'store_id')].match.value").value(hasItem(1)))
                .andExpect(jsonPath("$.filter.must[?(@.key == 'version_id')].match.value").value(hasItem(22)))
                .andExpect(jsonPath("$.filter.must[?(@.key == 'content_hash')].match.value").isNotEmpty())
                .andRespond(request -> withSuccess("""
                        {"status":"ok","result":{"points":[{"id":"%s","score":0.98}]}}
                        """.formatted(id.get()), MediaType.APPLICATION_JSON).createResponse(request));
        List<PolicyVectorIndex.Chunk> hits = index().retrieve(corpus, "买完能反悔多久？");
        assertEquals(clause, hits.getFirst().clause());
        verify(model).call(argThat(request -> request.getInstructions().equals(List.of(clause.body()))));
        verify(model).call(argThat(request -> request.getInstructions().getFirst().startsWith("Instruct:")));
        server.verify();
    }

    @Test
    void neverUsesAnUnexpectedIdFromQdrantEvenWithPerfectScore() {
        stubEmbeddings();
        server.expect(requestTo(BASE + "/points/count")).andRespond(withSuccess(countOne(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/points/query")).andRespond(withSuccess("""
                {"status":"ok","result":{"points":[{"id":"not-part-of-current-policy","score":1.0}]}}
                """, MediaType.APPLICATION_JSON));
        assertThrows(IllegalStateException.class, () -> index().retrieve(corpus, "问题"));
        verify(model).call(any(EmbeddingRequest.class));
        server.verify();
    }

    private void stubEmbeddings() {
        when(model.call(any(EmbeddingRequest.class))).thenAnswer(invocation -> {
            EmbeddingRequest request = invocation.getArgument(0);
            assertSame(options, request.getOptions());
            return new EmbeddingResponse(List.of(new Embedding(new float[]{1, 0}, 0)));
        });
    }

    private PolicyVectorIndex index() {
        return new PolicyVectorIndex(model, options, builder.build(), "rag_test", "qwen3-embedding:0.6b", "1", 0.55);
    }

    private static String countOne() {
        return "{\"status\":\"ok\",\"result\":{\"count\":1}}";
    }
}
