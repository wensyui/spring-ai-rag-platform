package com.itheima.ai.service;

import com.itheima.ai.index.Bm25Index;
import com.itheima.ai.model.ParsedDocument;
import com.itheima.ai.parser.DocumentParser;
import com.itheima.ai.parser.HeadingAwareSplitter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@Service
@Slf4j
public class DocumentIngestionService {
    private final List<DocumentParser> parsers;
    private final HeadingAwareSplitter splitter;
    private final VectorStore vectorStore;
    private final Bm25Index bm25;

    private static final int BATCH_SIZE = 50;

    public DocumentIngestionService(List<DocumentParser> parsers, HeadingAwareSplitter splitter,
                                    VectorStore vectorStore, Bm25Index bm25) {
        this.parsers = parsers; this.splitter = splitter; this.vectorStore = vectorStore; this.bm25 = bm25;
    }

    public int ingest(InputStream input, String fileName)
            throws IOException {

        long totalStart = System.currentTimeMillis();

        // 1. 选择解析器
        long start = System.currentTimeMillis();

        DocumentParser parser = parsers.stream()
                .filter(p -> p.supports(fileName))
                .findFirst()
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Only PDF and DOCX are supported"));

        // 2. 文档解析
        ParsedDocument parsed = parser.parse(input, fileName);

        log.info("文档解析耗时: {} ms",
                System.currentTimeMillis() - start);

        // 3. 文本切片
        start = System.currentTimeMillis();

        List<Document> chunks = splitter.split(parsed);

        log.info("文本切片耗时: {} ms, Chunk数量: {}",
                System.currentTimeMillis() - start,
                chunks.size());

        if (chunks.isEmpty()) {
            throw new IllegalArgumentException(
                    "No extractable text found; OCR required.");
        }

        // 4. 删除旧向量
        start = System.currentTimeMillis();

        try {
            List<String> oldIds = vectorStore.similaritySearch(
                            SearchRequest.builder()
                                    .query(fileName)
                                    .topK(1000)
                                    .filterExpression(
                                            "file_name == '" +
                                                    fileName.replace("'", "\\'") + "'")
                                    .build())
                    .stream()
                    .map(Document::getId)
                    .toList();

            if (!oldIds.isEmpty()) {
                vectorStore.delete(oldIds);
            }

        } catch (Exception e) {
            log.error("旧向量清理失败: {}", fileName, e);
            throw new IllegalStateException(
                    "Failed to clean old vectors", e);
        }

        log.info("旧向量清理耗时: {} ms",
                System.currentTimeMillis() - start);

        // 5. 分批向量化及写入
        start = System.currentTimeMillis();

        int total = chunks.size();

        for (int i = 0; i < total; i += BATCH_SIZE) {

            List<Document> batch = chunks.subList(
                    i,
                    Math.min(i + BATCH_SIZE, total));

            vectorStore.add(batch);

            log.info("向量入库进度: {}/{}",
                    Math.min(i + BATCH_SIZE, total),
                    total);
        }

        log.info("向量入库耗时: {} ms",
                System.currentTimeMillis() - start);

        // 6. 更新 BM25
        start = System.currentTimeMillis();

        bm25.replaceFile(fileName, chunks);

        log.info("BM25更新耗时: {} ms",
                System.currentTimeMillis() - start);

        log.info("文档入库完成: {}, Chunk数量: {}, 总耗时: {} ms",
                fileName,
                chunks.size(),
                System.currentTimeMillis() - totalStart);

        return chunks.size();
    }
}