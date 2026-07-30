---
name: spring-data-dal
description: >
  在生成 DAL 实体、存储库、查询或任何涉及持久化层的代码时使用
  涵盖实体命名约定、N+1 问题防范、投影以及查询模式。
---
# Spring Data DAL

## 实体命名规范

```java
/**
 * 订单明细表 order_details 实体映射 DO
 * @author LiMuhua
 * @since 2026.03.30 14:09:34
 */
@Data
@Builder
@TenantIgnore
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
@TableName(value = "order_details", autoResultMap = true)
@KeySequence("order_details_seq") // PostgreSQL 自增序列
@Schema(description = "订单明细表实体 DO")
public class OrderDetailDO extends BaseDO {

    /** 主键ID */
    @TableId
    @Schema(description = "自增主键ID")
    private Long id;

    /** 数据唯一标识 */
    @Schema(description = "唯一标识码")
    @TableField(typeHandler = UuidTypeHandler.class)
    private UUID uuid;

    /** 关联订单ID {@link OrderDO#getId()} */
    @Schema(description = "订单ID; 外键约束", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long orderId;

    /** 商品ID {@link ProductDO#getId()} */
    @Schema(description = "商品ID; 外键约束", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long productId;

    /** 商品数量 */
    @Schema(description = "商品数量")
    private Integer quantity;

    /** 商品单价 */
    @Schema(description = "商品单价")
    private BigDecimal price;

    /** 订单总价*/
    @Schema(description = "订单总价", requiredMode = Schema.RequiredMode.REQUIRED)
    private BigDecimal amount;

    @Schema(description = "订单状态", requiredMode = Schema.RequiredMode.REQUIRED)
    @InEnum(value = OrderStatusEnum.class, message = "订单状态状态必须是 {value}")
    private String status;

}
```

## 实体命名规则

- 实体类统一继承对应业务基类（如 `BaseDO`），禁止直接使用普通 POJO 作为数据库映射对象
- 实体命名使用 `XXXDO` 后缀，表示数据库持久化对象（Data Object）
- 表名通过 `@TableName` 显式声明，禁止依赖默认驼峰转换
- 主键字段统一使用 `Long` 类型，PostgreSQL 自增主键通过 `@KeySequence` 指定序列
- UUID 类型字段使用 `UuidTypeHandler` 显式处理，并开启 `autoResultMap = true`
- 字段注释统一采用不换行的 JavaDoc 简短描述，关联字段使用 `{@link XXXDO#getXXX()}` 标明来源
- 外键字段必须在 `@Schema` 中标注 `外键约束`，并根据数据库约束设置 `requiredMode = Schema.RequiredMode.REQUIRED`
- 枚举字段必须使用 `@InEnum` 校验，禁止直接使用魔法字符串
- 金额字段统一使用 `BigDecimal`，禁止使用 `float` 或 `double`
- 状态、类型等枚举字段统一存储枚举名称（String），禁止使用枚举序号
- 实体类统一添加 `@Data`、`@Builder`、`@NoArgsConstructor`、`@AllArgsConstructor`
- 继承基类时必须添加 `@ToString(callSuper = true)` 和 `@EqualsAndHashCode(callSuper = true)`
- 默认继承`BaseDO` 的实体类添加 `@TenantIgnore` (根据实际业务调整); 如需租户支持需手动改为继承 `TenantBaseDO` 并移除此注解
- 禁止在 DO 中添加业务逻辑方法，复杂业务行为应放在 Service 层处理
- 禁止在 DO 中直接关联其他实体对象（如 `private OrderDO order`），避免产生隐式查询和 N+1 问题
- 集合类型字段禁止直接作为实体属性映射，若存在必须初始化为空集合，禁止为 `null`
- 字段顺序保持：主键 → 唯一标识 → 外键 → 业务字段 → 状态字段 → 审计字段

## 框架约束

这些规则描述的是框架封装后的整体使用方式：生成实体、Mapper、查询、批量写入和多数据源访问时，必须同时满足本节约束。

- 禁止在 Service 层构造 Mybatis Wrapper，约束 SQL 只在 Mapper 中产生
- framework 对 `spring-boot-starter-mybatis` 做了二次封装，生成代码时优先使用增强能力替代原生 MyBatis，例如 `BaseMapperX` 代替 `BaseMapper`、`LambdaQueryWrapperX` 代替 `LambdaQueryWrapper`。
- 同模块实体允许使用 `MPJLambdaWrapperX` 做联表查询；跨模块查询优先使用聚合查询或显式 DTO 查询，但如果涉及分页、排序一致性或总数准确性，聚合查询不能保证分页结果绝对真实，必须下沉为原生 `SQL` 查询，以优先保证数据稳定性和边界清晰。
- 如果启用了自动路由 `ModuleDataSourceAspect`，使用 `@DSTransactional` 代替 `@Transactional`。
- 异步执行统一使用 `taskScheduler.schedule`；需要传递数据源上下文时，使用 `DataSourceContextUtils.wrapRunnable`包装。
- 跨 Maven 模块禁止强耦合地直接引入另一个模块的 Service、Mapper 等实现类；只允许互相访问 `api` 包和 `enums` 包。若需要其它模块能力，先通过该模块暴露 API 接口复用已有能力。

