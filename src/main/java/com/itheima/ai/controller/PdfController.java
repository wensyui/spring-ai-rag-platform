package com.itheima.ai.controller;

import com.itheima.ai.entity.vo.Result;
import com.itheima.ai.repository.ChatHistoryRepository;
import com.itheima.ai.repository.FileRepository;
import com.itheima.ai.retrieval.HybridRetriever;
import com.itheima.ai.retrieval.Reranker;
import com.itheima.ai.service.DocumentIngestionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@RestController
@RequestMapping("/ai/pdf")
public class PdfController {

    private final FileRepository fileRepository;

    private final ChatClient pdfChatClient;
    private final ChatHistoryRepository chatHistoryRepository;
    // 文档解析入库服务、混合检索器、重排器
    private final DocumentIngestionService ingestionService;
    private final HybridRetriever hybridRetriever;
    private final Reranker reranker;

    public PdfController(
            FileRepository fileRepository,
            @Qualifier("pdfChatClient") ChatClient pdfChatClient,
            ChatHistoryRepository chatHistoryRepository,
            DocumentIngestionService ingestionService,
            HybridRetriever hybridRetriever,
            Reranker reranker) {
        this.fileRepository = fileRepository;
        this.pdfChatClient = pdfChatClient;
        this.chatHistoryRepository = chatHistoryRepository;
        this.ingestionService = ingestionService;
        this.hybridRetriever = hybridRetriever;
        this.reranker = reranker;
    }

    @RequestMapping(value = "/chat", produces = "text/html;charset=utf-8")
    public Flux<String> chat(String prompt, String chatId) throws IOException {
        // 1. 根据会话ID找到文件
        Resource file = fileRepository.getFile(chatId);
        if (Objects.isNull(file) || !file.exists()) {
            throw new RuntimeException("文件不存在！");
        }
        // 2. 保存会话ID
        chatHistoryRepository.save("pdf", chatId);

        // 3. 混合检索（向量 + BM25）
        List<Document> candidates = hybridRetriever.retrieve(prompt, file.getFilename(), 5);

        // 4. 重排（Reranker）
        List<Document> ranked = reranker.rerank(prompt, candidates, 5);

        // 5. 构造带有来源引用的上下文
        String context = ranked.stream().map(d -> {
            Map<String, Object> m = d.getMetadata();
            String citation = "[来源: " + m.getOrDefault("file_name", "unknown")
                    + (m.containsKey("page_number") ? ", 第" + m.get("page_number") + "页" : "")
                    + (m.containsKey("paragraph_index") ? ", 第" + m.get("paragraph_index") + "段" : "")
                    + (m.containsKey("heading_path") ? ", 章节 " + m.get("heading_path") : "") + "]";
            return citation + "\n" + d.getText();
        }).reduce((x, y) -> x + "\n\n---\n\n" + y).orElse("(没有检索到相关资料)");

        // 6. 组装系统 Prompt
        String finalPrompt = """
            你是企业知识库问答助手。请只根据“检索资料”回答用户问题。
            如果资料不足，请明确说“现有资料不足以确认”，不要编造。
            在回答相关事实时使用 [来源: ...] 标注依据。

            用户问题：
            %s

            检索资料：
            %s
            """.formatted(prompt, context);

        // 7. 流式调用大模型
        return pdfChatClient.prompt()
                .user(finalPrompt)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, chatId))
                .stream()
                .content();
    }


    /**
     * 文件上传（支持 PDF 与 DOCX）
     */
    @PostMapping("/upload/{chatId}")
    public Result uploadPdf(
            @PathVariable String chatId,
            @RequestParam("file") MultipartFile file) {

        long start = System.currentTimeMillis();

        log.info("========== PDF 上传请求进入 Controller ==========");
        log.info("chatId: {}", chatId);
        log.info("文件名: {}", file.getOriginalFilename());
        log.info("文件大小: {} MB",
                String.format("%.2f", file.getSize() / 1024.0 / 1024.0));
        log.info("当前 JVM 最大内存: {} MB",
                Runtime.getRuntime().maxMemory() / 1024 / 1024);
        log.info("当前 JVM 已分配内存: {} MB",
                Runtime.getRuntime().totalMemory() / 1024 / 1024);
        log.info("当前 JVM 剩余内存: {} MB",
                Runtime.getRuntime().freeMemory() / 1024 / 1024);

        try {
            String filename = file.getOriginalFilename();

            if (filename == null) {
                return Result.fail("文件名不能为空！");
            }

            boolean isPdf = filename.toLowerCase().endsWith(".pdf");
            boolean isDocx = filename.toLowerCase().endsWith(".docx");

            if (!isPdf && !isDocx) {
                return Result.fail("只能上传 PDF 或 DOCX 文件！");
            }

            // 第一步：保存文件
            log.info("[阶段1] 开始保存文件");

            boolean success = fileRepository.save(
                    chatId, file.getResource());

            log.info("[阶段1] 文件保存完成，耗时 {} ms",
                    System.currentTimeMillis() - start);

            if (!success) {
                return Result.fail("保存文件失败！");
            }

            // 第二步：解析文档
            log.info("[阶段2] 即将进入文档解析和向量化");

            long ingestStart = System.currentTimeMillis();

            try (var inputStream = file.getInputStream()) {
                ingestionService.ingest(inputStream, filename);
            }

            log.info("[阶段2] 文档解析和向量化完成，耗时 {} ms",
                    System.currentTimeMillis() - ingestStart);

            log.info("========== PDF 上传全部完成，总耗时 {} ms ==========",
                    System.currentTimeMillis() - start);

            return Result.ok();

        } catch (Exception e) {
            log.error("PDF 上传业务异常", e);
            return Result.fail("上传并解析文件失败: " + e.getMessage());
        }
    }

    /**
     * 文件下载
     */
    @GetMapping("/file/{chatId}")
    public ResponseEntity<Resource> download(@PathVariable("chatId") String chatId) throws IOException {
        // 1.读取文件
        Resource resource = fileRepository.getFile(chatId);
        if (!resource.exists()) {
            return ResponseEntity.notFound().build();
        }
        // 2.文件名编码，写入响应头
        String filename = URLEncoder.encode(Objects.requireNonNull(resource.getFilename()), StandardCharsets.UTF_8);
        // 3.返回文件
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("Content-Disposition", "attachment; filename=\"" + filename + "\"")
                .body(resource);
    }
}