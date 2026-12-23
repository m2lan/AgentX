# ADR 0002：JDBC 持久化与事务化运行状态机

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)

> v0.3 修订：本地默认数据库已改为 SQLite，状态迁移改为带 version 递增的条件更新；异步运行、SSE、幂等和取消见 [ADR 0003](0003-async-runs-and-event-streams.md)。

> v0.10 修订：启动初始化已从可重复执行的 `schema.sql` 替换为由 `agentx_schema_version` 跟踪的版本化迁移，见 [ADR 0010](0010-versioned-schema-migrations.md)。下文关于无版本初始化的描述保留为历史背景。

## 背景

v0.1 把会话、运行和事件放在进程内，只能验证协议。重启即丢，多实例无法共享，状态改动与事件写入也没有原子性保证。下一步需要先让这些核心事实可持续保存，再在之上做异步流式执行。

## 决策

### 1. JDBC 适配器独立于核心

新增 `agentx-persistence-jdbc`。核心的 `SessionRepository`、`RunStore` 保持无 Spring 依赖；JDBC 实现负责 SQL、事务、锁和数据库时间映射。

默认本地连接使用 SQLite 文件数据库，生产部署通过 `AGENTX_DB_URL` / 用户 / 密码切换为 PostgreSQL；H2 只用于内存测试。SQLite/H2 不作为生产存储或崩溃恢复的验证依据。当前实际验证的是 SQLite 的受控关闭重启；PostgreSQL 驱动及可移植 DDL 已包含，但必须补真实实例和故障恢复验收后才可称为生产验证。

### 2. 一个运行聚合，一个事务边界

原来的 `RunRepository` 与 `RunEventStore` 被合并为一个 `RunStore` 端口。状态改变与对应事件不能由应用服务分别写入，否则任一步失败会造成“状态成功但没有完成事件”或重复事件。

`RunStore` 的方法：

- `create`：插入 `QUEUED` run 与 `run.queued` 事件；
- `markRunning`：`QUEUED → RUNNING` 与 `run.started`；
- `appendMessageDelta`：仅允许 `RUNNING` 时追加 `message.delta`；
- `succeed` / `fail`：`RUNNING → SUCCEEDED/FAILED` 与终态事件；
- `findById`、`events`：按 ID 读取及按 sequence 排序读取事件。

每条写方法在 JDBC 适配器内使用 `TransactionTemplate`。v0.3 使用 `UPDATE ... SET version = version + 1 WHERE run_id = ? AND status = expected` 这种带条件更新同时取得行写锁、校验状态，然后读取更新后的 run 并在同一事务内计算 `MAX(sequence)+1` 插入事件。该写法避免 SQLite 不支持的 `SELECT ... FOR UPDATE`。run 不存在时返回 not found，状态不匹配或并发输掉的一方返回 conflict，不追加事件。

### 3. 当前并发与一致性语义

- 并发 `succeed`/`fail` 对同一 run：只允许一个成功，其他请求得到冲突且不写事件。
- 事件主键为 `(run_id, sequence)`，事件按 run 隔离，sequence 单调递增。
- 外键保证 run 属于已存在 session，事件属于已存在 run；删除 run 可级联删除事件。
- `appendMessageDelta` 通过 `UPDATE ... version = version + 1 WHERE status='RUNNING'` 取得行锁，因此终态之后不会再写入新的 delta。
- v0.3 已增加异步 worker、幂等启动、取消和启动时的排队恢复；`RUNNING` 租约/心跳与崩溃恢复仍未实现。

### 4. 存储模型

当前四张表：

- `agentx_session`：主体归属、标题、上下文 JSON、创建/更新时间；
- `agentx_run`：输入、状态、回复、错误、时间，以及完整的租户/用户/Agent 归属；
- `agentx_run_event`：公共事件日志，主键 `(run_id, sequence)`。
- `agentx_run_idempotency`：`(session_id, idempotency_key)` 唯一，指向已创建的 run。

会话和运行仍由 token 解析出的主体校验归属，数据库查询不承担授权职责。表的归属列用于可追溯和未来索引，不替代服务端校验。

### 5. schema 初始化暂不等同于迁移体系

v0.2 使用可重复执行的 `db/agentx-schema.sql` 启动初始化。它可以建出当前 schema，但没有版本、校验和、升级顺序或回滚。真实 PostgreSQL 验收时应引入成熟的数据库迁移工具，再把已有 schema 纳入基线；在此之前不要把自动初始化当作发布安全管理。

## 验证

- 核心状态机单元测试：正常迁移、失败状态、非法终态、重复事件。
- JDBC 适配器测试（H2 内存）：JSON 上下文往返、事件序列、非法转换、并发终结只成功一次、并发幂等启动只创建一个 run、失败保留部分回复。
- 服务重启测试：启动服务 A 写入会话/运行/事件，关闭后用同一文件数据库启动服务 B，仍能按原主体读取。
- 当时 `mvn test`：27 tests，0 failures，0 errors；v0.3 见 ADR 0003。

## 已知限制与下一步

v0.3 已实现异步运行、SSE 历史回放/实时订阅、请求幂等和取消。仍需处理：

1. 每个 delta 一次事务，真实逐 token 输出时写入次数过多。
2. 没有 run 租约/心跳与崩溃恢复，也没有审批/工具调用表、保留策略。
3. 未在真实 PostgreSQL 实例上执行测试，亦未做数据库迁移版本管理。

下一步是运行恢复与吞吐优化，再接入 AgentScope 运行时和连接器。
