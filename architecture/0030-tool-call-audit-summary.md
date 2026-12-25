# ADR 0030：工具调用审计聚合

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0020](0020-tool-call-audit-api.md)、[ADR 0022](0022-audit-query-filters-and-cursor.md)、[ADR 0023](0023-audit-metadata-export.md)

## 背景

v0.18–v0.22 提供了按 tenant/workspace/agent 作用域读取工具调用生命周期事件的审计列表、过滤、keyset 分页和 CSV/JSON Lines 有界导出。运营人员经常只想回答“这段时间各工具分别调用了多少次、成功和失败各多少”，却必须导出或翻完整页事件后自行聚合。公共边界里一直把“聚合统计”列为未实现；v0.28 补上这个只读视图，同时不扩大任何审计数据字段。

本 ADR 只解除 ADR 0022/0023 中“不提供聚合统计”这一条非目标；它们的排序、逐条字段、导出与保留期等其余边界保持不变。

## 决策

### 1. 一个新的只读端点

`GET /v1/audit/tool-calls/summary` 与列表、导出使用相同的 embed bearer token、`auditor` 角色要求（否则 `403 forbidden`）和 token 作用域（tenant/workspace/agent）；审计者仍可看到作用域内所有用户的 run，不需要也不能通过参数改变 owner 范围。

过滤参数沿用列表的精确匹配规则：`runId`（1–80）、`externalUserId`（1–128）、`toolName`（1–128）、`eventType`（只允许 `tool.call.started`、`tool.call.completed`、`tool.call.failed`）、`from` / `to`（带 offset 的 ISO-8601，按持久化毫秒时间比较）。任何过滤都只能在 token 作用域内进一步收窄。

与列表/导出不同，`from` 和 `to` 对聚合**必填**：缺失、非法、`from > to` 或窗口超过 31 天都返回 `400 invalid_request`。`from` 含、`to` 不含；`from == to` 是合法空窗口。这是对扫描量的边界，不是授权边界：作用域仍只来自已验证 token，聚合不能因为时间窗或 `runId` 等参数放宽作用域。31 天常量是 `ToolCallAuditService.MAX_SUMMARY_WINDOW`。

### 2. 计数的语义与公开视图

只统计三个工具生命周期事件，响应只包含：

```json
{
  "totalEvents": 7,
  "startedEvents": 3,
  "completedEvents": 3,
  "failedEvents": 1,
  "tools": [
    {"toolName":"lookup_customer","totalEvents":5,"startedEvents":2,"completedEvents":2,"failedEvents":1},
    {"toolName":"create_note","totalEvents":2,"startedEvents":1,"completedEvents":1,"failedEvents":0}
  ]
}
```

- `totalEvents = startedEvents + completedEvents + failedEvents`；`tools[].*` 使用同样字段和语义。`tools[]` 只包含匹配事件中出现过的工具，先按 `totalEvents` 降序、同数再按 `toolName` 升序，输出确定且与数据库返回顺序无关。
- `eventType` 过滤发生在计数之前，例如只查 `tool.call.failed` 时 started/completed 为 0。工具名缺失或空白的既有事件归入 `unknown-tool`，与列表适配器使用的回退值一致。
- 窗口内所有匹配事件都计入，**不截断、不抽样、不分页**；没有 `limit`、`cursor` 或新增响应头。`tools[]` 的 distinct 工具名数量由实际数据决定，计数用 `long`。
- 响应**不包含**事件行、`runId`、`externalUserId`、`toolCallId`、`sequence`、`occurredAt`、参数、结果、错误文案、模型文本或审批细节，因此没有在列表视图之外新增可导出的逐条字段或 PII。聚合是只读的，不产生事件。
- 没有新表、列或迁移，schema 版本仍为 5；也没有新的事件类型或字段。

### 3. 实现

