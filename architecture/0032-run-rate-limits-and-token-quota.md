# ADR 0032：运行限流与 token 配额

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0009](0009-model-usage-and-token-budget.md)、[ADR 0010](0010-versioned-schema-migrations.md)

## 背景

v0.9 的 token budget 只约束单个 run 在 `model.usage` 事件写入后的累计 `totalTokens`，不限制当前主体能创建多少 run，也不限制同一主体跨 run 的累计消耗。`model.usage` 事件忠实记录 provider 报告的数值，但没有价格表或汇总；因此“成本”在 v0.30 仍不能做成账单，能先做的是**主体维度的固定窗口限流**和**token 用量配额**。这两者必须是跨实例正确的计数器，并且不能信任请求体/模型参数提供的 tenant、用户或配额 key。

## 决策

### 1. 主体范围与配置

配额/限流只按服务端解析的 principal 的 tenant/workspace/agent/externalUserId 计数。配置是全局的，默认全部关闭：

```yaml
agentx:
  limits:
    run-starts:
      max: 0              # 0 关闭
      window-seconds: 60
    tokens:
      max: 0              # 0 关闭
      window-hours: 24
```

对应环境变量为 `AGENTX_LIMITS_RUN_STARTS_MAX`、`AGENTX_LIMITS_RUN_STARTS_WINDOW_SECONDS`、`AGENTX_LIMITS_TOKENS_MAX`、`AGENTX_LIMITS_TOKENS_WINDOW_HOURS`。`RunLimitPolicy` 在 core 中校验：最大值不得为负，窗口必须为正且至少 1 毫秒。窗口是**按 Unix epoch 毫秒对齐的固定窗口**：`floor(nowMillis / windowMillis) * windowMillis`，不是从第一次请求起算，也不是滑动窗口。不同窗口长度对应不同的 `window_start` 行；旧行不自动清理，本版本不新增清理任务。

### 2. 进入 run 之前的检查

`RunService.start` 的顺序：

1. 校验消息、规范化幂等键，并 `sessions.requireOwned` 校验 session 归属。
2. 如果带 `Idempotency-Key` 且已有同 session 的 run，先返回原 run（`created=false`、HTTP 200）；消息不同仍然 `409`。这一步新增的 `RunStore.findByIdempotencyKey` 只是读，不创建 run。并发同键竞态仍由 `RunStore.create` 的既有唯一约束兜底。
3. 调用 `RunQuotaService.checkRunStart(principal)`：先读当前 token 窗口，`used >= max` 直接 `429 too_many_requests` / `Run token quota exceeded`；通过后尝试原子消耗一次 run-start 计数，窗口满则 `429 too_many_requests` / `Run rate limit exceeded`。被 token quota 拒绝的请求不会消耗 run-start 计数。
4. 以上通过才构造并 `RunStore.create` run。被拒绝的请求不创建 run，不产生事件。`message`/session/幂等键校验发生在配额检查之前，因此非法请求不消耗额度。

run-start 计数按尝试计入：通过 token 检查后、窗口内计数小于 max 的请求会 `used_count + 1`；达到 max 后下一次请求返回 429。极端并发下同幂等键的两个请求都可能在对方提交前通过幂等键预查，最多多消耗一次 start 计数，但 `RunStore.create` 仍只会返回同一个 run，不会重复创建。

`PlatformException.Code.TOO_MANY_REQUESTS` 是新的公共错误码，`ApiExceptionHandler` 映射为 HTTP 429，错误体仍是 `{code,message}`，消息只有两个固定文案，不包含内部计数、窗口或配置。

### 3. token 用量配额

- 每次 `ModelUsage` 输出仍先经 `RunStore.appendModelUsage` 按既有租约/事务写入 `model.usage` 事件（只含 provider 报告数值与调用标识）。写入成功后 `RunService` 以该 run 的 `QuotaScope`（来自 run 的持久化 tenant/workspace/agent/externalUserId）调用 `RunQuotaService.recordTokens(scope, usage.totalTokens())`，把数值加到当前 `tokens.window-hours` 窗口。
- 累计值严格**大于** max 时，`RunService` 以固定错误 `Run token quota exceeded` 失败当前 run（与单 run `Run token budget exceeded` 相同的 catch/fail 时机），保留已记录的 usage 事件与当前部分回复。等于 max 仍允许；下一次 run 起始检查用 `>= max` 拒绝，因此一次模型调用可能把累计值推过上限后立即停止后续模型调用。
- 这里的 token 只来自 provider 的 `model.usage.totalTokens`，不做字符到 token 估算，不把 prompt、工具参数/结果、回复或 SDK 对象写入配额表。配额是**事后**用量控制：已经发生的模型调用/费用不会因随后的失败被撤销，平台也没有价格、货币或账单字段。
- 起始检查不是原子预留。多个已经开始的 run 可以并发消耗同一主体额度；它们按各自 usage 事件先后被 `recordTokens` 累加，超过 max 的后续 run 各自失败。只有 run-start 计数通过条件 UPDATE/INSERT 原子化，不会为 token 预留额度。

