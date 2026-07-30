---
name: spring-batch
description: >
  用于构建批处理作业、ETL 流水线、定时导入/导出，或任何基于 chunk 的
  Spring Batch 批量处理。涵盖 Spring Batch 5 / Boot 3 的 builder API、可重启性
  和幂等作业参数、reader/writer 的线程安全、故障容错以及 chunk 事务
  边界。
---

# Spring Batch

Spring Boot 3.x 自带 **Spring Batch 5**。与 4.x 相比，API 变化很大 —— 网上大多数
示例都是错的。最容易导致 Agent 生成代码出错的两条规则：

1. **不要添加 `@EnableBatchProcessing`。** Boot 会自动配置 `JobRepository`、
   `JobLauncher` 和事务管理器。添加 `@EnableBatchProcessing` 会**禁用**这套
   自动配置，导致所有已注入的 Bean 丢失。
2. **`JobBuilderFactory` 和 `StepBuilderFactory` 已经移除。** 构建 job 和 step 时使用
   `new JobBuilder(name, jobRepository)` / `new StepBuilder(name, jobRepository)`，
   注入 Boot 已创建Good的 `JobRepository` 和 `PlatformTransactionManager`。

## Job 与 Step（Spring Batch 5 API）

```java
@Configuration
@RequiredArgsConstructor
public class OrderExportJobConfig {

    @Bean
    public Job orderExportJob(JobRepository jobRepository, Step exportStep) {
        return new JobBuilder("orderExportJob", jobRepository)
            .incrementer(new RunIdIncrementer()) // 允许同一作业重新运行；见“幂等性”
            .start(exportStep)
            .build();
    }

    @Bean
    public Step exportStep(JobRepository jobRepository,
                           PlatformTransactionManager txManager, // Boot 提供的，直接注入 —— 不要自己 new
                           ItemReader<Order> reader,
                           ItemProcessor<Order, OrderRow> processor,
                           ItemWriter<OrderRow> writer) {
        return new StepBuilder("exportStep", jobRepository)
            .<Order, OrderRow>chunk(500, txManager) // chunk 大小就是提交间隔，也是一条事务边界
            .reader(reader)
            .processor(processor)
            .writer(writer)
            .faultTolerant()
            .skip(FlatFileParseException.class)
            .skipLimit(50)
            .build();
    }
}
```

`chunk(500, txManager)` 的含义是：读取 500 条数据，逐条处理，把这 500 条交给 writer，
**提交一次事务**，然后重复。chunk 既是重启单位，也是回滚单位。

## 幂等性与可重启性 —— 最重要的运维陷阱

`JobInstance` 由其 **标识性** `JobParameters` 定义。用相同的标识性参数两次启动同一作业，
你会得到：

```
JobInstanceAlreadyCompleteException: A job instance already exists and is complete
```

这是设计如此 —— Batch 拒绝重新执行已完成的工作。处理方式有两种：

```java
// 方案 A —— 在作业上使用 RunIdIncrementer（见上文）+ JobLauncherApplicationRunner 每次启动时递增 run.id。
// 方案 B —— 启动时自己添加一个唯一的标识性参数：
JobParameters params = new JobParametersBuilder()
    .addString("status", "COMPLETED")              // 标识性参数 —— 参与实例键
    .addLong("run.id", System.currentTimeMillis()) // 标识性且唯一 —— 让每次运行都变成新实例
    .toJobParameters();
```

当参数只是元数据、不会影响实例身份时（例如记录用但不作为键的 request id），
可用 `false` 标记为 **非标识性**：

```java
.addString("requestId", requestId, false) // 非标识性 —— 不会计入实例键
```

相反，**失败** 的作业在用 **相同** 参数重新启动时会被 *恢复* —— 它会跳过已完成的 step，
并从最后一次提交的 chunk 处重启失败的 step。这正是元数据表的意义。如果你希望失败后可恢复，
不要总是传入唯一参数把它破坏掉。

## ItemReader —— 排序键与线程安全

