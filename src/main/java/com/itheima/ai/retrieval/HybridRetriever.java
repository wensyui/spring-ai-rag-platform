package com.itheima.ai.retrieval;

import com.itheima.ai.index.Bm25Index;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.*;

@Component
public class HybridRetriever {
    private final VectorStore vectorStore;
    private final Bm25Index bm25;
    private final int defaultTopK;
    private final int multiplier;
    private static final int RRF_K = 60;

    public HybridRetriever(VectorStore vectorStore, Bm25Index bm25,
            @Value("${rag.retrieval.default-top-k:5}") int defaultTopK,
            @Value("${rag.retrieval.candidate-multiplier:4}") int multiplier) {
        this.vectorStore = vectorStore; this.bm25 = bm25;
        this.defaultTopK = defaultTopK; this.multiplier = multiplier;
    }

    public List<Document> retrieve(String question, String fileName, Integer requestedTopK) throws IOException {
        int topK = requestedTopK == null ? defaultTopK : Math.max(1, Math.min(requestedTopK, 20));
        int candidateK = Math.max(topK, topK * multiplier);
        SearchRequest.Builder request = SearchRequest.builder().query(question).topK(candidateK);
        if (fileName != null && !fileName.isBlank()) {
            String escaped = fileName.replace("\\", "\\\\").replace("'", "\\'");
            request.filterExpression("file_name == '" + escaped + "'");
        }
        List<Document> vectors = vectorStore.similaritySearch(request.build());
        List<Document> lexical = bm25.search(question, fileName, candidateK);
        return fuse(vectors, lexical, topK * 2);
    }

    private List<Document> fuse(List<Document> a, List<Document> b, int limit) {
        Map<String, Document> docs = new LinkedHashMap<>();
        Map<String, Double> scores = new HashMap<>();
        rank(a, docs, scores); rank(b, docs, scores);
        return scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(limit).map(e -> docs.get(e.getKey())).toList();
    }

    private void rank(List<Document> docs, Map<String, Document> all, Map<String, Double> scores) {
        for (int i = 0; i < docs.size(); i++) {
            Document d = docs.get(i);
            all.putIfAbsent(d.getId(), d);
            scores.merge(d.getId(), 1.0 / (RRF_K + i + 1), Double::sum);
        }
    }
}