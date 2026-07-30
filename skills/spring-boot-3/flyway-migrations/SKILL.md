---
name: flyway-migrations
description: >
  用于创建数据库迁移、模式变更、种子数据或任何会
  修改数据库结构的 SQL。涵盖 Flyway 命名约定、版本管理和安全
  的迁移模式。
---

# Flyway 迁移

## 文件命名约定

```
src/main/resources/db/migration/

V{version}__{description}.sql       ← versioned (run once)
R__{description}.sql                ← repeatable (run when checksum changes)
U{version}__{description}.sql       ← undo (requires Flyway Teams)

Examples:
V1__create_users_table.sql
V2__create_orders_table.sql
V2.1__add_order_status_index.sql
V3__add_customer_email_to_orders.sql
R__create_reporting_views.sql
```

规则：
- 版本号与描述之间使用双下划线 `__`
- 描述中的空格使用下划线 `_`
- 版本号必须连续 —— 绝不要回头补空档
- 任何环境中已经执行过的迁移都不要修改

## 迁移示例

```sql
-- V1__create_users_table.sql
CREATE TABLE users (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email       VARCHAR(255) NOT NULL UNIQUE,
    password    VARCHAR(255) NOT NULL,
    role        VARCHAR(50)  NOT NULL DEFAULT 'USER',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_users_email ON users(email);

-- V2__create_orders_table.sql
CREATE TABLE orders (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id),
    status          VARCHAR(50) NOT NULL DEFAULT 'PENDING',
    total_amount    NUMERIC(12, 2) NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_orders_user_id  ON orders(user_id);
CREATE INDEX idx_orders_status   ON orders(status);
CREATE INDEX idx_orders_created  ON orders(created_at DESC);

-- V3__add_shipping_address_to_orders.sql
-- 添加列 —— 必须始终可空或带默认值（对现有行安全）
ALTER TABLE orders
    ADD COLUMN shipping_address TEXT,
    ADD COLUMN shipped_at TIMESTAMPTZ;
```

## 安全迁移模式

```sql
-- ✅ 安全：添加可空列
ALTER TABLE orders ADD COLUMN notes TEXT;

-- ✅ 安全：添加带默认值的列
ALTER TABLE orders ADD COLUMN priority INT NOT NULL DEFAULT 0;

-- ✅ 安全：使用 CONCURRENTLY 添加索引（Postgres 中不会锁表）
-- ⚠️ 但是：CONCURRENTLY 不能在事务中运行，而 Flyway 默认会把每个
-- migration 包在事务里 → 该迁移会失败。请通过旁路配置文件让这一脚本
-- 退出事务：
--   V4__add_orders_email_index.sql.conf  →  executeInTransaction=false
-- 并将 CONCURRENTLY 语句单独放在自己的迁移文件中。
CREATE INDEX CONCURRENTLY idx_orders_email ON orders(customer_email);

-- ✅ 安全：通过添加 + 回填 + 删除 来重命名（多步骤）
-- 第 1 步（V5）：添加新列
ALTER TABLE orders ADD COLUMN customer_email VARCHAR(255);
-- 第 2 步（V5）：回填
UPDATE orders SET customer_email = (SELECT email FROM users WHERE users.id = orders.user_id);
-- 第 3 步（V5）：数据就位后再添加约束
ALTER TABLE orders ALTER COLUMN customer_email SET NOT NULL;
-- 第 4 步（稍后的 V6，在代码部署后）：删除旧列
ALTER TABLE orders DROP COLUMN user_id;

-- ❌ 危险：直接重命名列（会破坏正在运行的应用）
ALTER TABLE orders RENAME COLUMN user_id TO customer_id;

-- ❌ 危险：在大表上添加没有默认值的 NOT NULL（会锁表）
ALTER TABLE orders ADD COLUMN priority INT NOT NULL; -- will fail on existing rows
```

## application.yml

```yaml
spring:
  flyway:
    enabled: true
    locations: classpath:db/migration
    baseline-on-migrate: true   # 适用于已有数据库
    validate-on-migrate: true
    out-of-order: false         # 强制按顺序执行
```

## 种子数据（仅用于测试 / 开发）

```java
// 种子数据应使用 Spring profile，而不是 Flyway
@Component
@Profile("dev")
@RequiredArgsConstructor
public class DevDataSeeder implements ApplicationRunner {
    private final UserRepository userRepository;

    @Override
    public void run(ApplicationArguments args) {
        if (userRepository.count() == 0) {
            userRepository.save(User.createAdmin("admin@dev.local", "password123"));
        }
    }
}
```

## 团队工作流：并发迁移
- 多个开发者同时创建迁移会导致版本冲突
- 解决方案：使用共享记录（Slack 频道、wiki 页面）或基于时间戳的版本号（`V20260414_1__`）
- 如果两个迁移使用了相同版本号，其中一位开发者必须提升自己的版本
- 提交前运行 `flyway info` 检查版本空档或重复
- 在 CI/CD 中：将 `flyway validate` 作为预部署步骤，以尽早发现冲突
- 生产环境绝不要设置 `out-of-order: true` —— 它会掩盖迁移顺序问题

## 常见陷阱
- Agent 将文件命名为 `V1_create_users.sql`（单下划线）—— 必须使用双下划线 `__`
- Agent 修改已有迁移文件 —— 任何已执行过的迁移都不要改
- Agent 添加没有默认值的 `NOT NULL` 列 —— 应使用可空列或提供默认值
- Agent 直接重命名列 —— 应跨多个部署采用添加 / 回填 / 删除的多步骤方案
- Agent 在 Flyway 迁移中塞种子数据 —— 应改用 `@Profile("dev")` 的 seeders
- Agent 在普通迁移中使用 `CREATE INDEX CONCURRENTLY` —— 会因 Flyway 事务而失败；需要单独文件和 `.sql.conf` 旁路配置中的 `executeInTransaction=false`
- Agent 忽略索引 —— 外键和用于 WHERE/ORDER BY 的列都应建立索引
- Agent 迁移第一步就是 `DROP TABLE` 或 `DROP COLUMN` —— 应先添加新列，部署代码，再在后续迁移中删除旧列
