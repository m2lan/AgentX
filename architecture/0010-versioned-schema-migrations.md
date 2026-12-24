# ADR 0010：版本化数据库迁移

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0002](0002-persistence-and-run-state.md)

> v0.11 补充：新增 V4 写工具审批表，当前 schema 版本为 4；见 [ADR 0011](0011-write-tool-approvals.md)。下文关于版本 3/迁移清单的描述保留为 v0.10 时点。

## 背景

v0.2 到 v0.9 使用一份可重复执行的 `agentx-schema.sql` 初始化结构。`CREATE TABLE IF NOT EXISTS` 无法给已有表补列；从 v0.4 的租约列、v0.6 的 `data_json` 开始，旧本地数据库启动就会失败，之前只能提示用户重建数据库。生产 PostgreSQL 不能接受这种升级方式。

## 决策

### 1. schema 版本与业务版本分离

当前 schema 版本为 **3**，与应用版本无关。迁移脚本位于 `agentx-persistence-jdbc/src/main/resources/db/migration/`：

```text
V1__durable_async_runs.sql      v0.3 持久化与异步运行基线
V2__run_leases.sql              v0.4 增加 lease_owner / lease_expires_at / attempts / lease index
V3__structured_event_data.sql   v0.6 增加 agentx_run_event.data_json
```

新库从版本 0 按顺序执行 V1 → V2 → V3。之后任何结构变更必须追加下一个编号并登记到 `JdbcSchemaMigrator`；已发布迁移文件不可编辑或重排。旧 `agentx-schema.sql` 和 `spring.sql.init` 初始化已移除。

### 2. 用版本表与启动迁移替代重复初始化

`JdbcSchemaMigrator` 在 Spring 启动期、`SessionRepository`/`RunStore` 被使用前执行。它创建：

```text
agentx_schema_version
  id=1, version, updated_at, locked_by, locked_until
```

如果已有版本行，应用只执行高于当前版本的脚本；版本大于当前应用支持值或小于 0 时启动失败。第一次升级后行为幂等，重启不会重复 DDL。

迁移在服务启动过程中同步执行，不依赖 Flyway 等额外库。每个脚本及其版本递增通过现有的 `TransactionTemplate` 在同一事务中提交；SQLite/PostgreSQL 的事务性 DDL 可回滚。测试用 H2 只验证语句与升级结果，不作为跨数据库崩溃恢复保证。

### 3. 旧库通过列结构检测接管基线与版本

已有数据库没有 `agentx_schema_version` 时，迁移器读取 JDBC metadata 并按 v0.3 之后只有加法变更的事实判断：

| 旧 schema | 识别条件 | 接管版本 | 行动 |
|---|---|---:|---|
| 全新库 | 四个 core 表都不存在 | 0 | 执行全部 V1–V3 |
| v0.3 | 有 idempotency 表与 run.version，且没有 lease 列 | 1 | 执行 V2、V3 |
| v0.4/v0.5 | 有 lease_owner/lease_expires_at/attempts，且没有 event.data_json | 2 | 执行 V3 |
| v0.6–v0.9 | 有 data_json | 3 | 仅记录版本 |

缺少整组核心表、lease 列不一致或出现未知组合时拒绝启动。v0.2 及更早的 timestamp schema 没有 `version`/幂等表结构，不尝试猜测转换：给出“older than v0.3”错误并要求导出、迁移或重建；v0.1 只有内存存储。绝不静默丢数据。

### 4. 多实例启动用条件更新租约串行化

版本行的 `locked_by/locked_until` 是迁移锁。获取锁使用一条条件 UPDATE：

```sql
UPDATE agentx_schema_version
SET locked_by = ?, locked_until = ?
WHERE id = 1 AND (locked_by IS NULL OR locked_until <= ?)
```

取得更新者执行遗漏迁移；其他实例最多等待 30 秒，期间若版本达到当前值就直接返回；进程崩溃留下的锁在过期后可被接管。每次执行迁移前延展锁租约，完成或异常时在 finally 释放；版本递增的 UPDATE 同时校验 lock owner。锁时间使用应用 Clock，因此多实例仍应做时钟同步。

