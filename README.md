# Spring AI RAG Platform

基于 Spring Boot 与 Spring AI 构建的多场景大模型应用平台，覆盖通用对话、角色扮演、课程咨询客服与 PDF/Word 知识库问答四条业务链路。

## 项目简介

企业文档通常分散在 PDF、Word 中，人工检索效率低，回答难以溯源；同时不同模型供应商的接入方式差异较大，替换成本高。本项目以 Spring AI 的 `ChatClient` 作为统一的模型调用入口，重点解决三个问题：

- 文档统一入库：PDF/DOCX 解析、章节感知切片、向量索引与 BM25 索引构建。
- 检索质量与可溯源性：向量 + 关键词混合召回、Rerank 二次排序、回答附带来源标注、资料不足时拒答。
- 模型接入与替换：通过 Spring AI 原生配置在云端 OpenAI 兼容接口与本地 Ollama 之间切换对话模型。

## 功能概览

- **多场景对话**：四套独立的 `ChatClient`，分别服务于通用助手、游戏角色扮演、业务客服和知识库问答。
- **文档知识库**：支持 PDF/DOCX 上传、解析、切片、向量化入库；同一文档重新入库时会按文件名清理旧索引。
- **混合检索**：向量检索与 Lucene BM25 关键词检索并行召回，使用 RRF 融合排序。
- **Rerank 重排**：接入阿里云百炼 text-rerank 模型对候选结果二次排序，失败时自动回退。
- **来源引用与拒答**：检索结果携带文件名、页码、段落、章节路径等元数据，回答中保留 `[来源: ...]` 标注。
- **Function Calling**：客服场景可调用后端工具完成课程查询、校区查询和课程预约。
- **流式输出**：基于 Reactor `Flux` 的分块流式响应。
- **多轮记忆**：基于 `MessageWindowChatMemory` 的滑动窗口会话记忆。
- **模型切换**：`CHAT_PROVIDER=openai|ollama` 切换对话模型，无需修改代码。

## 技术栈

| 类别 | 技术 |
| --- | --- |
| 语言 / 运行时 | Java 17 |
| 应用框架 | Spring Boot 3.5.7 |
| AI 框架 | Spring AI 1.1.0（OpenAI、Ollama、Vector Store、PDF Reader） |
| 数据访问 | MyBatis-Plus 3.5.10.1、MySQL |
| 文档解析 | Apache PDFBox 3.0.4、Apache POI 5.4.1 |
| 检索 | Lucene 9.12.1（BM25、SmartChineseAnalyzer） |
| 流式响应 | Project Reactor |
| 其他 | Lombok、Maven Wrapper |

模型侧使用了 OpenAI 兼容接口的对话模型与 Embedding 模型（`text-embedding-v3`，1024 维），以及 text-rerank 重排模型；本地模型通过 Ollama 接入。

## 系统架构

```text
                         ┌──────────────────────────────┐
HTTP / JSON / Multipart  │        Controller 层          │
────────────────────────▶│ /ai/chat  /ai/game           │
                         │ /ai/service  /ai/pdf/*       │
                         └──────────────┬───────────────┘
                                        │
                 ┌──────────────────────┼──────────────────────┐
                 │                      │                      │
        ┌────────▼────────┐    ┌────────▼────────┐    ┌────────▼─────────┐
        │   ChatClient    │    │  ChatMemory     │    │   CoursesTools   │
        │ 四个业务场景独立 │    │ 滑动窗口多轮记忆 │    │ 课程/校区/预约    │
        └────────┬────────┘    └─────────────────┘    └──────────────────┘
                 │
        ┌────────▼─────────────────────────────┐
        │ ChatModel                            │
        │ OpenAI 兼容接口（默认） / Ollama      │
        └──────────────────────────────────────┘

文档入库：
PDF/DOCX → DocumentParser → HeadingAwareSplitter → Embedding → VectorStore
                                                     └──────→ Bm25Index

知识库问答：
Question → HybridRetriever（向量 + BM25，RRF 融合）
         → Reranker 二次排序
         → 带来源标注的上下文
         → ChatModel 流式回答
```

## 核心模块

