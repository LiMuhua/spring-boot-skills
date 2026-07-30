---
name: ai-observability
description: >
  在为 Spring AI 或 LLM 集成代码添加监控、指标、日志记录或追踪功能时使用。
  涵盖令牌追踪、延迟测量、成本估算以及提示词/响应日志记录。
  当用户提及 AI 监控、令牌成本或 LLM 可观测性时使用。
---

# AI Observability

## 依赖项

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
<dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-registry-prometheus</artifactId>
</dependency>
```

## Spring AI 内置可观测性

Spring AI 1.0+ 已经内置了基于 Micrometer 的可观测性埋点能力。

```yaml
spring:
  ai:
    chat:
      observations:
        log-prompt: true     # GA 将 include-prompt 重命名为 log-prompt。在生产环境(PII)中设为 OFF。
        log-completion: true # GA 将 include-completion 重命名为 log-completion。在生产环境(PII)中设 为 OFF。
management:
  metrics:
    tags:
      application: order-service
  endpoints:
    web:
      exposure:
        include: health,prometheus,metrics
```

自动生成的指标 (遵循 OpenTelemetry GenAI 语义规范)：
- `gen_ai.client.operation` — 模型调用延迟指标，包含 provider(模型提供商) 和 model(具体模型) 的标签。
- `gen_ai.client.token.usage` — token 使用量统计 (输入 Token / 输出 Token / 总 Token)。
- `spring.ai.chat.client` — ChatClient层面的操作计时器/追踪 Span。

## 自定义 AI 指标

```java
@Component
@RequiredArgsConstructor
public class AiMetrics {

    private final MeterRegistry meterRegistry;

    private final Timer.Builder promptTimer = Timer.builder("ai.prompt.latency")
        .description("LLM prompt latency");

    private final Counter.Builder tokenCounter = Counter.builder("ai.tokens.used")
        .description("Total tokens consumed");

    public <T> T track(String operation, String model, Supplier<T> call) {
        return Timer.builder("ai.prompt.latency")
            .tag("operation", operation)
            .tag("model", model)
            .register(meterRegistry)
            .recordCallable(() -> call.get());
    }

    public void recordTokens(String operation, String model, int inputTokens, int outputTokens) {
        Counter.builder("ai.tokens.used")
            .tag("operation", operation)
            .tag("model", model)
            .tag("type", "input")
            .register(meterRegistry)
            .increment(inputTokens);

        Counter.builder("ai.tokens.used")
            .tag("operation", operation)
            .tag("model", model)
            .tag("type", "output")
            .register(meterRegistry)
            .increment(outputTokens);
    }
}
```

## 提示词/响应日志记录 Advisor

正式发布版本(GA)替换了整个 Advisor API：`CallAroundAdvisor` → `CallAdvisor`, `AdvisedRequest` →
`ChatClientRequest`, `AdvisedResponse` → `ChatClientResponse`, and `Usage.getGenerationTokens()` →
`getCompletionTokens()`。

AI Agent 经常会生成旧版本的 API，但这些旧 API 在 Spring AI 1.0 中无法编译通过。


```java
@Slf4j
@Service
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "spring.ai")
public class AiAuditServiceImpl implements CallAdvisor, AiAuditService {    
    
    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        String requestId = UUID.randomUUID().toString();
        long startTime = System.currentTimeMillis();

        try {
            ChatClientResponse response = metrics.track("chat",request.model(),() -> chain.nextCall(request));
            ChatResponse chatResponse = response.chatResponse();

            long inputTokens = 0;
            long outputTokens = 0;
            double cost = 0;

            Usage usage = getUsage(chatResponse);
            if (usage != null) {
                inputTokens = usage.getPromptTokens();
                outputTokens = usage.getCompletionTokens();

                metrics.recordTokens(request.model(), inputTokens, outputTokens);

                cost = calculateCost(request.model(), inputTokens, outputTokens);

                metrics.recordCost(request.model(), cost);
            }

            long latency = System.currentTimeMillis() - startTime;

            log.info(
                    "AI request completed: requestId={}, model={}, inputTokens={}, outputTokens={}, cost={}, latency={}ms",
                    requestId, request.model(), inputTokens, outputTokens, cost, latency
            );

            save(AiAuditLogDO.builder()
                    .operation("chat")
                    .model(request.model())
                    .inputTokens(inputTokens)
                    .outputTokens(outputTokens)
                    .estimatedCostUsd(cost)
                    .latencyMs(latency)
                    .success(true)
                    .build());

            return response;
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - startTime;

            log.error("AI request failed: requestId={}, model={}, latency={}ms",
                    requestId, request.model(), latency, e
            );

            save(AiAuditLogDO.builder()
                    .operation("chat")
                    .model(request.model())
                    .latencyMs(latency)
                    .success(false)
                    .errorMessage(e.getMessage())
                    .build());

            throw e;
        }
    }

    @Override
    public String getName() { return "AiAuditAdvisor"; }

    @Override
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }
}
```

## 成本估算

```java
@Service
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "spring.ai")
public class AiAuditServiceImpl implements CallAdvisor, AiAuditService {

    private final AiMetrics metrics;

    /** 模型价格配置; key - 模型名称 */
    private Map<String, double[]> pricing = new HashMap<>();

    /**
     * 估算 AI 调用成本
     *
     * @param model 模型名称
     * @param inputTokens 输入 Token 数
     * @param outputTokens 输出 Token 数
     * @return 美元成本
     */
    private double calculateCost(String model, long inputTokens, long outputTokens) {
        double[] prices = pricingProperties.getPricing().get(model);

        if (prices == null) {
            return 0;
        }

        return (inputTokens * prices[0] + outputTokens * prices[1]) / 1_000_000;
    }

}
```

## AI Audit Log 数据结构

```java
@Data
@Builder
@TenantIgnore
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@TableName("ai_audit_log")
@KeySequence("ai_audit_log_seq") // PgSQL 自增序列
public class AiAuditLogDO extends BaseDO {
    @TableId
    private Long id;
    private String operation;
    private String model;
    private int inputTokens;
    private int outputTokens;
    private double estimatedCostUsd;
    private long latencyMs;
    private boolean success;
}

// 使用异步操作以避免阻塞主流程
public void saveAuditLog (AiAuditLogDO log){
    taskScheduler.schedule(DataSourceContextUtils.wrapRunnable(() -> {
        auditLogMapper.save(log);
    }), 10);
}
```

## application.yml — 完整可观测性

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,prometheus,metrics,info
  metrics:
    distribution:
      percentiles-histogram:
        ai.prompt.latency: true  # 可用 P50/P95/P99
  tracing:
    sampling:
      probability: 1.0  # 开发环境中采用100%追踪采样，生产环境中减少采样量

logging:
  level:
    org.springframework.ai: DEBUG  # 仅在开发环境中启用
```

## 常见问题
- Agent 实现了 `CallAroundAdvisor`/`AdvisedRequest` — 这些 API 已在 GA(正式版本) 中移除；请使用 `CallAdvisor`/`ChatClientRequest`
- Agent 调用了 `usage.getGenerationTokens()` — GA 版本已将其重命名为 `getCompletionTokens()`
- Agent 在生产环境中记录完整的 prompt — 为了保护 PII (个人身份信息) 安全，请保持 `log-prompt: false`
- Agent 跳过了审计保存的异步处理 — 始终使用 `TaskScheduler` 并封装需要的线程上下文来避免影响主流程延迟
- Agent 在指标中遗漏失败调用 — 应使用 error 标签单独追踪错误
