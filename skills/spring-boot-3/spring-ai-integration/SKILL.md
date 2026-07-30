---
name: spring-ai-integration
description: >
  用于将 LLM、聊天客户端、嵌入、RAG 流水线或 AI Agent 集成到
  Spring Boot 中。涵盖 Spring AI 的 ChatClient、提示模板、嵌入、向量库
  和结构化输出。用户提到 Spring AI、LLM、ChatGPT、Claude、RAG、embeddings 时使用。
---

# Spring AI 集成

## 依赖

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>1.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <!-- 选择你的模型提供方 —— 1.0 GA 将所有 starter 重命名为 spring-ai-starter-* -->
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-model-anthropic</artifactId>
    </dependency>
    <!-- 或者 -->
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-model-openai</artifactId>
    </dependency>

    <!-- 用于 RAG / 向量检索 -->
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-vector-store-pgvector</artifactId>
    </dependency>
</dependencies>
```

> **注意 artifact 名称。** 1.0 GA 已移除旧的 `spring-ai-<x>-spring-boot-starter`
> 坐标。现在的模式是 `spring-ai-starter-model-<provider>`（例如 `-model-anthropic`、
> `-model-openai`）以及 `spring-ai-starter-vector-store-<store>`。基于 GA 之前 Spring AI 训练的
> Agent 仍会输出那些已失效的名称 —— 它们在 Maven Central 中解析不到任何内容。

## ChatClient —— 基本用法

```java
@Service
@RequiredArgsConstructor
public class DocumentSummaryService {

    private final ChatClient chatClient;

    public String summarize(String content) {
        return chatClient.prompt()
            .user(u -> u.text("Summarize the following document in 3 bullet points:\n\n{content}")
                .param("content", content))
            .call()
            .content();
    }

    // 带系统提示词
    public String analyzeFinancial(String document, String language) {
        return chatClient.prompt()
            .system("You are a financial analyst. Respond in {language}.")
            .system(s -> s.param("language", language))
            .user(document)
            .call()
            .content();
    }
}
```

## ChatClient Bean 配置

```java
@Configuration
public class AiConfig {

    @Bean
    public ChatMemory chatMemory() {
        // 1.0 GA：InMemoryChatMemory 已移除。请使用 MessageWindowChatMemory —
        // 它会将历史限制在滑动窗口内，并默认使用内存仓储。
        return MessageWindowChatMemory.builder()
            .maxMessages(20)
            .build();
    }

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder, ChatMemory chatMemory) {
        return builder
            .defaultSystem("You are a helpful assistant for an e-commerce platform.")
            .defaultAdvisors(
                MessageChatMemoryAdvisor.builder(chatMemory).build(), // GA：使用 builder，不要 new(...)
                new SimpleLoggerAdvisor() // 记录提示词 / 响应
            )
            .build();
    }
}
```

## 提示模板（外部化）

```java
// src/main/resources/prompts/analyze-order.st
// 分析这笔订单并识别任何异常：
// Customer: {customer}
// Items: {items}
// Total: {total}
// 标记任何异常模式。

@Service
public class OrderAnalysisService {

    @Value("classpath:prompts/analyze-order.st")
    private Resource promptTemplate;

    public String analyzeOrder(Order order) {
        return chatClient.prompt()
            .user(u -> u.text(promptTemplate)
                .param("customer", order.getCustomerEmail())
                .param("items", order.getItems().toString())
                .param("total", order.getTotal()))
            .call()
            .content();
    }
}
```

## 结构化输出

```java
// 定义目标 record
public record OrderClassification(
    String category,
    String priority,
    List<String> tags,
    boolean requiresManualReview
) {}

@Service
public class OrderClassifier {

    public OrderClassification classify(String orderDescription) {
        return chatClient.prompt()
            .user("Classify this order: " + orderDescription)
            .call()
            .entity(OrderClassification.class); // Spring AI 负责 JSON 解析
    }
}
```

## RAG 流水线

```java
@Configuration
public class RagConfig {

    // 不需要手工定义 VectorStore bean —— spring-ai-starter-vector-store-pgvector
    // starter 会自动配置。直接注入即可。（GA 中已移除旧的 `new PgVectorStore(...)`
    // 构造器；如果必须自己构建，请使用 PgVectorStore.builder(...).）

    @Bean
    public ChatClient ragChatClient(ChatClient.Builder builder, VectorStore vectorStore) {
        return builder
            .defaultAdvisors(
                QuestionAnswerAdvisor.builder(vectorStore)
                    .searchRequest(SearchRequest.builder().topK(5).build()) // GA：使用 builder，不要 defaults().withTopK()
                    .build()
            )
            .build();
    }
}

@Service
@RequiredArgsConstructor
public class KnowledgeService {

    private final VectorStore vectorStore;
    private final ChatClient ragChatClient;

    // 摄入文档
    public void ingest(List<String> documents) {
        List<Document> docs = documents.stream()
            .map(content -> new Document(content))
            .toList();
        vectorStore.add(docs);
    }

    // 通过 RAG 查询
    public String ask(String question) {
        return ragChatClient.prompt()
            .user(question)
            .call()
            .content();
    }
}
```

## 流式响应

```java
@GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public Flux<String> stream(@RequestParam String prompt) {
    return chatClient.prompt()
        .user(prompt)
        .stream()
        .content();
}
```

## application.yml

```yaml
spring:
  ai:
    anthropic:
      api-key: ${ANTHROPIC_API_KEY}
      chat:
        options:
          model: claude-sonnet-4-20250514
          max-tokens: 2048
          temperature: 0.7
    # 或者使用 OpenAI：
    openai:
      api-key: ${OPENAI_API_KEY}
      chat:
        options:
          model: gpt-4o
    vectorstore:
      pgvector:
        initialize-schema: true
        dimensions: 1536
```

## 常见陷阱
- Agent 使用 GA 之前的 artifact 名称（`spring-ai-anthropic-spring-boot-starter`）—— GA 版本应为 `spring-ai-starter-model-anthropic`
- Agent 写出 `new MessageChatMemoryAdvisor(new InMemoryChatMemory())` —— 这两个在 GA 中都已移除；请使用 `MessageChatMemoryAdvisor.builder(chatMemory)` + `MessageWindowChatMemory`
- Agent 写出 `SearchRequest.defaults().withTopK(n)` —— GA 版本是 `SearchRequest.builder().topK(n).build()`
- Agent 硬编码 API key —— 始终使用环境变量 / `${...}`
- Agent 用字符串拼接构造提示词 —— 应使用 `.param()` 模板变量
- Agent 将提示词直接写在代码里 —— 应外部化到 `src/main/resources/prompts/`
- Agent 忽略结构化输出 —— 应使用 `.entity(MyClass.class)`，而不是手动解析
- Agent 用 `.entity(List.class)` 处理列表 —— 泛型会擦除；应传入 `new ParameterizedTypeReference<List<X>>() {}`
- Agent 跳过 API 调用的错误处理 —— 应用 try/catch，区分 `NonTransientAiException`（不要重试）与 `TransientAiException`（可重试）
- Agent 忘记在 memory advisor 上为每个用户设置 `conversationId` —— 所有用户会共享同一段聊天历史
- Agent 使用了错误的模型字符串 —— 请对照提供方文档核实模型名称
