---
name: problem-details-rfc9457
description: >
  用于实现错误处理、异常映射器或错误响应格式化。
  使用 Spring 内置的 `ProblemDetail` 强制遵循 RFC 9457（HTTP API 的问题详情）。
---

# Problem Details —— RFC 9457

Spring Boot 3.x 通过 `ProblemDetail` 原生支持 RFC 9457。

## 在 application.yml 中启用

```yaml
spring:
  mvc:
    problemdetails:
      enabled: true  # enables Spring's built-in RFC 9457 handler
```

## ProblemDetail 响应结构

```json
{
  "type": "https://api.example.com/errors/order-not-found",
  "title": "Order Not Found",
  "status": 404,
  "detail": "No order found with id: 550e8400-e29b-41d4-a716-446655440000",
  "instance": "/api/v1/orders/550e8400-e29b-41d4-a716-446655440000",
  "errorCode": "ORDER_NOT_FOUND",
  "timestamp": "2026-04-13T10:00:00Z"
}
```

## 全局异常处理器

```java
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(EntityNotFoundException.class)
    public ProblemDetail handleNotFound(EntityNotFoundException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("https://api.example.com/errors/not-found"));
        problem.setTitle("Resource Not Found");
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("errorCode", "NOT_FOUND");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(BusinessRuleViolationException.class)
    public ProblemDetail handleBusinessRule(BusinessRuleViolationException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setType(URI.create("https://api.example.com/errors/business-rule"));
        problem.setTitle("Business Rule Violation");
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("errorCode", ex.getErrorCode());
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
        MethodArgumentNotValidException ex, HttpHeaders headers,
        HttpStatusCode status, WebRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_REQUEST, "Request validation failed");
        problem.setType(URI.create("https://api.example.com/errors/validation"));
        problem.setTitle("Validation Failed");
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("violations", ex.getBindingResult().getFieldErrors().stream()
            .map(e -> Map.of("field", e.getField(), "message", e.getDefaultMessage()))
            .toList());
        return ResponseEntity.badRequest().body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleGeneric(Exception ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
            HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
        problem.setType(URI.create("https://api.example.com/errors/internal"));
        problem.setTitle("Internal Server Error");
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("timestamp", Instant.now());
        // 不要在生产环境暴露 ex.getMessage() —— 应改为记录日志
        log.error("Unhandled exception at {}", request.getRequestURI(), ex);
        return problem;
    }
}
```

## 自定义领域异常

```java
// 基础异常
public abstract class DomainException extends RuntimeException {
    private final String errorCode;

    protected DomainException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() { return errorCode; }
}

// 具体异常
public class OrderNotFoundException extends DomainException {
    public OrderNotFoundException(UUID orderId) {
        super("ORDER_NOT_FOUND", "Order not found: " + orderId);
    }
}

public class InsufficientInventoryException extends DomainException {
    public InsufficientInventoryException(UUID productId, int requested, int available) {
        super("INSUFFICIENT_INVENTORY",
            "Insufficient inventory for product %s: requested %d, available %d"
                .formatted(productId, requested, available));
    }
}
```

## 内容协商

客户端可以通过 `Accept: application/problem+json` 显式请求问题详情。启用 `problemdetails.enabled: true` 后，Spring 会自动处理这一点 —— 你的处理器返回 `ProblemDetail`，Spring 会设置正确的 `Content-Type: application/problem+json`。

## ProblemDetail 与 ApiResponse 包装的取舍

| 使用场景 | 方案 |
|---|---|
| 仅错误响应 | ProblemDetail（RFC 9457） |
| 所有响应（成功 + 错误） | ApiResponse 包装 |
| 面向多样化客户端的公开 API | ProblemDetail —— RFC 标准 |
| 内部微服务 | 两者皆可 —— 但服务间要保持一致 |

每个项目只选一种方案。不要成功响应用 `ApiResponse`、错误响应用 `ProblemDetail` 混着来 —— 这会让 API 消费方面对两种不同的响应形状而困惑。

## 常见陷阱
- Agent 认为 `problemdetails.enabled: true` 能覆盖一切 —— 它只会转换 *Spring 自身* 的 MVC 异常；你的领域异常仍然需要 `@ExceptionHandler` 方法
- Agent 用 `Map<String, Object>` 返回错误 —— 应使用 `ProblemDetail`
- Agent 在 500 错误中暴露原始异常消息 —— 应记录日志并返回通用消息
- Agent 在 `ProblemDetail` 之外又使用自定义错误包装 —— 请选择一种标准
- Agent 忘记设置 `type` URI —— 这是 RFC 9457 合规所必需的
- Agent 返回 200 但 body 里是错误 —— 始终使用正确的 HTTP 状态码
- Agent 创建处理器时没有继承 `ResponseEntityExceptionHandler` —— 继承它即可免费获得 Spring 内置异常处理能力