```java
@Bean
@StepScope // 必需：在 step 执行时才绑定 jobParameters，而不是在上下文启动时
public JpaPagingItemReader<Order> orderReader(
        EntityManagerFactory emf,
        @Value("#{jobParameters['status']}") String status) {
    return new JpaPagingItemReaderBuilder<Order>()
        .name("orderReader")
        .entityManagerFactory(emf)
        .queryString("SELECT o FROM Order o WHERE o.status = :status ORDER BY o.id") // 必须有 ORDER BY
        .parameterValues(Map.of("status", OrderStatus.valueOf(status)))
        .pageSize(500) // keep pageSize == chunk size
        .build();
}
```

- **分页 reader 必须在唯一列上使用确定性的 `ORDER BY`。** 否则数据库会跨页返回任意顺序
  的行 → 行会被**跳过或重复处理**。这属于静默数据损坏，而不是报错。
- **`JdbcCursorItemReader` 不是线程安全的。** `JdbcPagingItemReader` / `JpaPagingItemReader`
  可以用于多线程 step。若多线程 step 中使用非线程安全 reader，请用 `SynchronizedItemStreamReader`
  包装。
- **不要在同一个作业里修改你用来分页的列。** 如果 writer 在 reader 仍按 `WHERE status = 'PENDING' ORDER BY id`
  分页时把 `status` 从 `PENDING` 改成 `DONE`，结果集会在你眼前移动，导致分页丢失。应读入稳定快照、
  按不可变 `id` 分页，或使用 cursor reader。

## ItemProcessor —— 返回 null 即过滤

```java
@Component
public class OrderProcessor implements ItemProcessor<Order, OrderRow> {
    @Override
    public OrderRow process(Order order) {
        if (order.getTotal().isZero()) {
            return null; // ⚠️ null = 过滤该条数据；它不会被写入，也不是错误
        }
        return OrderRow.from(order);
    }
}
```

返回 `null` 会把该条数据从 chunk 中静默丢弃。这是特性（过滤），但如果你本来以为它会透传，
那就很危险。

## ItemWriter —— Spring Batch 5 签名变化

在 5.x 中，writer 接收的是 `Chunk<? extends T>`，**不是** `List<? extends T>`：

```java
@Override
public void write(Chunk<? extends OrderRow> chunk) { // 4.x 中是 List<? extends T>
    repository.saveAll(chunk.getItems());
}
```

对于 SQL 写入，优先使用批量 JDBC writer，而不是逐行保存 —— 它只会使用一次 `addBatch()`：

```java
@Bean
public JdbcBatchItemWriter<OrderRow> orderWriter(DataSource dataSource) {
    return new JdbcBatchItemWriterBuilder<OrderRow>()
        .dataSource(dataSource)
        .sql("INSERT INTO order_export (id, total) VALUES (:id, :total)")
        .beanMapped()
        .build();
}
```

writer 运行在 **chunk 事务内部**。绝不要在 writer 里发邮件、发布到 Kafka 或调用 Webhook —— 如果
chunk 回滚，你已经把它发出去了。应把副作用绑定到作业完成事件上（见 [[transactional-patterns]]
以及下面的监听器）。

## 启动作业

Boot 默认会在启动时运行每个 `Job` Bean。对于定时或按需作业，**要关闭它**
并显式启动：

```yaml
spring:
  batch:
    job:
      enabled: false           # 不要在应用启动时运行作业；改为由我们手动触发
    jdbc:
      initialize-schema: never # 生产环境中的 BATCH_* 表交由 Flyway 管理（见下文）
```

```java
@Component
@RequiredArgsConstructor
public class OrderExportScheduler {

    private final JobLauncher jobLauncher;
    private final Job orderExportJob;

    @Scheduled(cron = "0 0 2 * * *")
    public void runNightly() throws JobExecutionException {
        JobParameters params = new JobParametersBuilder()
            .addString("status", "COMPLETED")
            .addLong("run.id", System.currentTimeMillis())
            .toJobParameters();
        jobLauncher.run(orderExportJob, params);
    }
}
```

