---
name: transactional-patterns
description: >
  用于处理 @Transactional、多步骤数据库操作、分布式
  事务，或任何需要原子性保证的代码。涵盖传播规则、
  隔离级别、只读优化和常见陷阱。
---

# 事务模式

## 基本规则

- `@Transactional` 应放在 **服务方法** 上，绝不要放在控制器或仓储上
- 默认传播行为是 `REQUIRED` —— 会加入已有事务或创建新事务
- 对所有写数据库或协调多次写入的方法都应使用
- 对所有只读服务方法使用 `@Transactional(readOnly = true)` —— 可启用优化

```java
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true) // 此服务中所有方法的默认设置
public class OrderService {

    @Transactional // 对写操作覆盖 readOnly
    public Order createOrder(CreateOrderRequest request) {
        inventoryService.reserve(request.items()); // 参与同一事务
        return orderRepository.save(Order.from(request));
    }

    public Optional<Order> findById(UUID id) {
        return orderRepository.findById(id); // 继承 readOnly = true
    }
}
```

## 传播行为

| 传播方式 | 行为 |
|-------------|----------|
| `REQUIRED`（默认） | 加入已有事务或创建新事务 |
| `REQUIRES_NEW` | 始终创建新事务，并挂起已有事务 |
| `SUPPORTS` | 若存在事务则加入，否则无事务执行 |
| `NOT_SUPPORTED` | 始终无事务运行 |
| `MANDATORY` | 必须存在事务，否则抛出异常 |
| `NEVER` | 必须没有事务，若存在则抛出异常 |

```java
// REQUIRES_NEW —— 用于必须在回滚后仍保留的审计日志
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void logAuditEvent(AuditEvent event) {
    auditRepository.save(event); // 独立于父事务提交
}

// 订单事务回滚，但审计日志仍会保存
@Transactional
public void processOrder(Order order) {
    auditService.logAuditEvent(new AuditEvent("ORDER_START", order.getId()));
    try {
        // ... process, may throw
    } catch (Exception e) {
        auditService.logAuditEvent(new AuditEvent("ORDER_FAILED", order.getId()));
        throw e; // 父事务回滚，但审计事务已经提交
    }
}
```

## 自调用陷阱

```java
// ❌ 有问题 —— 自调用会绕过 Spring 代理，`@Transactional` 被忽略
@Service
public class OrderService {
    @Transactional
    public void processAll(List<UUID> ids) {
        ids.forEach(id -> this.processSingle(id)); // 绕过代理！
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void processSingle(UUID id) { ... } // 永远不会创建新事务
}

// ✅ 修复 —— 注入自身代理或提取到独立 Bean
@Service
@RequiredArgsConstructor
public class OrderService {
    private final OrderProcessor orderProcessor; // 独立 Bean

    @Transactional
    public void processAll(List<UUID> ids) {
        ids.forEach(id -> orderProcessor.processSingle(id)); // 通过代理调用
    }
}
```

## 异常处理

```java
// @Transactional 默认对 RuntimeException 回滚
// 对受检异常，请显式声明 rollbackFor

@Transactional(rollbackFor = InsufficientInventoryException.class) // 受检异常
public Order createOrder(CreateOrderRequest request) throws InsufficientInventoryException {
    ...
}

// noRollbackFor —— 用于希望即使出现非致命异常也照常提交的情况
@Transactional(noRollbackFor = OptimisticLockException.class)
public void updateWithRetry(UUID id) { ... }
```

## 乐观锁

```java
@Entity
public class Order {
    @Version
    private Long version; // Hibernate 会自动处理冲突
}

// 处理并发更新
@Transactional
public Order updateStatus(UUID id, OrderStatus newStatus) {
    Order order = orderRepository.findById(id).orElseThrow();
    order.updateStatus(newStatus); // 若其他事务修改过它，会抛出 ObjectOptimisticLockingFailureException
    return orderRepository.save(order);
}
```

## 分布式事务（Saga 模式）

对于跨服务操作，应使用 Saga 模式，而不是分布式事务：

```java
@Service
@RequiredArgsConstructor
public class OrderSaga {

    @Transactional
    public void execute(CreateOrderRequest request) {
        Order order = orderRepository.save(Order.create(request));
        try {
            inventoryClient.reserve(request.items());       // 步骤 1
            paymentClient.charge(order.getId(), request.total()); // 步骤 2
            order.confirm();
            orderRepository.save(order);
        } catch (PaymentException e) {
            inventoryClient.release(request.items()); // 补偿步骤 1
            order.fail("Payment failed");
            orderRepository.save(order);
            throw e;
        }
    }
}
```

## 提交后副作用

绝不要在事务内部触发外部副作用（邮件、Kafka 发布、Webhook、缓存预热）——
如果事务回滚，你已经把它发出去了。应将副作用绑定到提交事件上：

```java
// 发布者 —— 位于事务内
@Transactional
public Order place(UUID id) {
    Order order = orderRepository.findById(id).orElseThrow();
    order.place();
    eventPublisher.publishEvent(new OrderPlaced(order.getId())); // not sent yet
    return orderRepository.save(order);
}

// 监听器 —— 仅在事务成功提交后运行
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
public void onOrderPlaced(OrderPlaced event) {
    emailService.sendConfirmation(event.orderId()); // 安全：数据已持久化
}
```

`AFTER_COMMIT` 会在数据库提交后执行。注意：它运行在**原始事务之外**，因此如果监听器本身还要写数据库，则需要新的 `@Transactional(REQUIRES_NEW)`。这是发布在 [[domain-driven-design]] 聚合中收集的领域事件的清晰方式。

## 常见陷阱
- Agent 把 `@Transactional` 放在控制器上 —— 只应放在服务层
- Agent 在事务内发送邮件 / 发布事件 —— 应使用 `@TransactionalEventListener(AFTER_COMMIT)`
- Agent 在读方法上忘记 `readOnly = true` —— 错过数据库优化
- Agent 在 `this` 上调用 `@Transactional` 方法 —— 自调用会绕过代理
- Agent 期望受检异常回滚 —— 必须添加 `rollbackFor`
- Agent 在 `private` 方法上使用 `@Transactional` —— Spring 代理无法拦截
