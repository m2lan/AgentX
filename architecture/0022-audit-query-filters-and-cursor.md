# ADR 0022：审计查询过滤与 keyset 游标分页

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0020](0020-tool-call-audit-api.md)、[ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)、[ADR 0021](0021-cors-allowlist.md)

## 背景

v0.18 的 `GET /v1/audit/tool-calls` 已让 `auditor` 读取 token 作用域内最新的工具调用元数据，但只能用 `limit` 截取：不能按 run、用户、工具、事件类型或时间窗定向调查，也不能可靠翻页。审计事件会持续追加，`offset` 翻页在并发写入时会产生重复或漏行；增加过滤参数又不能让请求改变 tenant/workspace/agent 作用域。

## 决策

### 1. 在既有接口上追加过滤，不改变响应体形状

`GET /v1/audit/tool-calls` 继续只对带 `auditor` 角色的主体开放，认证、角色与 token 作用域校验保持 v0.18 的顺序与语义。新增可选查询参数：

- `runId`、`externalUserId`、`toolName`：精确匹配，分别 1–80、1–128、1–128 字符。
- `eventType`：只允许 `tool.call.started`、`tool.call.completed`、`tool.call.failed`。
- `from` / `to`：带 offset 的 ISO-8601 时间；`from` 为含、`to` 为不含，按事件持久化的 epoch 毫秒值比较。
- `limit`：保持默认 100、范围 1–500。
- `cursor`：来自上一页响应头的 keyset 游标。

空字符串或超长过滤值、非法 `eventType`、无法解析的时间、`from` 晚于 `to`（允许相等，表示空区间）和非法游标都返回 `400 invalid_request`，错误文案不回显提交值。所有过滤只是在 token 作用域内进一步收窄，不能代替或改变 owner 范围；仍包含作用域内所有用户的 run。过滤不写数据、不产生审计事件。

### 2. 稳定全序与 keyset 游标

排序固定为 `occurred_at DESC, sequence DESC, run_id DESC`。`sequence` 在 run 内递增、`(run_id, sequence)` 唯一，因此加上 `run_id` 后这是一个全序，不依赖数据库的物理行序。

游标不是签名凭证，而是上一页最后一条的排序键：`v1` 版本字符串、毫秒时间戳、`sequence`、`runId`，以无填充的 URL-safe Base64 编码为不透明值。服务端严格解码并校验版本、长度与正数 `sequence`；非法输入返回 `400`。游标只决定“从哪个排序键之后继续”，不能改变作用域，也不参与任何授权判断；被篡改的游标最多让持有有效 `auditor` token 的主体在其原有作用域内翻到另一个位置。

`AuditStore` 收到 `(filter, after, limit)`：JDBC 用参数化的 keyset 条件

```sql
(occurred_at < ?
 OR (occurred_at = ? AND sequence < ?)
 OR (occurred_at = ? AND sequence = ? AND run_id < ?))
```

继续按同一全序读取。`ToolCallAuditService` 向 store 请求 `limit + 1` 行：拿满额外一行时只返回前 `limit` 条，并用第 `limit` 条（最后一条返回项）的排序键生成游标；否则返回全部且游标为空。不能用“是否恰好等于 limit”猜测末页。

### 3. 响应头承载下一页游标

响应体仍是 `ToolCallAuditView[]`，不改成包装对象，旧客户端无需修改。只有确实存在下一页时才设置 `X-AgentX-Audit-Next-Cursor` 响应头，最后一页不返回该头。客户端把该值原样作为下一次的 `cursor` 查询参数。CORS（v0.19）只额外暴露这一个响应头，仍不使用 `*`、不开放管理员密钥请求头。

### 4. 分层、SQL 与工具名过滤

- `agentx-core`：新增 `ToolCallAuditQuery`（请求字段）、`ToolCallAuditFilter`（只含收窄维度）、`ToolCallAuditCursor`（编解码与排序键）、`ToolCallAuditPage`；`ToolCallAuditService.page` 负责角色、limit、参数、时间窗与游标校验，`list(actor, limit)` 保留为首页便捷入口。`AuditStore.findToolCalls` 增加 filter/after 参数，作用域仍作为独立参数传入。
- `agentx-persistence-jdbc`：`JdbcAuditStore` 动态拼接固定列的条件并全部绑定参数；`runId`/`externalUserId`/`eventType`/时间/游标条件在 SQL 中完成并按 `LIMIT` 截断。`toolName` 只存在事件 `data_json` 中；为了不引入 SQLite/H2/PostgreSQL 各不相同的 JSON 函数、也不为本查询增加未经 PostgreSQL 实库验收的迁移，带 `toolName` 过滤时在已经由作用域、其他过滤和游标收窄且稳定排序的结果上逐行精确匹配，收满 `limit` 条即停止读取。没有 `toolName` 过滤时保持 SQL `LIMIT`。两种路径都不读取 `text`/`error` 列，不新增公开字段。
- `agentx-server`：`AuditController` 只把查询参数解析成 core 类型、调用服务并把游标写到响应头；`WebCorsConfiguration` 暴露该响应头。

## 非目标与限制

- 不提供 offset 翻页、客户端自选排序、搜索模糊匹配、聚合统计、导出、保留期配置、SIEM 投递或审计查询自身的审计事件。
- 不带 `toolName` 的过滤使用现有表结构；没有新增索引或迁移。`toolName` 过滤在极端“指定工具很稀少、时间窗很大”的情况下需要扫描更多有序行，正确性不变。
- 游标只在同一排序定义与同一 token 作用域内有意义；不承诺跨版本解析旧游标。它是位置标记，不是可分享的导出令牌。
- 仅 PostgreSQL/H2/SQLite 兼容的普通 SQL；本次没有重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用），新增过滤与游标由 H2 测试覆盖。

## 验证

- `ToolCallAuditServiceTest` 从 2 个增加到 5 个：无 `auditor` 角色仍 `403`；scope 与全部过滤 / `limit+1` 探测原样传给 store；下一页游标取最后一条返回项并可继续严格向后翻页；默认/边界 limit、非法 `eventType`、空值/超长过滤器、`from > to`、非法游标均返回 `400`，相等时间界合法；游标编码往返与畸形 token 拒绝。
- `JdbcPersistenceTest` 新增 1 个：两个用户/run 的事件按时间、`sequence`、`run_id` 全序翻页无重复无遗漏，过滤各维度、组合过滤、`from` 含/`to` 不含、`toolName` 过滤与 limit 提前停止，以及过滤器不能扩大 tenant/workspace/agent 作用域。
- `ToolCallAuditApiTest` 新增 1 个：真实 Spring HTTP + H2 下响应体仍是数组；连续翻页直到没有下一个游标响应头；run/用户/工具/事件类型/时间（含 `+08:00` offset）过滤；跨作用域 auditor 仍看不到；非法游标/时间/过滤值返回 400。
- `CorsApiTest` 新增 1 个：白名单 origin 的 GET 响应只暴露 `X-AgentX-Audit-Next-Cursor` 响应头，不暴露 `Authorization` 或 `*`。
- 全量：**165 个测试，161 通过 / 0 failures / 0 errors / 4 skipped**；无数据库迁移，schema 版本保持 5。
