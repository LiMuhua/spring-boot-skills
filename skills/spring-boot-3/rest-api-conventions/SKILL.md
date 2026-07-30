---
name: rest-api-conventions
description: >
  用于生成 REST 控制器、响应包装器、DTO、错误处理器或任何
  面向 HTTP 的代码。定义响应包装、HTTP 状态映射、分页和版本管理。
---

# REST API 约定

## 响应包装

所有端点都返回统一的包装结构：

```json
{
  "success": true,
  "data": { },
  "error": null,
  "timestamp": "2026-04-13T10:00:00Z"
}
```

错误响应：
```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "ORDER_NOT_FOUND",
    "message": "Order with id 123 not found",
    "details": []
  },
  "timestamp": "2026-04-13T10:00:00Z"
}
```

## ApiResponse 包装器

```java
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
    boolean success,
    T data,
    ApiError error,
    Instant timestamp
) {
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, Instant.now());
    }

    public static <T> ApiResponse<T> error(String code, String message) {
        return new ApiResponse<>(false, null, new ApiError(code, message, List.of()), Instant.now());
    }
}

public record ApiError(String code, String message, List<String> details) {}
```

## HTTP 状态映射

| 场景 | 状态码 |
|----------|--------|
| GET — found | 200 |
| POST — created resource | 201 |
| PUT/PATCH — updated | 200 |
| DELETE — deleted | 204 (no body) |
| Validation failure | 400 |
| Unauthenticated | 401 |
| Forbidden | 403 |
| Not found | 404 |
| Conflict (duplicate) | 409 |
| Unhandled server error | 500 |

## URL 约定

- **资源使用复数名词**：`/orders`、`/users`、`/products`
- **多词路径使用 kebab-case**：`/order-items`，不要用 `/orderItems`
- **路径中包含版本号**：`/api/v1/orders`
- **嵌套资源最多 2 层**：`/orders/{id}/items` ✅，`/orders/{id}/items/{itemId}/notes` ❌ —— 应扁平化为 `/order-item-notes/{id}`
- **路径中的 ID 使用 UUID**，绝不要暴露自增整数

```
GET    /api/v1/orders              → list (paginated)
POST   /api/v1/orders              → create
GET    /api/v1/orders/{id}         → get one
PUT    /api/v1/orders/{id}         → full update
PATCH  /api/v1/orders/{id}         → partial update
DELETE /api/v1/orders/{id}         → delete
GET    /api/v1/orders/{id}/items   → nested resource
```

## 分页

```json
{
  "success": true,
  "data": {
    "content": [...],
    "page": 0,
    "size": 20,
    "totalElements": 150,
    "totalPages": 8,
    "last": false
  }
}
```

查询参数：`?page=0&size=20&sort=createdAt,desc`

Use Spring Data `Pageable` in controllers:
```java
@GetMapping
public ApiResponse<Page<OrderResponse>> list(Pageable pageable) {
    return ApiResponse.ok(orderService.findAll(pageable).map(OrderResponse::from));
}
```

**请限制页大小。** 直接暴露的 `Pageable` 会接受任意客户端传入的 `?size=100000` —— 一次请求就可能把整张表拖进内存。Spring 默认上限是 2000，对大多数 API 来说仍然过高：

```yaml
spring:
  data:
    web:
      pageable:
        default-page-size: 20
        max-page-size: 100   # 高于此值的请求会被静默截断
```

## 全局异常处理器

```java
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(EntityNotFoundException ex) {
        return ResponseEntity.status(404).body(ApiResponse.error("NOT_FOUND", ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
            .map(e -> e.getField() + ": " + e.getDefaultMessage()).toList();
        return ResponseEntity.status(400)
            .body(new ApiResponse<>(false, null, new ApiError("VALIDATION_FAILED", "Invalid input", details), Instant.now()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGeneric(Exception ex) {
        return ResponseEntity.status(500).body(ApiResponse.error("INTERNAL_ERROR", "An unexpected error occurred"));
    }
}
```

## 常见陷阱
- Agent 返回未包装的原始对象 —— 始终使用 `ApiResponse.ok(...)`
- Agent 用 `ResponseEntity<Map<String, Object>>` 表示错误 —— 应使用 `ApiResponse`
- Agent 把异常处理器放在控制器里 —— 始终使用 `@RestControllerAdvice`
- Agent 在 URL 中使用 `Long` ID —— 应使用 `UUID`
- Agent 接受无限制的 `Pageable` —— 请设置 `spring.data.web.pageable.max-page-size`，否则一次请求可能拉取整张表
- Agent 直接序列化 `Page<Entity>` —— 会暴露 Hibernate 内部实现；应先映射为 DTO
