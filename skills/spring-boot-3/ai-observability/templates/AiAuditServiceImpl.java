package com.example.ai.observability;

import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 面向生产环境的 Spring AI 1.0 GA 审计服务<br/>
 * 在不记录个人身份信息（PII）的情况下，跟踪请求延迟、Token 使用量以及错误信息
 * <p>
 * GA API 说明：
 * <ul>
 *     <li>
 *         CallAroundAdvisor / AdvisedRequest / AdvisedResponse 已在 1.0 GA 版本中移除<br/>
 *         新接口为 CallAdvisor，其方法签名为：adviseCall(ChatClientRequest, CallAdvisorChain)
 *     </li>
 *     <li>Usage.getGenerationTokens() 已更名为 getCompletionTokens()</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "spring.ai")
public class AiAuditServiceImpl implements CallAdvisor, AiAuditService {

    private final AiMetrics metrics;
    private final AiAuditLogMapper mapper;
    private final TaskScheduler taskScheduler;

    /** 模型价格配置; key - 模型名称 */
    private Map<String, double[]> pricing = new HashMap<>();

    @Override
    @DSTransactional(rollbackFor = Exception.class)
    public Long save(AiAuditLogDO logDO) {
        // 以异步方式执行审计操作——不要阻塞响应
        taskScheduler.schedule(DataSourceContextUtils.wrapRunnable(() -> {
            mapper.insert(logDO);
        }), 10);
        return logDO.getId();
    }


    @Override
    public int getOrder() {
        return 0; // 在功能链中首先运行
    }

    @Override
    public String getName() {
        return "AiAuditService";
    }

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

    /**
     * 获取 AI 响应 Token 使用情况。
     *
     * @param response AI响应
     * @return Token使用信息
     */
    private Usage getUsage(ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return null;
        }
        return response.getMetadata().getUsage();
    }

    /**
     * 计算 AI 调用成本。
     *
     * @param model 模型名称
     * @param inputTokens 输入Token
     * @param outputTokens 输出Token
     * @return 成本; 美元
     */
    private double calculateCost(String model, long inputTokens, long outputTokens) {
        double[] prices = pricingProperties.getPricing().get(model);

        if (prices == null) {
            return 0;
        }

        return (inputTokens * prices[0] + outputTokens * prices[1]) / 1_000_000;
    }
    
}