### 5. 发布纪律

- 发布新 schema 变更前先备份数据库；当前没有 down 迁移、自动备份或回滚命令。
- 迁移是同步、面向启动的加法变更；不做在线 schema 变更、零停机切换或数据回填的专用框架。
- 不维护脚本 checksum；修改已应用脚本不会被检测，因此通过代码审查与只追加规则约束。
- 服务器启动在迁移失败时 fail-fast；不会以半升级结构继续接流量。

## 验证

- 新增 `SchemaMigrationTest` 8 个测试：
  1. 全新 H2 库得到 schema 3，重复 migrate 幂等；
  2. v0.3 H2 结构有 session/run/event/idempotency 数据，升级后保留回复、事件并新增 lease/data_json 列；
  3. v0.4/v0.5 结构只执行 V3；
  4. 当前 schema 无版本表时只接管并记录 3；
  5. 只有三个旧表、无 version/idempotency 的 schema 被明确拒绝；
  6. 数据库版本高于当前应用时启动失败；
  7. `locked_until=0` 的崩溃迁移锁可被接管并清理；
  8. 真实 SQLite v0.3 文件原地升级、客户端重新打开后数据仍在。
- 全量 **87 tests / 0 failures / 0 errors**；现有 Spring 测试表明启动时 `JdbcSchemaMigrator` 在数据访问前工作，SQLite 重启测试继续通过。
- **PostgreSQL 仍未在真实实例验证**；迁移 SQL 使用 H2（PostgreSQL 模式）、SQLite 与 PostgreSQL 共同支持的语法，但不能替代实库验收。

## 已知限制

1. 不提供 down/rollback、checksum、脚本签名、自动备份、数据转换 DSL 或数据回填编排；回滚依赖发布前备份。
2. v0.2 及更早的 timestamp schema 不自动转换；需要人工导出和重建（旧 H2 文件路径受历史只读问题影响）。
3. 版本表创建和初始版本行插入没有外部迁移锁保护；多副本在同一瞬间首次初始化极少数竞态仍依赖数据库 DDL 约束。取得行锁后的迁移已串行化，但未在真实 PostgreSQL 上压测并发启动。
4. 同步启动迁移会延长启动时间并可能阻塞业务；没有在线 DDL 或蓝绿切换。
5. 锁租约与锁等待依赖应用时钟和 30 秒常量；时钟漂移或多实例长时间 DDL 可能需要调整。
6. ~~只有 H2/SQLite 的迁移测试~~（已在 v0.12 于 PostgreSQL 16 实库验收，见下）。

## 补充：PostgreSQL 16 实库验收（v0.12，2026-12-24）

在真实 `postgres:16-alpine`（16.16）容器中验证了全新 V1→V4 建库、v0.3（仅 V1）库原地升级到 V4 且数据保留、重复启动幂等，以及 4 线程在**空库上同时调用 `migrate()`**。实测发现并修复了 H2 未暴露的问题：

- PostgreSQL 的 `CREATE TABLE IF NOT EXISTS` 在多连接并发执行时并非原子：落败方会收到 `DuplicateKeyException`（`pg_type_typname_nsp_index` 唯一约束冲突）。`ensureVersionTable()` 现在捕获该异常并轮询确认 `agentx_schema_version` 可读后继续；之后的 V1–V4 仍只在条件 UPDATE 取得的版本行迁移锁内串行执行。
- 4 个并发迁移器在空库上全部成功返回版本 4，`agentx_schema_version` 保持单行，`locked_by` 全部释放。

同时 `PostgresServerApiAcceptanceTest` 用真实 HikariCP + PostgreSQL 驱动 + 后台 worker 跑通了完整 HTTP 流程。复现方式：`./scripts/verify-postgres.ps1`。schema 版本仍为 4（本轮无表结构变更）。