**优先级说明：**

- 本节是 DAL 生成时的总纲，遇到事务、模块边界等问题时，先遵守这里的约束。
- 更细的事务语义见 `transactional-patterns`，更细的模块依赖边界见 `multi-module-maven`；但只要涉及 DAL 代码生成，最终仍以本节的访问稳定性要求为准。

## N+1 问题防范

**识别：** 先查出一批订单，再在循环中按订单 ID 查询订单明细，会产生 `1 + N` 次数据库访问。MyBatis-Plus 不存在 JPA 的懒加载；N+1 通常由 Service 层的逐条查询导致。

**处理方式：** 一次查询主记录，一次通过 `IN` 批量查询关联记录，再按外键分组装配 VO。Service 只负责调用 Mapper 专用方法，不在 Service 层构造 MyBatis Wrapper；DO 只映射单表字段，不保存关联 DO。

```java
List<OrderDO> orders = orderMapper.selectListByStatus(status);

if (orders.isEmpty()) {
    return List.of();
}

List<Long> orderIds = orders.stream().map(OrderDO::getId).toList();
Map<Long, List<OrderDetailDO>> detailsByOrderId = orderDetailMapper.selectListByOrderIds(orderIds)
        .stream().collect(Collectors.groupingBy(OrderDetailDO::getOrderId));

return orders.stream()
        .map(order -> OrderConvert.INSTANCE.convert(order, detailsByOrderId.getOrDefault(order.getId(), List.of())))
        .toList();
```

**复杂只读查询：** 当列表页只需要部分字段，或需要跨表过滤、聚合与排序时，在 Mapper 中定义专用的视图 DTO 查询，并在 XML 或 `@Select` 中使用显式 SQL；不要先查询完整 DO 再逐条补充数据。

```java
List<OrderSummaryRespDTO> selectSummaryList(@Param("status") String status);
```

```xml
<select id="selectSummaryList"
        resultType="com.example.module.order.dal.view.OrderSummaryViewDTO">
    SELECT o.id,
           o.uuid,
           o.status,
           o.amount,
           COUNT(od.id) AS detailCount
    FROM orders o
    LEFT JOIN order_details od ON od.order_id = o.id
    WHERE o.status = #{status}
    GROUP BY o.id, o.uuid, o.status, o.amount
</select>
```

**注意：** `IN` 参数过多时应按数据库和 JDBC 驱动限制分批查询；分页场景只对当前页订单 ID 批量加载关联数据，禁止为整张表预加载关联记录。

## 查询模式

```java
@Mapper
public interface OrderMapper extends BaseMapperX<OrderDO> {

    default List<OrderDO> selectListByStatus(String status) {
        return selectList(new LambdaQueryWrapperX<OrderDO>()
                .eq(OrderDO::getStatus, status));
    }

    default boolean selectExistsByUuidAndStatus(UUID uuid, String status) {
        return selectCount(new LambdaQueryWrapperX<OrderDO>()
                .eq(OrderDO::getUuid, uuid)
                .eq(OrderDO::getStatus, status)) > 0;
    }

    List<OrderSummaryRespDTO> selectSummaryList(@Param("status") String status);
}

@Mapper
public interface OrderDetailMapper extends BaseMapperX<OrderDetailDO> {

    default List<OrderDetailDO> selectListByOrderIds(Collection<Long> orderIds) {
        return selectList(new LambdaQueryWrapperX<OrderDetailDO>()
                .inIfPresent(OrderDetailDO::getOrderId, orderIds));
    }
}
```

**规则：**

- 单表等值、范围和排序条件使用 `LambdaQueryWrapperX`，禁止拼接字段名或 SQL 片段。
- 需要联表、聚合、视图、窗口函数时，定义 Mapper 专用 DTO 方法，并在 XML 中编写参数化 SQL；跨模块分页或需要绝对真实分页结果时，必须下沉为原生 SQL 查询，不能依赖聚合查询。
- 仅需判断记录是否存在时使用 `selectCount` 或专用 `EXISTS` SQL，禁止先查询完整 DO。
- 查询条件由 Mapper 专用方法承载；Service 只传递参数，不在 Service 层构造 MyBatis Wrapper。

