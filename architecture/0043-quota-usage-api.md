# ADR 0043：配额使用查询 API

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0032](0032-run-rate-limits-and-token-quota.md)、[ADR 0037](0037-cost-quota.md)

## 背景

v0.30/v0.36 的 run-start、token 与成本配额有执行与失败语义，但管理员和宿主只能从 429 或 run 失败中猜到限额已耗尽，无法主动查看当前窗口使用量。增加只读的当前主体配额快照，用于监控、埋点与问题定位；不引入重置或跨主体管理能力。

## 决策

- 新 `QuotaStore.runStartsUsed(QuotaScope, windowStart)` 读取已消耗的 run-start 计数；`InMemoryQuotaStore` 从同一计数器 map 读取，`JdbcQuotaStore` 复用 `agentx_quota_window` 的 `kind='run-start'` 行（与 `tokensUsed` 共用 helper）。只读，不执行 UPDATE/INSERT。
- `RunQuotaService.currentUsage(Principal)` 使用与 `checkRunStart`/`recordTokens`/`recordCost` 相同的 epoch 对齐窗口；返回 core `RunLimitUsage`，包含每个限额的 `limit`、`used`、`windowStart`、`windowEnd`，成本额外包含 `currency`。`limit=0` 表示关闭；仍显示窗口和已用值。读取不消费 run-start 计数，也不改变 token/成本窗口。
- 新增 `GET /v1/limits/current`（`RunLimitUsageController`）：任意有效 embed bearer token 可访问，主体只来自认证 token，不需要 `auditor`/`approver` 角色。HTTP 视图 `RunLimitUsageView` 的 JSON 为 `{runStarts:{limit,used,windowStart,windowEnd}, tokens:{...}, cost:{currency,limit,used,windowStart,windowEnd}}`。只返回自己的数值，不返回 tenant/workspace/user/agent ID、token、密钥或其他主体数据。
- 不新增数据库表、迁移、事件、公共响应字段以外的事件语义、重置/管理路由或缓存；查询总是读持久 counter（或测试内存实现）。窗口边界是 `[windowStart, windowEnd)`；读取瞬间的 used 可能因并发 run 的用量写入而变化，不提供一致性快照保证。

## 测试

- core `RunQuotaServiceTest`：`currentUsage` 显示 run-start/token/成本三组 window 与 used、cost currency，读取无副作用、下一对齐窗口归零、其他主体为 0。
- JDBC `JdbcQuotaStoreTest`：`runStartsUsed` 初始 0、消费后 1/2、失败尝试不增加、其他主体与新窗口隔离（H2 与 PostgreSQL 实库全套均跑过）。
- server `RunLimitApiTest`：真实 Spring HTTP + H2 + custom runtime 验证未认证 401、读取 0/1 不消耗 start、limit/used、1h run-start 与 24h token/cost 窗口、cost currency，以及另一用户的 used 为 0。
- v0.43 全量 `mvn test`：**264 个测试，260 通过 / 0 failures / 0 errors / 4 skipped**（默认无 PostgreSQL）；Docker PostgreSQL 16 实库：**264 个测试，264 通过 / 0 failures / 0 errors / 0 skipped**。

## 非目标

- 不提供重置计数、跨主体查询、历史窗口查询、时间序列、告警、配额变更 API、审计事件、计费账单或供应商对账。
- 不修改 v0.30/v0.36 的 429 逻辑、固定窗口对齐、配额持久化或成本估算语义。
