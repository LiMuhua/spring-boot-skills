---
name: mcp-server
description: >
  用于在 Java/Spring Boot 中构建 MCP（Model Context Protocol）服务器。涵盖工具
  注册、资源暴露、提示模板，以及使用官方 MCP Java SDK 的生产部署。用户提到 MCP、AI Agent
  集成或工具调用时使用。
---

# MCP 服务器 —— Java SDK

官方 Java SDK：https://github.com/modelcontextprotocol/java-sdk
由 Anthropic 与 Spring AI 共同维护。

## 依赖

独立 SDK 已达到 **1.0.0 GA**（`io.modelcontextprotocol.sdk:mcp`）。大多数 Spring Boot
应用应改用 **Spring AI MCP starter** —— 它会自动配置服务器、传输层和工具扫描。
该 starter 的坐标在 Spring AI 1.0 GA 中已重命名为 `spring-ai-starter-mcp-server-*`。

```xml
<!-- Spring Boot 推荐：请选择一个传输 starter -->
<!-- stdio（Claude Desktop / Claude Code 在本地启动 jar） -->
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-mcp-server</artifactId>
</dependency>
<!-- 或者通过 Spring MVC 走远程 HTTP（SSE + Streamable-HTTP） -->
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-mcp-server-webmvc</artifactId>
</dependency>
<!-- 或者响应式：spring-ai-starter-mcp-server-webflux -->
```

```xml
<!-- 或者直接使用原生 SDK（不经 Spring AI），当前为 1.0.0 GA -->
<dependency>
    <groupId>io.modelcontextprotocol.sdk</groupId>
    <artifactId>mcp</artifactId>
    <version>1.0.0</version>
</dependency>
```

> 旧的 `spring-ai-mcp-server-spring-boot-starter` 名称已经失效。GA 版本是 `spring-ai-starter-mcp-server`
>（stdio）、`-webmvc`（servlet SSE / Streamable-HTTP）以及 `-webflux`（响应式）。

## 最小 MCP 服务器（stdio 传输）

```java
@SpringBootApplication
public class OrderMcpServer {
    public static void main(String[] args) {
        var transport = new StdioServerTransportProvider();

        var server = McpServer.sync(transport)
            .serverInfo("order-service-mcp", "1.0.0")
            .capabilities(ServerCapabilities.builder().tools(true).resources(true).build())
            .tools(getOrderTool(), listOrdersTool())
            .build();

        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
    }
}
```

## 定义工具

```java
// 带类型输入 / 输出的工具
private static McpServerFeatures.SyncToolSpecification getOrderTool() {
    var schema = """
        {
          "type": "object",
          "properties": {
            "orderId": { "type": "string", "description": "订单的 UUID" }
          },
          "required": ["orderId"]
        }
        """;

    return McpServerFeatures.SyncToolSpecification.builder()
        .tool(Tool.builder()
            .name("get_order")
            .description("通过 ID 获取单个订单，包含所有行项目和状态历史")
            .inputSchema(schema)
            .build())
        .callHandler((exchange, args) -> {
            String orderId = (String) args.get("orderId");
            try {
                Order order = orderService.findById(UUID.fromString(orderId));
                return new CallToolResult(List.of(
                    new TextContent(objectMapper.writeValueAsString(order))
                ), false);
            } catch (EntityNotFoundException e) {
                return new CallToolResult(List.of(
                    new TextContent("未找到订单：" + orderId)
                ), true); // isError = true
            }
        })
        .build();
}
```

## Spring Boot 集成（推荐）

```java
@Configuration
public class McpToolsConfig {

    @Bean
    public ToolCallbackProvider orderTools(OrderService orderService, ObjectMapper objectMapper) {
        return MethodToolCallbackProvider.builder()
            .toolObjects(new OrderMcpTools(orderService, objectMapper))
            .build();
    }
}

@Component
public class OrderMcpTools {
    private final OrderService orderService;
    private final ObjectMapper objectMapper;

    // Spring AI 基于注解的工具注册
    @Tool(description = "通过 ID 获取订单，包含完整行项目和状态历史")
    public String getOrder(@ToolParam(description = "订单的 UUID") String orderId) {
        try {
            Order order = orderService.findById(UUID.fromString(orderId));
            return objectMapper.writeValueAsString(OrderResponse.from(order));
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    @Tool(description = "列出某个客户的订单，可按状态筛选")
    public String listOrders(
        @ToolParam(description = "客户邮箱地址") String email,
        @ToolParam(description = "按状态筛选：PENDING、PROCESSING、SHIPPED、DELIVERED", required = false) String status
    ) {
        List<Order> orders = status != null
            ? orderService.findByEmailAndStatus(email, OrderStatus.valueOf(status))
            : orderService.findByEmail(email);
        return objectMapper.writeValueAsString(orders.stream().map(OrderResponse::from).toList());
    }
}
```