### 4. 持久化与并发

新增 V6 迁移 `V6__run_quota_windows.sql`（`JdbcSchemaMigrator` 登记为版本 6、`CURRENT_VERSION=6`），表：

```sql
CREATE TABLE agentx_quota_window (
    tenant_id VARCHAR(128) NOT NULL,
    workspace_id VARCHAR(128) NOT NULL,
    agent_id VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(128) NOT NULL,
    kind VARCHAR(32) NOT NULL,          -- run-start | tokens
    window_start BIGINT NOT NULL,
    used_count BIGINT NOT NULL,         -- CHECK >= 0
    PRIMARY KEY (tenant_id, workspace_id, agent_id, external_user_id, kind, window_start)
);
```

- `QuotaStore` 是 core 端口，`RunQuotaService` 负责固定窗口对齐与限制语义。`JdbcQuotaStore` 的每个操作都是先条件 UPDATE（run-start 带 `used_count < max`），0 行时 INSERT，遇到唯一键冲突再条件 UPDATE 重试；token 累加同理但没有 max 条件。没有依赖特定数据库的 upsert、JSON 函数或 `SELECT ... FOR UPDATE`，因此 SQLite、H2 PostgreSQL 模式和 PostgreSQL 使用相同 SQL。并发下每个窗口行由数据库原子更新/唯一约束串行化。
- `InMemoryQuotaStore` 只用于 core 测试和开发；生产由 `PlatformConfiguration` 的 `JdbcQuotaStore` Bean 提供。表行按主体和 epoch 窗口保存；配置变化或禁用后的旧行保留。
- 配额逻辑全部在 core 服务/端口，Controller 不计算；`ApiExceptionHandler` 只把新增错误码映射为 429。没有新增 HTTP 路由、事件类型、公共事件字段或 RunView 字段。

## 非目标与限制

- 不实现成本价格表、货币换算、供应商账单对账、每租户/每用户差异化配额、配额查询/重置 API、告警、配额后台任务或自动清理旧窗口。
- 不做调用前的 token 预估/预留；调用后用量检查不能撤销已经发生的 provider 费用。缺失 usage 的调用不会计入配额（与 usage 事件的既有边界一致）。
- 不做滑动窗口、令牌桶、按模型/工具/连接器或 API 端点的细粒度限流；只有每个主体两个固定窗口（run 起始次数、token 合计）。
- 不限制读取/事件/审批等 HTTP API 的请求频率；只限制创建 run。审批等待期间 release worker 槽位（v0.29）与配额互不影响。
- 极限并发下同幂等键的预查竞态最多多计一次 run-start（不创建第二个 run）；这是避免用额外唯一索引/预留表换取便利的取舍。
- 未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）；V6 的 H2/SQLite 迁移、H2 并发计数测试和完整 Spring 集成测试已覆盖。迁移只追加，未修改 V1–V5。

## 验证

- `RunQuotaServiceTest`（新增 3 个）：关闭策略不计数；run-start 按主体/对齐窗口/次数，429 固定文案，新窗口重置；token 窗口累加、起始检查 `>=`、usage 累加严格 `>` 标记失败及零/负值不计数、其他主体和新窗口隔离。
- `RunServiceTest` 新增 2 个：new start 受 run-start 限流但同幂等键重放返回原 run 不消耗；第二个 usage 事件推过配额后 run 以 `Run token quota exceeded` 失败、保留两条 usage 事件和部分回复，随后该主体新 start 返回 429。
- `JdbcQuotaStoreTest`（新增 2 个）：8 线程并发 run-start 恰好 5 个成功（max=5）、窗口/主体隔离；并发 token 累加无丢失更新。
- `SchemaMigrationTest` 增加 1 个并扩展全新库断言：V6 建 `agentx_quota_window`，模拟 v0.29（schema 版本 5）库升级后表存在、版本为 6。
- `RunLimitApiTest`（新增 2 个，真实 Spring Boot HTTP + 自定义测试 runtime + 后台 worker）：HTTP 层 run-start 第 11 次返回 429/`too_many_requests`/`Run rate limit exceeded`，幂等重放仍 200；非法消息仍 400；跨用户/租户隔离。token 配额下第三个 run 因累计超限以 `Run token quota exceeded` 失败且保留 usage 事件，下一次 start 429；其他主体不受影响。
- 全量 `mvn test`：**229 个测试，225 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收用例被跳过）；基线 v0.29 为 219 个测试。schema 版本升为 6。
