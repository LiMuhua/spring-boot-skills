---
name: hexagonal-architecture
description: >
  用于项目采用六边形（端口与适配器）架构时。防止领域
  代码依赖 Spring 或 JPA。看到项目结构中有 domain/、
  application/、infrastructure/ 或 adapters/ 包时使用。
---

# 六边形架构

## 包结构

```
src/main/java/com/example/
├── domain/                     ← Pure Java. Zero framework dependencies.
│   ├── model/                  ← 实体、值对象、聚合
│   ├── port/
│   │   ├── in/                 ← 用例接口（驱动端口）
│   │   └── out/                ← 仓储 / 外部接口（被驱动端口）
│   └── service/                ← 领域服务（纯业务逻辑）
├── application/                ← 编排用例。这里允许使用 Spring。
│   └── usecase/                ← 领域端口的 @Service 实现
└── infrastructure/             ← 所有框架 / 数据库 / HTTP 细节
    ├── persistence/            ← 实现 out 端口的 JPA 适配器
    ├── web/                    ← REST 控制器（驱动适配器）
    └── external/               ← HTTP 客户端、消息适配器
```

## 领域层 —— 零 Spring

```java
// domain/model/Order.java —— 纯 Java，没有注解
public class Order {
    private final OrderId id;
    private final CustomerId customerId;
    private OrderStatus status;
    private final List<OrderItem> items;

    private Order(OrderId id, CustomerId customerId) {
        this.id = id;
        this.customerId = customerId;
        this.status = OrderStatus.PENDING;
        this.items = new ArrayList<>();
    }

    public static Order create(CustomerId customerId) {
        return new Order(OrderId.generate(), customerId);
    }

    public void addItem(ProductId productId, int quantity, Money price) {
        if (status != OrderStatus.PENDING)
            throw new OrderNotModifiableException(id);
        items.add(new OrderItem(productId, quantity, price));
    }

    // 只有 getter —— 没有 setter
}

// domain/model/OrderId.java —— 值对象
public record OrderId(UUID value) {
    public static OrderId generate() { return new OrderId(UUID.randomUUID()); }
    public static OrderId of(String value) { return new OrderId(UUID.fromString(value)); }
}
```

## 端口 —— 只保留接口

```java
// domain/port/in/CreateOrderUseCase.java —— 驱动端口
public interface CreateOrderUseCase {
    Order createOrder(CreateOrderCommand command);
}

// domain/port/in/CreateOrderCommand.java
public record CreateOrderCommand(CustomerId customerId, List<OrderItemData> items) {}

// domain/port/out/OrderRepository.java —— 被驱动端口
public interface OrderRepository {
    Order save(Order order);
    Optional<Order> findById(OrderId id);
    List<Order> findByCustomer(CustomerId customerId);
}

// domain/port/out/InventoryPort.java —— 被驱动端口
public interface InventoryPort {
    void reserve(List<OrderItem> items);
    void release(List<OrderItem> items);
}
```

## 应用层 —— 用例实现

```java
// application/usecase/CreateOrderService.java
@Service  // 这里允许使用 Spring
@RequiredArgsConstructor
@Transactional
public class CreateOrderService implements CreateOrderUseCase {

    private final OrderRepository orderRepository;   // 领域端口（不是 JPA repo）
    private final InventoryPort inventoryPort;        // 领域端口

    @Override
    public Order createOrder(CreateOrderCommand command) {
        Order order = Order.create(command.customerId());
        command.items().forEach(item ->
            order.addItem(item.productId(), item.quantity(), item.price()));
        inventoryPort.reserve(order.getItems());
        return orderRepository.save(order);
    }
}
```

## 基础设施 —— 适配器

```java
// infrastructure/persistence/JpaOrderRepository.java —— 实现领域端口
@Repository
@RequiredArgsConstructor
public class JpaOrderRepository implements OrderRepository {

    private final SpringDataOrderRepository springDataRepo;
    private final OrderMapper mapper;

    @Override
    public Order save(Order order) {
        OrderJpaEntity entity = mapper.toEntity(order);
        return mapper.toDomain(springDataRepo.save(entity));
    }

    @Override
    public Optional<Order> findById(OrderId id) {
        return springDataRepo.findById(id.value()).map(mapper::toDomain);
    }
}

// 单独的 Spring Data 接口 —— 基础设施细节
interface SpringDataOrderRepository extends JpaRepository<OrderJpaEntity, UUID> {}

// infrastructure/web/OrderController.java —— 驱动适配器
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final CreateOrderUseCase createOrderUseCase; // 注入用例端口

    @PostMapping
    public ResponseEntity<ApiResponse<OrderResponse>> create(@Valid @RequestBody CreateOrderRequest request) {
        Order order = createOrderUseCase.createOrder(request.toCommand());
        return ResponseEntity.status(201).body(ApiResponse.ok(OrderResponse.from(order)));
    }
}
```

## 常见陷阱
- Agent 在领域类中导入 `javax.persistence` —— 领域层必须与框架无关
- Agent 直接把 `JpaRepository` 注入用例 —— 应使用领域端口接口
- Agent 把 `@Transactional` 放在领域服务上 —— 它应属于应用层
- Agent 混淆驱动端口与被驱动端口 —— `port/in` = 应用提供的能力，`port/out` = 应用需要的能力
- Agent 创建只有 getter/setter 的贫血领域模型 —— 行为应该存在于领域对象上