## MCP 服务器的 application.yml

```yaml
spring:
  ai:
    mcp:
      server:
        name: order-service-mcp
        version: 1.0.0
        type: SYNC          # SYNC（阻塞）或 ASYNC（响应式 / WebFlux）
        # --- stdio：需要 spring-ai-starter-mcp-server，并关闭 banner / 控制台日志 ---
        stdio: true         # 帧协议走 stdin/stdout —— 不能有其他内容写入
        # --- 远程：则需要 -webmvc 或 -webflux starter ---
        # protocol: STREAMABLE   # SSE | STREAMABLE | STATELESS（Streamable-HTTP 是 2025-06-18 的默认值）
```

> **stdio 服务器必须保持 stdout 干净。** 任何日志行、启动横幅或 `System.out.println` 都会破坏
> JSON-RPC 帧，客户端会静默断开连接。对于 stdio，请设置
> `spring.main.banner-mode=off`，并将日志输出到文件或 stderr。

## 暴露资源

```java
@Bean
public List<McpServerFeatures.SyncResourceSpecification> mcpResources(OrderRepository repo) {
    return List.of(
        McpServerFeatures.SyncResourceSpecification.builder()
            .resource(Resource.builder()
                .uri("orders://recent")
                .name("最近订单")
                .description("所有客户最近 50 笔订单")
                .mimeType("application/json")
                .build())
            .readHandler((exchange, request) -> {
                List<Order> recent = repo.findTop50ByOrderByCreatedAtDesc();
                return new ReadResourceResult(List.of(
                    new TextResourceContents(request.uri(),
                        objectMapper.writeValueAsString(recent), "application/json")
                ));
            })
            .build()
    );
}
```

## claude_desktop_config.json / .mcp.json

```json
{
  "mcpServers": {
    "order-service": {
      "command": "java",
      "args": ["-jar", "/path/to/order-mcp-server.jar"],
      "env": {
        "SPRING_DATASOURCE_URL": "jdbc:postgresql://localhost:5432/orders"
      }
    }
  }
}
```

## 错误处理模式

```java
// 始终返回结构化错误 —— 绝不要从工具处理器中抛出异常
private CallToolResult safeExecute(Supplier<Object> action) {
    try {
        return new CallToolResult(
            List.of(new TextContent(objectMapper.writeValueAsString(action.get()))),
            false
        );
    } catch (EntityNotFoundException e) {
        return errorResult("NOT_FOUND", e.getMessage());
    } catch (Exception e) {
        log.error("Tool execution failed", e);
        return errorResult("INTERNAL_ERROR", "发生了意外错误");
    }
}

private CallToolResult errorResult(String code, String message) {
    return new CallToolResult(
        List.of(new TextContent(String.format("{\"error\":\"%s\",\"message\":\"%s\"}", code, message))),
        true // isError 标志 —— agent 会识别这是错误
    );
}
```

## 常见陷阱
- Agent 生成 Python MCP 代码 —— 应始终使用 Java SDK
- Agent 使用已失效的 `spring-ai-mcp-server-spring-boot-starter` 名称 —— GA 版本是 `spring-ai-starter-mcp-server[-webmvc|-webflux]`
- Agent 锁定 SDK `0.9.0` —— 独立 SDK 的 GA 版本是 `1.0.0`（或者直接使用 Spring AI starter）
- Agent 在 stdio 服务器上把日志写到 stdout —— 会破坏 JSON-RPC 帧；请关闭 banner 并把日志写到文件 / stderr
- Agent 在错误结果中忘记设置 `isError = true` —— agent 无法区分错误和数据
- Agent 在工具处理器里使用 `FetchType.EAGER` —— 会触发 N+1，应使用投影
- Agent 直接暴露实体 —— 返回前应序列化为 DTO
- Agent 忽略 `shutdown hooks` —— JVM 关闭时应始终关闭服务器
- Agent 写出含糊的工具描述 —— 这个描述就是模型读取的提示词；应明确说明何时调用以及返回什么
- `stdio` 适用于本地工具（Claude Code、Claude Desktop）；`-webmvc`/`-webflux` + Streamable-HTTP 适用于远程
