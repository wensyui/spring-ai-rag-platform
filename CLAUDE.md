# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 项目概述

Spring Boot 3.5.7 + Spring AI 1.1.0 的 AI 应用演示项目（黑马程序员课程配套）。包含四条相互独立的对话链路（通用多模态、哄女友游戏、课程咨询客服、文档知识库问答），以及一套本地文档 RAG 检索系统。代码、Prompt、注释均为中文。

## 常用命令

```bash
./mvnw clean package -DskipTests        # 构建（Windows 使用 mvnw.cmd）
./mvnw spring-boot:run                  # 启动应用，默认端口 8080
./mvnw test                             # 运行全部测试
./mvnw test -Dtest=CoursesToolsTest#queryCourses   # 运行单个测试方法
```

运行前提：
- 环境变量 `OPENAI_API_KEY`（阿里云百炼 DashScope 兼容接口，同时用于 Chat、Embedding、Rerank）。
- 本地 MySQL：`localhost:3306/itheima`，账号 `root/123456`（见 `src/main/resources/application.yaml`）。
- 除不启动 Spring 上下文的测试外，测试同样需要上述依赖。

RAG 评测（默认关闭，需显式开启）：

```bash
./mvnw test -Dtest=RAGEvaluationTest -Drag.eval.enabled=true \
  -Drag.eval.limit=5 -Drag.eval.generate=true
```

- `rag.eval.limit`：评测题数量（默认 5，0 表示全部）。
- `rag.eval.generate`：是否调用大模型生成答案（false 时只评估检索指标）。
- 评测题集：`src/test/resources/eval/questions.csv`；测试文档：`src/test/resources/eval/test.pdf`。
- 结果写入 `target/eval/eval-results-<时间戳>.csv`；答案正确率需人工回填 `answer_correct` 列后再统计。

## 架构

### 1. 多 ChatClient 场景

`CommonConfiguration` 按场景定义了四个 `ChatClient` Bean，各 Controller 通过**字段名**注入对应 Bean（无 `@Qualifier` 的按名匹配）：

| Bean 名 | 入口 | 说明 |
| --- | --- | --- |
| `chatClient` | `/ai/chat` | 通用助手"小团团"，支持文本与多模态附件（图片等） |
| `gameChatClient` | `/ai/game` | 哄女友角色扮演游戏，Prompt 在 `SystemConstants.GAME_SYSTEM_PROMPT` |
| `serviceChatClient` | `/ai/service` | 课程咨询客服"小黑"，挂载 `CoursesTools` 工具调用 MySQL |
| `pdfChatClient` | `/ai/pdf/chat` | 知识库问答，检索与上下文拼接在 Controller 中手工完成，**故意不挂 `QuestionAnswerAdvisor`**，避免重复检索 |

- 所有对话均为流式输出（`Flux<String>`，`text/html;charset=utf-8`）。
- 会话记忆：`MessageWindowChatMemory` 最多 10 条消息，以 `chatId` 作为 `ChatMemory.CONVERSATION_ID`。
- 会话列表：`ChatHistoryRepository`（内存实现）按业务类型 `chat`/`service`/`pdf` 记录 chatId。
- `@Primary` ChatModel 是 `OpenAiChatModel`；Ollama 配置存在但非主模型。

### 2. RAG 检索链路（`/ai/pdf`）

**入库**（`POST /ai/pdf/upload/{chatId}`）：

1. `LocalPdfFileRepository` 把上传文件存到**工作目录**，并在 `chat-pdf.properties` 记录 `chatId → 原文件名`（同名文件已存在时直接复用，不覆盖）。
2. `DocumentIngestionService.ingest` 选择 `DocumentParser` 实现：
   - `PdfDocumentParser`（PDFBox）：优先用 PDF 书签构建章节路径，无书签时用标题启发式（`第X章`、数字编号），最终回退为按页分节。
   - `DocxDocumentParser`（POI）：基于 Heading 样式/outline level 构建章节路径，表格按 `|` 拼接。
3. `HeadingAwareSplitter` 按章节切片：单块最大 2600 字符、重叠 240 字符，chunk 文本前缀 `[章节路径]`；元数据固定写入 `file_name`、`source_type`、`heading_path`、`heading_level`、`chunk_index`，PDF 带 `page_number`，DOCX 带 `paragraph_index`。
4. 先按 `file_name` 过滤删除旧向量，再以 50 条/批写入 `SimpleVectorStore`；随后 `Bm25Index.replaceFile` 更新 Lucene 内存索引。

**查询**（`/ai/pdf/chat`）：

1. `HybridRetriever`：向量检索 + BM25 各取 `topK × candidate-multiplier` 个候选，按 RRF（k=60）融合，返回 `topK × 2`。
2. `HttpReranker`：调用阿里云 text-rerank 接口重排；URL 未配置、候选 ≤1 或调用异常时**静默回退为原顺序**。
3. 拼接带 `[来源: 文件名, 第X页, 章节 ...]` 的上下文，交给 `pdfChatClient` 流式回答。

### 3. 持久化与状态（重要）

- `SimpleVectorStore` 是内存实现：启动时从工作目录 `chat-pdf.json` 加载，关闭时（`@PreDestroy`）写回。该文件体积较大，属于运行态产物。
- `Bm25Index` 使用 Lucene `ByteBuffersDirectory`，**纯内存、不持久化**：应用重启后向量仍在，但 BM25 索引为空，需重新上传文档才能恢复混合检索。
- `IngestionService` 与 `PdfController` 的检索均以 `file_name` 精确匹配过滤；同名文件被视为同一文档。

### 4. 数据层

MyBatis-Plus（`@MapperScan("com.itheima.ai.mapper")`），表 `course` / `course_reservation` / `school`。Mapper XML 目前为空，业务全部走 `IService` 通用方法。`CoursesTools` 是暴露给 LLM 的 `@Tool` 集合（查课程、查校区、创建预约单）。

`RagService` 提供非流式问答 + 结构化 `Citation`，目前没有任何调用方，属于备用实现；修改 RAG 链路时注意与 `PdfController` 的逻辑保持一致。

## 配置要点

`application.yaml` 中与本项目逻辑强相关的项：

- `spring.ai.openai.chat.options.model`：默认对话模型（代码中 `chatClient` 又单独覆盖为 `qwen3.8-omni-flash`）。
- `spring.ai.openai.embedding.options.model` / `dimensions`：`text-embedding-v3`，1024 维。
- `rag.retrieval.default-top-k`、`rag.retrieval.candidate-multiplier`：混合检索参数。
- `rag.rerank.url` / `api-key` / `model`：重排服务配置，留空即禁用重排。

## 约定

- 使用 Lombok（`@RequiredArgsConstructor`、`@Data` 等），依赖注入一律构造器注入。
- Controller 返回统一 `Result{ok, msg}`（文件上传）或 `Flux<String>`（对话流）。
- 新增 Prompt 集中放在 `SystemConstants` 或对应 ChatClient Bean 的 `defaultSystem` 中，不要在 Controller 里散落硬编码。
- 文档解析器实现 `DocumentParser`（`supports` + `parse`），新增格式只需加一个 `@Component` 实现，`DocumentIngestionService` 会自动发现。
