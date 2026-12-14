package com.itheima.ai.service;

import com.itheima.ai.retrieval.HybridRetriever;
import com.itheima.ai.retrieval.Reranker;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class RagService {
    private final HybridRetriever retriever;
    private final Reranker reranker;
    private final ChatClient chatClient;

    public RagService(HybridRetriever retriever,
                      Reranker reranker,
                      @Qualifier("pdfChatClient") ChatClient pdfChatClient) {
        this.retriever = retriever;
        this.reranker = reranker;
        this.chatClient = pdfChatClient;
    }

    public Answer answer(String question, String fileName, Integer topK) throws IOException {
        List<Document> candidates = retriever.retrieve(question, fileName, topK);
        List<Document> ranked = reranker.rerank(question, candidates, topK == null ? 5 : topK);
        String context = ranked.stream().map(d -> {
            Map<String, Object> m = d.getMetadata();
            String citation = "[来源: " + m.getOrDefault("file_name", "unknown")
                    + (m.containsKey("page_number") ? ", 第" + m.get("page_number") + "页" : "")
                    + (m.containsKey("paragraph_index") ? ", 第" + m.get("paragraph_index") + "段" : "")
                    + (m.containsKey("heading_path") ? ", 章节 " + m.get("heading_path") : "") + "]";
            return citation + "\n" + d.getText();
        }).reduce((x, y) -> x + "\n\n---\n\n" + y).orElse("(没有检索到相关资料)");

        String prompt = """
            你是企业知识库问答助手。请只根据“检索资料”回答用户问题。
            如果资料不足，请明确说“现有资料不足以确认”，不要编造。
            在回答相关事实时使用 [来源: ...] 标注依据。

            用户问题：
            %s

            检索资料：
            %s
            """.formatted(question, context);

        String answer = chatClient.prompt().user(prompt).call().content();
        List<Citation> citations = ranked.stream().map(d -> new Citation(
                Objects.toString(d.getMetadata().get("file_name"), ""),
                Objects.toString(d.getMetadata().get("heading_path"), ""),
                intValue(d.getMetadata().get("page_number")),
                intValue(d.getMetadata().get("paragraph_index")),
                d.getText().substring(0, Math.min(180, d.getText().length()))
        )).toList();
        return new Answer(answer == null ? "" : answer, citations);
    }

    private Integer intValue(Object value) {
        if (value instanceof Number n) return n.intValue();
        return null;
    }

    public record Citation(String fileName, String headingPath, Integer pageNumber,
                           Integer paragraphIndex, String snippet) {}
    public record Answer(String answer, List<Citation> citations) {}
}