| 模块 | 职责 |
| --- | --- |
| `config/CommonConfiguration` | 定义四个场景的 `ChatClient`、`ChatMemory` 与 `VectorStore` |
| `controller/*` | 对话、历史、文件上传下载等 HTTP 接口 |
| `parser/*` | PDF/DOCX 解析与章节感知切片 |
| `service/DocumentIngestionService` | 文档入库编排：解析、切片、向量化、索引更新 |
| `index/Bm25Index` | 基于 Lucene 的 BM25 关键词索引 |
| `retrieval/HybridRetriever` | 向量与关键词混合召回，RRF 融合 |
| `retrieval/HttpReranker` | 调用远程 Rerank 服务进行二次排序 |
| `repository/*` | 会话记录与上传文件的本地存储 |
| `tools/CoursesTools` | 暴露给模型的 Function Calling 工具 |
| `eval/*` | RAG 检索与生成效果评测 |

## 核心实现

### 1. 多场景 ChatClient

`CommonConfiguration` 为四类业务分别构建 `ChatClient`，统一使用通用 `ChatModel` 注入，并通过 `MessageChatMemoryAdvisor` 挂载会话记忆：

| Bean | 业务场景 |
| --- | --- |
| `chatClient` | 通用助手，支持文本与多模态附件 |
| `gameChatClient` | 角色扮演游戏 |
| `serviceChatClient` | 课程咨询客服，挂载 `CoursesTools` |
| `pdfChatClient` | 文档知识库问答 |

知识库问答的检索、重排和上下文拼装在 `PdfController` 中显式完成，因此 `pdfChatClient` 不再挂载 `QuestionAnswerAdvisor`，避免重复检索和上下文重复注入。

### 2. 文档解析与章节感知切片

- PDF：优先读取 PDF 书签构建章节路径；无书签时使用标题启发式（如“第X章”、数字编号）识别标题；最终回退为按页分节。
- DOCX：基于 Heading 样式与 outline level 构建章节层级，表格内容按行转换为文本。
- 切片：按章节聚合文本，单块最大 2600 字符、重叠 240 字符，块首附加章节路径。
- 元数据：每个 Chunk 写入 `file_name`、`source_type`、`heading_path`、`heading_level`、`chunk_index`；PDF 额外记录 `page_number`，DOCX 额外记录 `paragraph_index`。

### 3. 混合检索与重排

- `HybridRetriever` 分别从向量库和 BM25 索引召回候选，使用 RRF（k=60）融合排名，返回 `topK × 2` 个候选。
- 向量检索与 BM25 检索均按 `file_name` 精确过滤，保证只检索目标文档。
- `HttpReranker` 调用 text-rerank 接口重新排序；未配置 URL、候选不足或调用异常时回退为原顺序，保证主链路可用。

### 4. 来源引用与拒答

检索结果的元数据被拼接为 `[来源: 文件, 第X页, 第X段, 章节 ...]` 形式的上下文。系统 Prompt 约束模型：

- 只依据检索资料回答；
- 资料不足时明确回答“现有资料不足以确认”；
- 保留来源标注，不虚构文件名、页码或章节。

### 5. 模型切换

项目使用 Spring AI 1.1.0 的原生开关 `spring.ai.model.chat`：

```yaml
spring:
  ai:
    model:
      chat: ${CHAT_PROVIDER:openai}
```

- 默认 `openai`，四个 `ChatClient` 均注入云端 `OpenAiChatModel`。
- 设置 `CHAT_PROVIDER=ollama` 后，自动装配切换为 `OllamaChatModel`，业务代码无需改动。
- 切换仅作用于对话模型；Embedding 与 Rerank 仍使用云端配置，因此知识库检索链路仍需要网络与 API Key。

### 6. 业务工具调用

`CoursesTools` 通过 Spring AI `@Tool` 注解向模型暴露以下能力：

- 按课程类型、学历要求和排序条件查询课程；
- 查询全部校区；
- 创建课程预约单并返回预约单号。

客服场景的 Prompt 约束了信息收集顺序和展示格式，模型在对话中按需触发工具调用。

### 7. 流式响应与会话管理

- 对话接口返回 `Flux<String>`，以分块流式方式输出；内容类型为 `text/html;charset=utf-8`。
- 会话记忆采用 `MessageWindowChatMemory`，保留最近 10 条消息。
- 会话 ID 按业务类型（`chat` / `service` / `pdf`）记录，历史消息按 `chatId` 读取。

## 快速开始

### 环境要求

