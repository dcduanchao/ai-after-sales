package com.dc.service;

import com.dc.mapper.SupportPolicyMapper.Clause;
import com.dc.service.SupportPolicyService.Corpus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

public final class PolicyVectorIndex {
    private static final int TOP_K = 8;
    private static final int BATCH_SIZE = 32;
    private static final int MAX_CHUNKS = 256;
    private static final String PATH = "/collections/{collection}";
    private static final String FORMAT = "policy-rag-v1";
    private final TokenTextSplitter splitter = TokenTextSplitter.builder()
            .withChunkSize(220).withChunkOverlap(24).withKeepSeparator(true)
            .withMinChunkSizeChars(1).withMinChunkLengthToEmbed(0).withMaxNumChunks(32).build();
    private final EmbeddingModel embeddings;
    private final EmbeddingOptions embeddingOptions;
    private final RestClient qdrant;
    private final String collection;
    private final String model;
    private final String revision;
    private final double minScore;

    public record Chunk(Clause clause, String text) { }
    private record Index(Map<String, Chunk> points, Map<String, Object> scope, Map<String, Object> filter) { }

    public PolicyVectorIndex(EmbeddingModel embeddings, EmbeddingOptions embeddingOptions,
                             RestClient qdrant, String collection,
                             String model, String revision, double minScore) {
        if (!collection.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,99}") || model.isBlank() || revision.isBlank()
                || !Double.isFinite(minScore) || minScore < 0 || minScore > 1) {
            throw new IllegalArgumentException("Invalid policy vector index settings");
        }
        this.embeddings = embeddings;
        this.embeddingOptions = embeddingOptions;
        this.qdrant = qdrant;
        this.collection = collection;
        this.model = model;
        this.revision = revision;
        this.minScore = minScore;
    }

    public List<Chunk> retrieve(Corpus corpus, String question) {
        Index index = prepare(corpus);
        if (index.points().isEmpty()) return List.of();

        ensureIndexed(index);
        String input = model.startsWith("qwen3-embedding")
                ? "Instruct: 根据客服问题检索能够回答问题的售后政策条款\nQuery:" + question : question;
        float[] query = embed(List.of(input)).getFirst();
        requireVector(query, query.length);
        JsonNode result = post("/points/query", Map.of("query", query, "limit", TOP_K, "score_threshold",
                minScore, "filter", index.filter(), "with_payload", false, "with_vector", false));
        JsonNode points = result.path("points");
        if (!points.isArray() || points.size() > TOP_K) throw invalidIndex();
        List<Chunk> hits = new ArrayList<>();
        for (JsonNode row : points) {
            Chunk chunk = index.points().get(row.path("id").asString(""));
            JsonNode score = row.path("score");
            if (chunk == null || !score.isNumber() || !Double.isFinite(score.asDouble())) throw invalidIndex();
            if (score.asDouble() >= minScore) hits.add(chunk);
        }
        return List.copyOf(hits);
    }

    private Index prepare(Corpus corpus) {
        List<Chunk> chunks = new ArrayList<>();
        for (Clause clause : corpus.clauses()) {
            if (clause.body().isBlank()) continue;
            for (Document document : splitter.split(new Document(clause.body()))) {
                chunks.add(new Chunk(clause, document.getText()));
                if (chunks.size() > MAX_CHUNKS) throw invalidIndex();
            }
        }
        String content = contentHash(corpus, chunks);
        Map<String, Object> scope = Map.of("store_id", corpus.store(), "version_id", corpus.version().id(),
                "content_hash", content, "index_format", FORMAT);
        Map<String, Chunk> points = new LinkedHashMap<>();
        for (int i = 0; i < chunks.size(); i++) {
            String id = UUID.nameUUIDFromBytes((content + ":" + i).getBytes(StandardCharsets.UTF_8)).toString();
            points.put(id, chunks.get(i));
        }
        Map<String, Object> filter = Map.of("must", scope.entrySet().stream()
                .map(e -> Map.of("key", e.getKey(), "match", Map.of("value", e.getValue()))).toList());
        return new Index(points, scope, filter);
    }

    private String contentHash(Corpus corpus, List<Chunk> chunks) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : List.of(FORMAT, collection, model, revision, Long.toString(corpus.store()),
                    Long.toString(corpus.version().id()))) update(digest, part);
            for (Chunk chunk : chunks) {
                update(digest, chunk.clause().sectionCode());
                update(digest, chunk.clause().topicCode());
                update(digest, chunk.text());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void update(MessageDigest digest, String text) {
        byte[] value = text.getBytes(StandardCharsets.UTF_8);
        digest.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(value.length).array());
        digest.update(value);
    }

    private void ensureIndexed(Index index) {
        boolean missing = false;
        try {
            if (count(index) == index.points().size()) return;
        } catch (HttpClientErrorException.NotFound notCreated) {
            missing = true;
        }
        List<Map.Entry<String, Chunk>> entries = List.copyOf(index.points().entrySet());
        int dimensions = 0;
        for (int start = 0; start < entries.size(); start += BATCH_SIZE) {
            List<Map.Entry<String, Chunk>> batch = entries.subList(start, Math.min(entries.size(), start + BATCH_SIZE));
            List<float[]> vectors = embed(batch.stream().map(e -> e.getValue().text()).toList());
            if (dimensions == 0) dimensions = vectors.getFirst().length;
            List<Map<String, Object>> points = new ArrayList<>();
            for (int i = 0; i < vectors.size(); i++) {
                float[] vector = vectors.get(i);
                requireVector(vector, dimensions);
                Map.Entry<String, Chunk> entry = batch.get(i);
                Map<String, Object> payload = new LinkedHashMap<>(index.scope());
                payload.put("section", entry.getValue().clause().sectionCode());
                points.add(Map.of("id", entry.getKey(), "vector", vector, "payload", payload));
            }
            if (missing) {
                createCollection(dimensions);
                missing = false;
            }
            JsonNode result = result(qdrant.put().uri(PATH + "/points?wait=true", collection)
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("points", points)).retrieve().body(JsonNode.class));
            if (!"completed".equals(result.path("status").asString())) throw invalidIndex();
        }
        if (count(index) != index.points().size()) throw invalidIndex();
    }

    private List<float[]> embed(List<String> text) {
        // The generic 2.1.0 embed(...) helpers can drop Ollama-specific options.
        List<Embedding> result = embeddings.call(new EmbeddingRequest(text, embeddingOptions)).getResults();
        if (result.size() != text.size()) throw invalidIndex();
        List<float[]> ordered = new ArrayList<>();
        for (int i = 0; i < result.size(); i++) {
            Embedding embedding = result.get(i);
            if (embedding.getIndex() != i) throw invalidIndex();
            ordered.add(embedding.getOutput());
        }
        return ordered;
    }

    private long count(Index index) {
        JsonNode result = post("/points/count", Map.of("exact", true, "filter", index.filter()));
        JsonNode count = result.path("count");
        if (!count.isIntegralNumber() || !count.canConvertToLong() || count.asLong() < 0) throw invalidIndex();
        return count.asLong();
    }

    private void createCollection(int dims) {
        try {
            JsonNode result = result(qdrant.put().uri(PATH, collection).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("vectors", Map.of("size", dims, "distance", "Cosine")))
                    .retrieve().body(JsonNode.class));
            if (!result.isBoolean() || !result.asBoolean()) throw invalidIndex();
        } catch (HttpClientErrorException.Conflict concurrentCreation) {
            // Another backend can create this collection first. Validate its configuration below.
        }
        JsonNode vectors = result(qdrant.get().uri(PATH, collection).retrieve().body(JsonNode.class))
                .path("config").path("params").path("vectors");
        if (vectors.path("size").asInt(-1) != dims || !"Cosine".equalsIgnoreCase(vectors.path("distance").asString())) {
            throw invalidIndex();
        }
    }

    private JsonNode post(String suffix, Object body) {
        return result(qdrant.post().uri(PATH + suffix, collection).contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().body(JsonNode.class));
    }

    private static JsonNode result(JsonNode envelope) {
        if (envelope == null || !"ok".equals(envelope.path("status").asString())
                || envelope.path("result").isMissingNode() || envelope.path("result").isNull()) throw invalidIndex();
        return envelope.path("result");
    }

    private static void requireVector(float[] vector, int dims) {
        if (dims < 1 || dims > 8192 || vector.length != dims) throw invalidIndex();
        boolean nonZero = false;
        for (float component : vector) {
            if (!Float.isFinite(component)) throw invalidIndex();
            nonZero |= component != 0;
        }
        if (!nonZero) throw invalidIndex();
    }

    private static IllegalStateException invalidIndex() {
        return new IllegalStateException("Policy vector index unavailable or invalid");
    }
}
