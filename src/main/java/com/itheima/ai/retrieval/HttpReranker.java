package com.itheima.ai.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;

@Component
public class HttpReranker implements Reranker {
    private final String url;
    private final String apiKey;
    private final String model;
    private final RestClient restClient = RestClient.create();
    private final ObjectMapper mapper = new ObjectMapper();

    public HttpReranker(@Value("${rag.rerank.url:}") String url,
                        @Value("${rag.rerank.api-key:}") String apiKey,
                        @Value("${rag.rerank.model:qwen3-rerank}") String model) {
        this.url = url; this.apiKey = apiKey; this.model = model;
    }

    @Override public List<Document> rerank(String query, List<Document> candidates, int topN) {
        if (candidates.size() <= 1 || url == null || url.isBlank()) return candidates.stream().limit(topN).toList();
        try {
            Map<String, Object> body = Map.of("model", model, "query", query,
                    "documents", candidates.stream().map(Document::getText).toList(),
                    "top_n", Math.min(topN, candidates.size()));
            String raw = restClient.post().uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> { if (apiKey != null && !apiKey.isBlank()) h.setBearerAuth(apiKey); })
                    .body(body).retrieve().body(String.class);
            JsonNode root = mapper.readTree(raw);
            JsonNode rows = root.path("results");
            List<Document> ranked = new ArrayList<>();
            for (JsonNode row : rows) {
                int index = row.path("index").asInt(-1);
                if (index < 0 || index >= candidates.size()) continue;
                Document original = candidates.get(index);
                Map<String, Object> meta = new LinkedHashMap<>(original.getMetadata());
                meta.put("rerank_score", row.path("relevance_score").asDouble(0));
                ranked.add(new Document(original.getId(), original.getText(), meta));
            }
            return ranked.isEmpty() ? candidates.stream().limit(topN).toList() : ranked;
        } catch (Exception e) {
            return candidates.stream().limit(topN).toList();
        }
    }
}