- JDK 17（项目按 Java 17 编译；当前依赖的 Lombok 版本与 JDK 21 不兼容，请使用 JDK 17 构建）
- Maven 3.9+，或直接使用项目自带的 Maven Wrapper
- MySQL 8.x，数据库 `itheima`，需包含 `course`、`school`、`course_reservation` 三张表
- 一个 OpenAI 兼容的模型服务地址与 API Key
- 可选：本地 Ollama 服务

### 配置说明

`src/main/resources/application.yaml` 中主要配置项：

```yaml
spring:
  ai:
    model:
      chat: ${CHAT_PROVIDER:openai}
    openai:
      base-url: https://your-openai-compatible-endpoint
      api-key: ${OPENAI_API_KEY}
      chat:
        options:
          model: your-chat-model
      embedding:
        options:
          model: text-embedding-v3
          dimensions: 1024
    ollama:
      base-url: http://localhost:11434
      chat:
        model: deepseek-r1:7b
  datasource:
    url: jdbc:mysql://localhost:3306/itheima
    username: ${DB_USERNAME:root}
    password: ${DB_PASSWORD}

rag:
  retrieval:
    default-top-k: 5
    candidate-multiplier: 4
  rerank:
    # 留空则禁用重排
    url: ${RERANK_URL:}
    api-key: ${OPENAI_API_KEY}
    model: qwen3.7-text-rerank
```

可通过环境变量覆盖数据库连接信息，避免在配置文件中明文保存凭据。上例中的 `${DB_USERNAME}`、`${DB_PASSWORD}` 为占位写法，实际以本地环境配置为准。

### 启动应用

```bash
# Linux / macOS
./mvnw spring-boot:run

# Windows
mvnw.cmd spring-boot:run
```

启动后默认监听 `8080` 端口。

### 使用本地 Ollama

```bash
ollama serve
ollama pull deepseek-r1:7b

# 切换对话模型
CHAT_PROVIDER=ollama ./mvnw spring-boot:run
```

注意：工具调用和多模态输入依赖所选本地模型的能力，应选择支持对应能力的模型；Embedding 与 Rerank 不会切换到本地。

## 接口说明

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET / POST | `/ai/chat?prompt=&chatId=` | 通用对话，可附带多个 `files` 附件 |
| GET / POST | `/ai/game?prompt=&chatId=` | 角色扮演游戏 |
| GET / POST | `/ai/service?prompt=&chatId=` | 课程咨询客服 |
| POST | `/ai/pdf/upload/{chatId}` | 上传 PDF/DOCX 并完成解析入库 |
| GET / POST | `/ai/pdf/chat?prompt=&chatId=` | 针对已上传文档进行知识库问答 |
| GET | `/ai/pdf/file/{chatId}` | 下载会话对应的原始文件 |
| GET | `/ai/history/{type}` | 获取指定业务的会话 ID 列表 |
| GET | `/ai/history/{type}/{chatId}` | 获取指定会话的历史消息 |

对话接口以流式方式返回文本，适合前端边接收边渲染。

## 测试

```bash
# 运行全部测试
./mvnw test

# 仅运行模型切换测试（不依赖真实模型服务）
./mvnw test -Dtest=ChatModelSwitchTest

# 运行 RAG 评测（默认关闭，需显式开启）
./mvnw test -Dtest=RAGEvaluationTest \
  -Drag.eval.enabled=true \
  -Drag.eval.limit=5 \
  -Drag.eval.generate=true
```

- 模型切换测试通过最小化 Spring 上下文验证 `openai` / `ollama` 两种配置下四个 `ChatClient` 均可创建，不调用真实 API，也不要求 Ollama 在线。
- RAG 评测使用 `src/test/resources/eval/questions.csv` 问题集与 `test.pdf` 文档，输出 Recall@K、MRR、引用准确率与拒答准确率，明细写入 `target/eval/`。生成答案模式会消耗 Embedding 与对话 Token；答案正确率需人工回填结果 CSV 后再统计。
- 涉及 Spring 上下文的测试需要可用的模型服务配置和 MySQL。

## 当前限制

- 向量存储使用 `SimpleVectorStore` 内存实现，通过 `chat-pdf.json` 在应用启动和关闭时加载/保存；BM25 索引仅存在于内存中，应用重启后需要重新上传文档才能恢复关键词检索。
- 会话历史与文件映射保存在本地，未接入分布式存储。
- 模型切换仅覆盖对话模型，Embedding 与 Rerank 仍为云端服务。
- 项目未包含鉴权、多租户与限流等生产能力。
