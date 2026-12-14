
package com.itheima.ai.config;

import com.itheima.ai.constant.SystemConstants;
import com.itheima.ai.tools.CoursesTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CommonConfiguration {

    /**
     * 对话记忆。
     */
    @Bean
    public ChatMemory chatMemory() {
        return MessageWindowChatMemory.builder()
                .maxMessages(10)
                .build();
    }

    /**
     * 向量存储。
     *
     * 注意：SimpleVectorStore 是内存实现，应用重启后数据会丢失。
     * 如果项目已经配置了持久化 VectorStore，请保留原有 Bean，
     * 不要重复定义。
     */
    @Bean
    public VectorStore vectorStore(OpenAiEmbeddingModel embeddingModel) {
        return SimpleVectorStore.builder(embeddingModel).build();
    }

    /**
     * 普通聊天客户端。
     */
    @Bean("chatClient")
    public ChatClient chatClient(
            ChatModel chatModel,
            ChatMemory chatMemory) {

        return ChatClient.builder(chatModel)
                .defaultSystem("""
                        你是一个热心、可爱的智能助手，你的名字叫小团团。
                        请用自然、友好、清晰的中文回答问题。
                        先给出结论，再根据需要补充解释或操作步骤。
                        不要输出隐藏的思维链或逐步内部推理；
                        可以提供简明的理由和可核验的依据。
                        """)
                .defaultAdvisors(
                        new SimpleLoggerAdvisor(),
                        MessageChatMemoryAdvisor.builder(chatMemory).build()
                )
                .build();
    }

    /**
     * 游戏业务客户端。
     */
    @Bean("gameChatClient")
    public ChatClient gameChatClient(
            ChatModel chatModel,
            ChatMemory chatMemory) {

        return ChatClient.builder(chatModel)
                .defaultSystem(SystemConstants.GAME_SYSTEM_PROMPT)
                .defaultAdvisors(
                        new SimpleLoggerAdvisor(),
                        MessageChatMemoryAdvisor.builder(chatMemory).build()
                )
                .build();
    }

    /**
     * 业务客服客户端。
     */
    @Bean("serviceChatClient")
    public ChatClient serviceChatClient(
            ChatModel chatModel,
            ChatMemory chatMemory,
            CoursesTools coursesTools) {

        return ChatClient.builder(chatModel)
                .defaultSystem(SystemConstants.SERVICE_SYSTEM_PROMPT)
                .defaultAdvisors(
                        new SimpleLoggerAdvisor(),
                        MessageChatMemoryAdvisor.builder(chatMemory).build()
                )
                .defaultTools(coursesTools)
                .build();
    }

    /**
     * PDF/DOCX 知识库问答客户端。
     *
     * Controller 已经负责：
     * 1. 向量检索 + BM25 混合检索
     * 2. Reranker 重排
     * 3. 构造带来源信息的上下文
     *
     * 因此这里不再添加 QuestionAnswerAdvisor，
     * 避免重复检索以及上下文重复注入。
     */
    @Bean("pdfChatClient")
    public ChatClient pdfChatClient(
            ChatModel chatModel,
            ChatMemory chatMemory) {

        return ChatClient.builder(chatModel)
                .defaultSystem("""
                        你是企业知识库问答助手。

                        请遵守以下规则：
                        1. 只依据用户消息中提供的检索资料回答。
                        2. 如果资料不足，请明确回答“现有资料不足以确认”。
                        3. 对事实性陈述保留检索资料中的来源标注。
                        4. 不要虚构文件名、页码、章节或引用。
                        5. 使用简洁、准确的中文回答。
                        """)
                .defaultAdvisors(
                        new SimpleLoggerAdvisor(),
                        MessageChatMemoryAdvisor.builder(chatMemory).build()
                )
                .build();
    }
}