## 分页查询

```java
public PageResult<OrderDO> selectPage(OrderPageReqVO reqVO) {
    Page<OrderDO> page = new Page<>(reqVO.getPageNo(), reqVO.getPageSize());
    Page<OrderDO> result = orderMapper.selectPage(page,
            new LambdaQueryWrapperX<OrderDO>()
                    .eqIfPresent(OrderDO::getStatus, reqVO.getStatus())
                    .orderByDesc(OrderDO::getCreateTime)
                    .orderByDesc(OrderDO::getId));

    return new PageResult<>(result.getRecords(), result.getTotal());
}
```

**规则：**

- 列表接口必须使用分页参数并限制单页大小，禁止直接调用无条件 `selectList` 查询全表。
- 默认按 `createTime DESC, id DESC` 排序，保证分页结果稳定；按其他字段排序时同样追加 `id` 作为次级排序。
- 联表分页应优先按主表分页后再批量加载关联数据；如果业务要求分页结果和总数必须绝对真实，不能使用聚合分页，需下沉为原生 SQL 查询并验证映射结果。

## 关联数据维护

DO 之间只通过外键 ID 关联，不定义对象引用、集合属性或级联配置。创建、更新和删除主从数据必须由 Service 在事务中显式执行：

```java
@DSTransactional(rollbackFor = Exception.class)
public void deleteOrder(Long orderId) {
    if (orderMapper.deleteById(orderId) == 0) {
        throw exception(ORDER_NOT_EXISTS);
    }
    orderDetailMapper.deleteByOrderId(orderId));
}
```

**规则：**

- 写入子表时显式设置外键 `orderId`；删除主表时按业务规则显式删除、归档或拒绝删除关联记录。
- 涉及多表修改的操作必须加 `@DSTransactional(rollbackFor = Exception.class)`，禁止依赖 ORM 级联。
- 外键列必须建立索引；若数据库启用外键约束，其约束策略应与 Service 的删除规则一致。

## 深分页规范

使用游标而非 `OFFSET`；`OFFSET` 越大，数据库需要扫描并丢弃的记录越多。面向大表或无限滚动场景，使用最后一条记录的排序键作为游标：

```xml
<select id="selectNextPage"
        resultType="com.example.module.order.dal.dataobject.OrderDO">
    SELECT *
    FROM orders
    WHERE status = #{status}
    <if test="lastCreateTime != null and lastId != null">
        AND (create_time < #{lastCreateTime}
             OR (create_time = #{lastCreateTime} AND id < #{lastId}))
    </if>
    ORDER BY create_time DESC, id DESC
    LIMIT #{limit}
</select>
```

`(create_time, id)` 组合解决时间相同的排序冲突，使游标稳定。为该查询建立与筛选和排序顺序一致的联合索引，例如 `(status, create_time DESC, id DESC)`。

## 批量写入

批量新增、更新或删除必须使用 Mapper 的批量能力，禁止在循环中逐条调用数据库：

```java
@DSTransactional(rollbackFor = Exception.class)
public void createOrderDetails(Long orderId, List<OrderDetailDO> details) {
    details.forEach(detail -> detail.setOrderId(orderId));
    orderDetailMapper.insertBatch(details);
}
```

**规则：**

- 批次大小应结合 JDBC 驱动、数据库参数限制和单行数据大小设置；大量数据必须分批处理。
- 批量操作与关联主表修改必须在同一事务中执行，并检查受影响行数是否符合业务预期。
- PostgreSQL 使用 `@KeySequence` 获取主键时，确认当前 MyBatis-Plus 版本和批量插入实现能回填主键；不支持时按可验证的分批策略写入，禁止假设主键已回填。

## 常见问题

- 在循环中按主键或外键查询关联记录：改为收集 ID 后使用 `IN` 批量查询并分组。
- 在 DO 中添加关联 DO、集合或 JPA 注解：DO 只映射本表字段，关联数据在 Service 层显式装配。
- 使用 `UUID` 作为主键：本规范的主键统一使用自增主键 `Long`；UUID 仅作为业务唯一标识并使用 `UuidTypeHandler`。
- 列表接口无条件 `selectList`：必须使用分页；超深分页改用游标查询。
- 直接拼接 SQL 条件、排序字段或 `IN` 参数：使用 Wrapper、`@Param` 和 XML 参数绑定，防止 SQL 注入。
- 未建立外键及高频查询条件索引：根据实际查询的 `WHERE`、`ORDER BY` 和关联字段创建并验证索引。
- 批量写入仍在循环中逐条执行：使用批量 Mapper 方法并按限制分批。
- 仅删除主表而遗漏子表：在事务中按明确的业务规则处理关联记录。
