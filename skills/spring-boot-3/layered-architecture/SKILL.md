---
name: layered-architecture
description: >
  用于生成或修改任何 Spring Boot 类 —— 控制器、服务、仓储、
  DTO、映射器或配置。强制严格的分层隔离，防止业务逻辑
  跨层泄漏。
---

# 分层架构

## 分层规则

```
@RestController        ← 仅处理 HTTP。不写业务逻辑。响应中不要返回 JPA 实体。
      ↓ DTOs
@Service               ← 所有业务逻辑都在这里。负责编排仓储。
      ↓ Domain objects / Entities
@Repository            ← 仅负责数据访问。不写业务逻辑。返回实体或投影。
      ↓ JPA / JDBC
Database
```

## 控制器层
- 处理 HTTP：解析请求、校验输入（`@Valid`）、返回响应
- 每个端点只调用一个服务方法 —— 不要在控制器里编排
- 绝不要直接返回 `@Entity` 类 —— 始终映射为响应 DTO
- 绝不要直接注入 `@Repository` —— 始终经由 `@Service`
- 异常处理通过 `@ControllerAdvice`，不要在控制器中 try/catch

```java
// ✅ 正确
@PostMapping("/orders")
public ResponseEntity<OrderResponse> createOrder(@Valid @RequestBody CreateOrderRequest request) {
    Order order = orderService.createOrder(request);
    return ResponseEntity.status(HttpStatus.CREATED).body(OrderResponse.from(order));
}

// ❌ 错误 —— 控制器中有业务逻辑
@PostMapping("/orders")
public ResponseEntity<Order> createOrder(@RequestBody CreateOrderRequest request) {
    if (request.getItems().isEmpty()) throw new RuntimeException("No items");
    Order order = orderRepository.save(new Order(request)); // direct repo access
    return ResponseEntity.ok(order); // returning entity
}
```

## 服务层
- 包含所有业务逻辑、校验规则和编排
- `@Transactional` 应放在这里，不要放在控制器或仓储
- 只使用构造器注入 —— 绝不要使用 `@Autowired` 字段注入
- 每个聚合根一个服务（OrderService，而不是 OrderAndPaymentService）
- 返回领域对象或 DTO —— 绝不要返回 `HttpServletRequest` / `HttpServletResponse`

```java
// ✅ GOOD
@Service
@RequiredArgsConstructor
public class OrderService {
    private final OrderRepository orderRepository;
    private final InventoryService inventoryService;

    @Transactional
    public Order createOrder(CreateOrderRequest request) {
        inventoryService.reserve(request.getItems());
        Order order = Order.from(request);
        return orderRepository.save(order);
    }
}

// ❌ 错误 —— 字段注入，服务里混入 HTTP 关注点
@Service
public class OrderService {
    @Autowired private OrderRepository orderRepository;

    public ResponseEntity<Order> createOrder(...) { ... } // HTTP type in service
}
```

## 仓储层
- 继承 `JpaRepository<Entity, ID>` 或 `CrudRepository`
- 通过 `@Query` 或派生查询定义自定义查询 —— 除非无法避免，不要写原生 SQL
- 返回实体或 Spring Data 投影 —— 绝不要返回原始 `Object[]`
- 不写业务逻辑 —— 纯数据访问

## DTO
- 请求 / 响应 DTO 分离 —— 绝不要把同一个类同时用于两者
- 校验注解（`@NotNull`、`@Size` 等）只放在请求 DTO 上
- 使用静态工厂方法 `ResponseDto.from(Entity entity)` 做映射
- 不可变 DTO 使用 record（Java 16+）

```java
// ✅ 正确
public record OrderResponse(UUID id, String status, List<LineItemResponse> items) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getStatus().name(),
            order.getItems().stream().map(LineItemResponse::from).toList());
    }
}
```

## 映射器模式
- 将映射逻辑从控制器和服务中移出 —— 使用专用 mapper 类或静态工厂方法
- Mapper 应是普通类或工具类 —— 除非需要注入依赖，否则不应是 Spring Bean
- 实体 → 响应 DTO：在响应 DTO 上提供静态方法（`OrderResponse.from(order)`）
- 请求 DTO → 实体：在实体上提供静态工厂（`Order.from(request)`）或使用 mapper 类
- 集合映射：使用 `.stream().map(OrderResponse::from).toList()` —— 不要手写循环

```java
// ✅ 正确 —— 用专用 mapper 处理复杂映射
public class OrderMapper {

    public static OrderResponse toResponse(Order order) {
        return new OrderResponse(
            order.getId(),
            order.getStatus().name(),
            order.getItems().stream().map(OrderMapper::toLineItem).toList(),
            order.getCreatedAt()
        );
    }

    public static Order toEntity(CreateOrderRequest request, User user) {
        Order order = Order.create(request.customerEmail(), user);
        request.items().forEach(item ->
            order.addItem(item.productId(), item.quantity()));
        return order;
    }

    private static LineItemResponse toLineItem(OrderItem item) {
        return new LineItemResponse(item.getProductId(), item.getQuantity(), item.getPrice());
    }
}
```

## 配置层
- `@Configuration` 类应放在 `config/` 包中 —— 不要放在 `service/` 或 `controller/`
- 配置类不要导入服务或控制器类
- 对成组相关配置使用 `@ConfigurationProperties` 做类型安全配置 —— 不要直接用 `@Value`
- Bean 定义只用于基础设施关注点（RestTemplate、ObjectMapper、SecurityFilterChain）

## 横切关注点
- 日志：使用 `@Slf4j` —— 绝不要用 `System.out.println`
- 校验：在控制器参数上使用 `@Valid`，自定义校验器使用 `@Component`
- 异常处理：使用单个 `@RestControllerAdvice` 类，绝不要在控制器中 try/catch
- 审计：配合 `@EnableJpaAuditing` 使用 `@CreatedDate` / `@LastModifiedDate`

## 常见陷阱
- Agent 倾向于把 `@Transactional` 放在控制器上 —— 应移到服务层
- Agent 使用 `@Autowired` 字段注入 —— 始终使用构造器注入（`@RequiredArgsConstructor`）
- Agent 从控制器返回 `List<Entity>` —— 应始终映射为 `List<ResponseDto>`
- Agent 创建 `OrderAndInventoryService` 这种巨型类 —— 应按聚合拆分
- Agent 把映射逻辑写进控制器 —— 应提取到 mapper 类或 DTO 工厂方法
- Agent 创建依赖 `@Service` Bean 的 `@Configuration` 类 —— 配置层只应负责组装基础设施
