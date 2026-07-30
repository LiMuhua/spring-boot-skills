---
name: domain-driven-design
description: >
  用于在 DDD 风格项目中处理领域模型、聚合、值对象、领域事件或
  仓储。确保采用富领域模型，而不是贫血 CRUD。
---

# 领域驱动设计

## 聚合规则
- 每个聚合根对应一个仓储
- 外部代码只能通过根访问聚合 —— 绝不要直接访问子实体
- 聚合之间只通过 ID 引用，不要直接持有对象引用
- 保持聚合较小 —— 如果子实体超过 3~4 个，就应拆分

```java
// ✅ 聚合根控制对所有子实体的访问
order.addItem(productId, quantity); // through root
order.removeItem(itemId);           // through root

// ❌ 外部直接访问子实体
order.getItems().add(new OrderItem(...)); // bypasses invariants
```

## 值对象

不可变、无身份、按值相等：

```java
public record Money(BigDecimal amount, Currency currency) {
    public Money {
        if (amount.compareTo(BigDecimal.ZERO) < 0)
            throw new IllegalArgumentException("Amount cannot be negative");
        Objects.requireNonNull(currency);
    }

    public Money add(Money other) {
        if (!currency.equals(other.currency))
            throw new CurrencyMismatchException(currency, other.currency);
        return new Money(amount.add(other.amount), currency);
    }

    public static Money of(String amount, String currency) {
        return new Money(new BigDecimal(amount), Currency.getInstance(currency));
    }
}

public record EmailAddress(String value) {
    public EmailAddress {
        if (!value.matches("^[\\w.-]+@[\\w.-]+\\.[a-z]{2,}$"))
            throw new InvalidEmailException(value);
    }
}
```

## 领域事件

```java
// 事件 —— 不可变 record
public record OrderPlaced(OrderId orderId, CustomerId customerId, Money total, Instant occurredAt) {
    public static OrderPlaced of(Order order) {
        return new OrderPlaced(order.getId(), order.getCustomerId(), order.getTotal(), Instant.now());
    }
}

// 在聚合中收集事件，保存后发布
@Entity
public class Order {
    @Transient
    private final List<Object> domainEvents = new ArrayList<>();

    public void place() {
        this.status = OrderStatus.PLACED;
        domainEvents.add(OrderPlaced.of(this));
    }

    public List<Object> pullDomainEvents() {
        var events = List.copyOf(domainEvents);
        domainEvents.clear();
        return events;
    }
}

// 成功保存后再发布
@Service
@RequiredArgsConstructor
public class OrderApplicationService {
    private final OrderRepository orderRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public Order placeOrder(PlaceOrderCommand command) {
        Order order = orderRepository.findById(command.orderId()).orElseThrow();
        order.place();
        Order saved = orderRepository.save(order);
        saved.pullDomainEvents().forEach(eventPublisher::publishEvent); // 提交后发布
        return saved;
    }
}

// 监听事件 —— 绑定到提交，而不仅仅是发布。
// @EventListener 会在事务内同步触发；如果事务随后回滚，你已经把邮件发出去了。
// 应优先使用 @TransactionalEventListener(AFTER_COMMIT) —— 见 [[transactional-patterns]]。
@Component
@RequiredArgsConstructor
public class OrderPlacedHandler {
    private final EmailService emailService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async
    public void onOrderPlaced(OrderPlaced event) {
        emailService.sendOrderConfirmation(event.customerId(), event.orderId());
    }
}
```

> **让 Spring Data 替你发布。** 不要手动调用 `pullDomainEvents()`，而是聚合根上暴露一个
> `@DomainEvents` 方法（返回已收集的事件）和一个 `@AfterDomainEventPublication` 方法
>（清空事件）。Spring Data 的仓储会在每次 `save()` 时自动提取并发布它们 —— 服务层无需手工编排。

## Specification（复杂查询）

```java
public class OrderSpecifications {
    public static Specification<Order> byStatus(OrderStatus status) {
        return (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    public static Specification<Order> byCustomer(UUID customerId) {
        return (root, query, cb) -> cb.equal(root.get("customerId"), customerId);
    }

    public static Specification<Order> placedAfter(Instant date) {
        return (root, query, cb) -> cb.greaterThan(root.get("placedAt"), date);
    }
}

// 组合
Specification<Order> spec = OrderSpecifications.byStatus(PLACED)
    .and(OrderSpecifications.byCustomer(customerId))
    .and(OrderSpecifications.placedAfter(lastWeek));

orderRepository.findAll(spec, pageable);
```

## 防腐层（ACL）
- 与外部系统或遗留代码集成时，不要让它们的模型渗入你的领域
- 创建 ACL —— 一个把外部数据转换为领域语言的翻译层
- ACL 位于基础设施层，而不是领域层

```java
// ✅ Good的做法 —— ACL 将外部支付 API 翻译为领域概念
@Component
@RequiredArgsConstructor
public class PaymentGatewayAdapter implements PaymentPort {

    private final ExternalPaymentClient client;  // 第三方 SDK

    @Override
    public PaymentConfirmation charge(OrderId orderId, Money amount) {
        // 领域 → 外部
        PaymentApiRequest apiRequest = new PaymentApiRequest(
            orderId.value().toString(),
            amount.amount().doubleValue(),
            amount.currency().getCurrencyCode());

        // 调用外部系统
        PaymentApiResponse apiResponse = client.charge(apiRequest);

        // 外部 → 领域
        return new PaymentConfirmation(
            PaymentId.of(apiResponse.getTransactionId()),
            apiResponse.isSuccessful() ? PaymentStatus.CONFIRMED : PaymentStatus.DECLINED);
    }
}
```

## 常见陷阱
- Agent 创建只有 getter/setter 的贫血模型 —— 应把行为放在领域对象上
- Agent 用 `Long` 作为实体 ID —— 应使用带类型的值对象（`OrderId`、`CustomerId`）
- Agent 把领域逻辑放进服务里 —— 服务应负责编排，而不是决策
- Agent 从外部直接访问子实体 —— 应始终通过聚合根
- Agent 在保存前发布事件 —— 应在成功保存 / 提交后再发布
- Agent 让外部 API 模型进入领域 —— 应使用防腐层进行翻译
