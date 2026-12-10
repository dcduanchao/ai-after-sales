package com.dc.config;

import com.dc.service.PolicyVectorIndex;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.ollama.management.ModelManagementOptions;
import org.springframework.ai.ollama.management.PullModelStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.policy.rag.enabled", havingValue = "true")
public class PolicyRagConfig {
    @Bean
    PolicyVectorIndex policyVectorIndex(
            @Value("${app.policy.rag.ollama-url}") String ollamaUrl,
            @Value("${app.policy.rag.embedding-model}") String model,
            @Value("${app.policy.rag.embedding-revision}") String revision,
            @Value("${app.policy.rag.qdrant-url}") String qdrantUrl,
            @Value("${app.policy.rag.qdrant-api-key}") String qdrantKey,
            @Value("${app.policy.rag.collection}") String collection,
            @Value("${app.policy.rag.min-score}") double minScore,
            @Value("${app.policy.rag.timeout}") Duration timeout) {
        OllamaApi ollama = OllamaApi.builder().baseUrl(endpoint(ollamaUrl))
                .restClientBuilder(http(timeout)).build();
        OllamaEmbeddingOptions embeddingOptions = OllamaEmbeddingOptions.builder()
                .model(model).truncate(false).keepAlive("5m").build();
        OllamaEmbeddingModel embeddings = OllamaEmbeddingModel.builder().ollamaApi(ollama)
                .options(embeddingOptions)
                .modelManagementOptions(new ModelManagementOptions(PullModelStrategy.NEVER, List.of(), timeout, 0))
                .build();
        RestClient.Builder qdrant = http(timeout).baseUrl(endpoint(qdrantUrl));
        if (!qdrantKey.isBlank()) qdrant.defaultHeader("api-key", qdrantKey);
        return new PolicyVectorIndex(embeddings, embeddingOptions, qdrant.build(), collection, model, revision, minScore);
    }

    private static RestClient.Builder http(Duration timeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(timeout);
        return RestClient.builder().requestFactory(factory);
    }

    private static String endpoint(String url) {
        URI uri = URI.create(url);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
            throw new IllegalArgumentException("Policy RAG endpoint must be an HTTP(S) service root");
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

}