- `agentx-protocol`：新增公共记录 `ToolCallAuditSummaryView`、`ToolCallAuditToolSummaryView`。
- `agentx-core`：新增 `ToolCallAuditSummaryQuery`（过滤条件，无 cursor/limit）、`ToolCallAuditSummary`、`ToolCallAuditToolSummary` 和计数器 `ToolCallAuditSummaryAccumulator`。`ToolCallAuditService.summary` 先做与列表相同的 auditor 角色、过滤值和毫秒范围校验，再要求必填时间窗并检查 31 天上限，最后才调用带 token 作用域的 `AuditStore.summarizeToolCalls`。与列表/导出共用的过滤校验被提取为 `validateFilter`，避免多条路径的校验漂移。
- `AuditStore.summarizeToolCalls` 是带默认实现的新读方法：默认按 500 条一页复用 `findToolCalls` 及其 keyset 游标，直到一页不足 500 条，再对计数求和。这样现有只实现 `findToolCalls` 的 store（及测试里的 lambda）无需改动即可工作，也保证按稳定全序无重复地读完。默认方法自身不校验时间窗，窗口边界由调用它的服务层负责。
- `JdbcAuditStore` 覆盖默认实现，用一次流式 JDBC 查询按 `type`、`data_json` 扫描同一作用域/过滤条件下的事件并直接累加；不把事件行物化到列表。`toolName` 在既有 `data_json` 结构中，SQLite/H2/PostgreSQL 的 JSON 提取语法不一致，因此仍由 Java 精确匹配；作用域、eventType、runId、externalUserId 和毫秒时间 Bound 继续在 SQL 中收窄。查询构造被提取为 `selectEvents`/`scopeArguments`/`appendFilter` 供列表和聚合共用；`toolName` 的 Java 扫描是原有列表路径的延续，不引入新的方言分支。聚合只需要按不同工具名保存计数器，不缓存明细。
- `agentx-server`：`AuditController` 只做参数解析（复用 `instant` 解析）、认证和视图映射；`ApiViews` 映射两个新协议记录。没有业务规则进入 Controller。

## 非目标与限制

- 不提供时间分桶、按用户/run 分组、排名、Top-N、累计趋势、同环比、过滤值枚举或图表数据；当前只有按事件类型和工具名的一种聚合形状。
- 不提供预计算汇总表、物化视图、异步任务、缓存、定时报表、导出调度或告警。每次调用都在 31 天窗口内实时扫描匹配事件，耗时随匹配行数线性增长；没有行数上限，因此大窗口/大量事件时仍是可观的读开销（这是 v0.28 有意保留的简单性）。
- 没有通用审计平台、SIEM 投递、保留期配置或审批聚合；审计仍只看三个工具生命周期事件。聚合不会替代列表或导出：逐条证据和续传仍用前两个接口。
- 不改变 CORS：没有新增响应头；所有现有 token/角色/作用域规则不变。
- 未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）；SQL 只新增与既有列表相同的标准谓词，且新增 JDBC 测试在 H2 PostgreSQL 模式完成。

## 验证

- `ToolCallAuditServiceTest` 新增 3 个：`summaryRequiresAuditorRoleAndARequiredBoundedTimeWindow`（角色、缺失窗口、超 31 天、非法过滤、相等窗口）、`summaryPassesTheTokenScopeAndNarrowingAndAggregatesByTool`（作用域/过滤透传、分工具计数、并列排序、未知工具归并）、`summaryDefaultStoreImplementationReadsEveryPageWithoutDuplicates`（默认实现按 500 条游标续读并得到正确总计）。
- `JdbcPersistenceTest` 新增 1 个：`auditSummaryAggregatesWithinScopeAndHonoursTheSameFilters`（作用域隔离、三类事件计数、`from` 含/`to` 不含、`eventType`/`runId`/`externalUserId`/`toolName` 过滤、空窗口、排序、未知工具和错误文本不泄漏）。
- `ToolCallAuditApiTest` 新增 1 个：`toolCallSummaryIsScopedAggregatedAndTimeBounded`（HTTP 200 视图字段、403 非 auditor、跨工作区/跨租户 0 结果、过滤、31 天边界、零窗口、缺失/非法参数 400、响应不含 call id/错误文本/arguments、无游标头）。
- 全量 `mvn test`：**215 个测试，211 通过 / 0 failures / 0 errors / 4 skipped**（4 个是未配置 PostgreSQL 的实库验收用例）；基线 v0.27 为 210 个测试。没有数据库迁移，schema 版本保持 5。