默认的 `JobLauncher` 是**同步**的（`SyncTaskExecutor`）—— `jobLauncher.run(...)` 会阻塞
`@Scheduled` 线程，直到整个作业结束。若要 fire-and-forget，可为 launcher 配置异步
`TaskExecutor`，或者只在你接受阻塞的情况下从请求线程触发。

## 生产环境中的元数据表结构

Spring Batch 需要 `BATCH_JOB_INSTANCE`、`BATCH_JOB_EXECUTION`、`BATCH_STEP_EXECUTION` 等表。
`initialize-schema: always` 适合开发 / 嵌入式数据库，但**不要让 Batch 在启动时为生产数据库执行 DDL**。
请设置 `initialize-schema: never`，并通过带版本号的 [[flyway-migrations]] migration 发布 schema
（权威 DDL 位于 `spring-batch-core` 中的 `org/springframework/batch/core/schema-*.sql`）。

## 监听器 —— 必须在作业完成后运行的工作，而不是每个 chunk 都运行

```java
@Bean
public Job orderExportJob(JobRepository jobRepository, Step exportStep) {
    return new JobBuilder("orderExportJob", jobRepository)
        .incrementer(new RunIdIncrementer())
        .listener(new JobExecutionListener() {
            @Override public void afterJob(JobExecution exec) {
                if (exec.getStatus() == BatchStatus.COMPLETED) {
                    notifier.notifyExportReady(exec.getJobParameters()); // 安全：所有 chunk 都已提交
                }
            }
        })
        .start(exportStep)
        .build();
}
```

## 不需要时别用 Batch

Spring Batch 的复杂性（元数据表、重启、分 chunk）是为了**大规模、可重启、可审计的批量作业**
才值得付出。对于一次性的异步小任务，`@Async` 或 `@Scheduled` 循环更轻量。
对于需要重试的持久后台作业，作业队列更合适。按规模选择工具。

## 常见陷阱
- Agent 添加了 `@EnableBatchProcessing` —— 在 Boot 3 中它会**禁用**自动配置；应移除，只需注入 `JobRepository`
- Agent 使用 `JobBuilderFactory` / `StepBuilderFactory` —— 在 Batch 5 中已移除；应使用 `new JobBuilder(name, repo)` / `new StepBuilder(name, repo)`
- Agent 调用 `.chunk(500)` 却没有事务管理器 —— Batch 5 要求 `.chunk(500, txManager)`
- Agent 编写 `write(List<? extends T> items)` —— Batch 5 的签名是 `write(Chunk<? extends T> chunk)`
- Agent 用相同参数重跑作业并遇到 `JobInstanceAlreadyCompleteException` —— 添加 `RunIdIncrementer` 或唯一标识参数
- Agent 在应支持失败后恢复的作业中，每次运行都加唯一参数 —— 会破坏可重启性；只有在你想要新实例时才添加
- Agent 编写没有 `ORDER BY`（或非唯一 `ORDER BY`）的分页 reader 查询 —— 会静默跳过/重复行；应按唯一列排序
- Agent 在多线程 step 中使用 `JdbcCursorItemReader` —— 它不是线程安全的；请使用 paging reader 或 `SynchronizedItemStreamReader`
- Agent 按 writer 在同一作业中会修改的列分页 —— 结果集会漂移；请按不可变 id 分页
- Agent 在 processor 中返回 `null` 却以为会透传 —— `null` 代表过滤（丢弃）该条数据
- Agent 从 `ItemWriter` 发送邮件 / 发布事件 —— 它运行在 chunk 事务内；应放到 `afterJob` 监听器里
- Agent 读取 `jobParameters` 的 reader 忘了加 `@StepScope` —— `@Value("#{jobParameters[...]}")` 只有在 step scope 中才会绑定
- Agent 让 Web 应用在启动时自动跑作业 —— 设置 `spring.batch.job.enabled=false` 并显式启动
- Agent 让 `initialize-schema: always` 为生产库执行 DDL —— 生产环境应使用 `never` + Flyway migration 管理 `BATCH_*` 表
