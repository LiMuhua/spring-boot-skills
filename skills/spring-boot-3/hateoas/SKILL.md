---
name: hateoas
description: >
  用于为 REST 响应添加超媒体链接、构建自描述 API，
  或实现 Spring HATEOAS。看到项目中出现 EntityModel、CollectionModel 或
  RepresentationModel 时使用。
---

# Spring HATEOAS

## 依赖

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-hateoas</artifactId>
</dependency>
```

## 何时添加链接

- `self` —— 始终添加，适用于每个资源响应
- `collection` —— 指向列表端点的链接
- `related resources` —— 当客户端通常需要跳转到这些资源时添加
- `actions` —— 当当前状态允许时，添加状态转换链接（例如 `cancel`、`ship`）

## Resource Model

```java
public class OrderModel extends RepresentationModel<OrderModel> {
    private final UUID id;
    private final String status;
    private final String customerEmail;
    private final Instant createdAt;

    // 带链接的静态工厂方法
    public static OrderModel from(Order order) {
        OrderModel model = new OrderModel(
            order.getId(), order.getStatus().name(),
            order.getCustomerEmail(), order.getCreatedAt()
        );

        // 自链接 —— 始终添加
        model.add(linkTo(methodOn(OrderController.class).getById(order.getId())).withSelfRel());

        // 集合链接
        model.add(linkTo(methodOn(OrderController.class).list(null)).withRel("orders"));

        // 根据状态添加条件性动作链接
        if (order.getStatus() == OrderStatus.PENDING) {
            model.add(linkTo(methodOn(OrderController.class)
                .cancelOrder(order.getId())).withRel("cancel"));
        }
        if (order.getStatus() == OrderStatus.PROCESSING) {
            model.add(linkTo(methodOn(OrderController.class)
                .shipOrder(order.getId())).withRel("ship"));
        }

        return model;
    }
}
```

## 控制器

```java
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    @GetMapping("/{id}")
    public ResponseEntity<OrderModel> getById(@PathVariable UUID id) {
        Order order = orderService.findById(id);
        return ResponseEntity.ok(OrderModel.from(order));
    }

    @GetMapping
    public ResponseEntity<CollectionModel<OrderModel>> list(Pageable pageable) {
        Page<Order> orders = orderService.findAll(pageable);

        List<OrderModel> models = orders.getContent().stream()
            .map(OrderModel::from)
            .toList();

        CollectionModel<OrderModel> collection = CollectionModel.of(models,
            linkTo(methodOn(OrderController.class).list(pageable)).withSelfRel()
        );

        // 分页链接
        if (orders.hasNext()) {
            collection.add(linkTo(methodOn(OrderController.class)
                .list(pageable.next())).withRel(IanaLinkRelations.NEXT));
        }
        if (orders.hasPrevious()) {
            collection.add(linkTo(methodOn(OrderController.class)
                .list(pageable.previousOrFirst())).withRel(IanaLinkRelations.PREV));
        }

        return ResponseEntity.ok(collection);
    }
}
```

## 响应结构

```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "status": "PENDING",
  "customerEmail": "user@example.com",
  "_links": {
    "self": { "href": "http://api.example.com/api/v1/orders/550e8400" },
    "orders": { "href": "http://api.example.com/api/v1/orders" },
    "cancel": { "href": "http://api.example.com/api/v1/orders/550e8400/cancel" }
  }
}
```

## RepresentationModelAssembler 模式
- Spring 推荐的从实体构建 HATEOAS 模型的方式
- 实现 `RepresentationModelAssembler<Entity, Model>` —— 可在多个控制器间复用
- 将 assembler 注入控制器，而不是直接调用 `Model.from()`

```java
@Component
public class OrderModelAssembler implements RepresentationModelAssembler<Order, EntityModel<OrderResponse>> {

    @Override
    public EntityModel<OrderResponse> toModel(Order order) {
        EntityModel<OrderResponse> model = EntityModel.of(OrderResponse.from(order),
            linkTo(methodOn(OrderController.class).getById(order.getId())).withSelfRel(),
            linkTo(methodOn(OrderController.class).list(null)).withRel("orders"));

        if (order.getStatus() == OrderStatus.PENDING) {
            model.add(linkTo(methodOn(OrderController.class)
                .cancelOrder(order.getId())).withRel("cancel"));
        }
        return model;
    }
}
```

## 用于分页集合的 PagedModel
- 使用 `PagedResourcesAssembler` 自动生成分页链接（first、prev、next、last）
- 将 `PagedResourcesAssembler<Order>` 注入控制器 —— Spring 会自动创建它

```java
@GetMapping
public ResponseEntity<PagedModel<EntityModel<OrderResponse>>> list(
        Pageable pageable, PagedResourcesAssembler<Order> pagedAssembler) {
    Page<Order> orders = orderService.findAll(pageable);
    PagedModel<EntityModel<OrderResponse>> pagedModel =
        pagedAssembler.toModel(orders, orderModelAssembler);
    return ResponseEntity.ok(pagedModel);
}
```

## 常见陷阱
- Agent 不考虑状态就添加所有链接 —— 只有在动作有效时才添加动作链接
- Agent 在链接中硬编码 URL —— 应始终使用 `linkTo(methodOn(...))` 以获得类型安全链接
- Agent 返回普通 DTO —— 应包装为 `EntityModel.of(dto, links...)` 或继承 `RepresentationModel`
- Agent 将链接逻辑放在控制器里 —— 应提取到 `RepresentationModelAssembler`
- Agent 手工构建分页链接 —— 应改用 `PagedResourcesAssembler`
- Agent 忘记 `self` 链接 —— 每个资源都必须有 `self` 链接
