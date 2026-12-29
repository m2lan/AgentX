# AgentX Platform API v0

基础路径为 `/v1`。当前服务默认监听 `http://localhost:8080`。请求和响应为 JSON；错误响应统一为：

```json
{"code":"not_found","message":"Session not found"}
```

## 认证流程

1. 宿主后端持有 `X-AgentX-Admin-Key`，调用 `POST /v1/embed-tokens`。
2. 平台签发短时 token；响应包含 token 和 `expiresAt`。
3. 嵌入端用 `Authorization: Bearer <token>` 调会话和运行接口。
4. token 的租户、工作区、外部用户、Agent 由签名保护，请求体不能再改这些字段。

浏览器不能持有管理员密钥。当前管理员接口是引导能力；账户/角色管理、自动化密钥管理属于后续身份系统。宿主可以在 embed token 上签发 `approver` 角色，用于独立审批（v0.15）。

浏览器跨域调用 `/v1/**` 需要在 `agentx.cors.allowed-origins`（或 `AGENTX_CORS_ALLOWED_ORIGINS`）中显式配置精确 origin；默认空表示不启用 CORS，禁止 `*`、子域通配符和路径。预检只允许 `Authorization`、`Content-Type`、`Idempotency-Key`、`Accept`、`Last-Event-ID`，不开放 `X-AgentX-Admin-Key`，不使用 credentials；CORS 不替代 token 认证和 scope 校验。见 [ADR 0021](0021-cors-allowlist.md)。

## 持久化与异步语义（v0.3）

会话、运行和事件由数据库保存；同一数据库重启服务后，原 token 在有效期内仍可读取所属资源。run 状态迁移和对应事件原子提交，事件 `sequence` 按 run 递增。`POST .../runs` 只负责入队，后台 worker 异步执行；事件通过 SSE 回放和订阅。实现细节见 [ADR 0002](0002-persistence-and-run-state.md) 和 [ADR 0003](0003-async-runs-and-event-streams.md)。

worker 对 `RUNNING` run 持有短租约并持续续租。若进程失联导致租约过期，run 会以 `status=failed`、`error="Run lease expired before completion"` 结束并产生 `run.failed`；平台不会自动重新执行，调用方必须创建新的 run。见 [ADR 0004](0004-run-leases-and-recovery.md)。

### POST /v1/embed-tokens

请求：

```json
{
  "tenantId": "tenant-a",
  "workspaceId": "workspace-1",
  "externalUserId": "alice",
  "agentId": "agent-1",
  "ttlSeconds": 900,
  "roles": ["approver"]
}
```

`ttlSeconds` 可省略，默认 900，范围 30–3600。ID 允许字母数字开头，由字母数字及 `._:@+~-` 组成，最多 128 个字符。

`roles` 可省略，是宿主后端才能签发的角色声明；最多 16 个，名字须匹配 `[A-Za-z][A-Za-z0-9_.:-]{0,63}`，重复项会去重、顺序会规范化。`approver` 用于独立审批（v0.15），`auditor` 用于只读工具调用审计（v0.18）；其他角色可由 HTTP 工具的 `allowed-roles` 用作连接器工具门（v0.17），未命中的角色不授予连接器可见性。旧 token 没有角色。角色不单独回显在响应中；它由签名保护并解析到服务端的 `Principal.roles()`，客户端不能修改。

**v0.58 可选角色目录**：`agentx.security.allowed-roles` 非空时，`request.roles` 必须全部属于目录，否则返回 `400 invalid_request`（不显示目录内容）；目录为空时保持旧行为。目录最多 64 个唯一合法角色，非法/重复配置启动失败。已签发 token 仍按签名和过期验证；v0.72 起非空目录还要求连接器静态 `allowed-roles`（HTTP 手写 tools/write-tools、OpenAPI/OpenAPI-write、MCP servers）全部在目录内，否则启动失败；v0.77 起 `agentx.connectors.access-policy.rules[].roles` 也必须属于目录（否则启动失败），但策略判定算法不因该目录自动改写。`GET /v1/admin/roles`（仅 `X-AgentX-Admin-Key`，CORS 不开放）返回 `{"restricted":true,"roles":["approver","auditor"]}`（排序）；`restricted=false` 时 roles 为空。

创建 run 时平台把 `roles` 写入该 run 的角色快照（schema V5 的 `agentx_run.roles_json`）；之后 token 过期不会改变已创建 run 的角色，同一 session 的新 run 按新 token 重新快照。升级前旧 run 的角色快照为空，因此看不到声明了 `allowed-roles` 的工具。角色快照不进入 `RunView` 或公共事件。

响应：

```json
{
  "token": "<opaque-value>",
  "tokenType": "Bearer",
  "expiresAt": "2026-12-23T04:15:00Z"
}
```

`token` 对客户端不透明。v0.15 起新 token 为 `v3` 格式（带角色声明），`v1`/`v2` 旧 token 仍验证并解析为空角色。服务端可以用 `signing-key-id` 与 `verification-keys` 轮换签名密钥；轮换期间未过期的旧 token 继续有效，移除旧验证 key 后旧 token 失效，API 字段不变。见 [ADR 0016](0016-embed-token-signing-key-rotation.md) 和 [ADR 0017](0017-independent-approver-role-and-four-eyes.md)。

### POST /v1/sessions

需要 embed bearer token。请求体可省略；也可传：

```json
{"title":"客户跟进","context":{"page":"customer:42"}}
```

`context` 是宿主提供的受信上下文（如页面/记录位置），不是权限声明。响应是 `SessionView`，包含会话 ID、租户、工作区、外部用户、Agent、标题、上下文和时间。

### GET /v1/sessions/{sessionId}

只有签发 token 所代表的同一用户、工作区、租户和 Agent 能读取。否则返回 `404`。

### POST /v1/sessions/{sessionId}/rename（v0.134）

需要当前 embed bearer token；先按 token 的 `tenant/workspace/agent/externalUserId` 四字段校验 session 所有权，未知或他人/其他 scope 的 session 返回 `404`。请求体为 `{"title":"新的标题"}`：`title` 必须提供，trim 后非空且不超过 200 字符，否则 `400 invalid_request`；成功返回更新后的 `SessionView`，保留原 `context`、`createdAt` 与所有权字段，只更新标题和 `updatedAt`，从而按既有 `(updatedAt DESC, sessionId DESC)` 会话列表顺序体现最近改名。标题与原值相同则幂等返回当前会话不改变 `updatedAt`。不新增事件/表/迁移，POST 已在既有 CORS 方法中，不改其他会话接口语义。

### GET /v1/sessions（v0.73；v0.157 增加 title；v0.169 增加 updatedAfter；v0.196 增加 updatedBefore）

列出当前 embed bearer token 精确所属 `tenant/workspace/agent/externalUserId` 的会话，按 `(updatedAt DESC, sessionId DESC)` 排序，响应体仍是 `SessionView[]`。可选 `limit` 默认 50、范围 1–200；`cursor` 只接受上一页 `X-AgentX-Session-Next-Cursor` 的值，非法 limit/空或过长过滤/非法 cursor 返回 `400 invalid_request`。v0.157 可选 `title`：去除首尾空白后必须为 1–100 字符，否则 400；在当前主体精确 scope 内按不区分大小写的字面子串匹配标题（`%`、`_`、`!` 按字面处理，不是通配符），并在 keyset 分页前收窄，cursor 只在该过滤序列内续页；非 ASCII 的大小写行为取决于数据库的 LOWER 实现。v0.169 可选 `updatedAfter`：必须是带时区偏移的 ISO-8601 instant（如 `2026-12-28T00:00:00Z`），否则 400；仅返回 `updatedAt` 严格晚于该时刻的会话，可与 title/cursor 同时使用（AND），在 keyset/LIMIT 前收窄。v0.196 另可选 `updatedBefore`：同样必须是带时区偏移的 ISO-8601 instant，否则 400；仅返回 `updatedAt` 严格早于该时刻的会话，可与 updatedAfter/title/cursor 同时使用（AND），在 keyset/LIMIT 前收窄；updatedAfter 与 updatedBefore 可相等表示空窗口。还有更多时响应头返回 `X-AgentX-Session-Next-Cursor`，末页不返回；CORS 白名单已暴露该头且不使用 `*`。游标是上一页最后一条的 keyset 位置，不是授权凭证；不会返回其他用户/agent/租户会话，所有权仍以服务端 token 解析值过滤。

### GET /v1/sessions/{sessionId}/runs（v0.80；v0.148 增加 status；v0.171 增加 createdAfter；v0.195 增加 createdBefore）

需要当前 embed bearer token；先按 token 四字段校验 session 所有权，未知、他人或其他 scope 的 session 返回 `404`。返回该 session 的既有 `RunView[]`，按 `(createdAt DESC, runId DESC)` keyset 排序。可选 `limit` 默认 50、范围 1–200；`cursor` 只接受上一页 `X-AgentX-Run-Next-Cursor` 的值，非法 limit/空或过长过滤/非法 cursor 返回 `400 invalid_request`；还有更多时响应头返回 `X-AgentX-Run-Next-Cursor`，末页不返回，CORS 白名单已暴露该头（不使用 `*`）。v0.148 可选 `status=queued|running|succeeded|failed|cancelled`（大小写不敏感，其它值 400），在 keyset 分页前把结果收窄到该状态，游标仍只在该过滤后的顺序内续页。v0.171 另可选 `createdAfter`：必须是带时区偏移的 ISO-8601 instant，否则 400；仅返回 `createdAt` 严格晚于该时刻的 run，可与 status/cursor 同时使用（AND），在 keyset/LIMIT 前收窄。v0.195 另可选 `createdBefore`：同样必须是带时区偏移的 ISO-8601 instant，否则 400；仅返回 `createdAt` 严格早于该时刻的 run，可与 createdAfter/status/cursor 同时使用（AND），在 keyset/LIMIT 前收窄；createdAfter 与 createdBefore 可相等表示空窗口。不返回 run input、prompt、工具参数/结果或审批 detail；游标不是授权凭证。

### POST /v1/sessions/{sessionId}/runs

```json
{"message":"hello"}
```

可选请求头 `Idempotency-Key`，值由 1–128 个字符组成，字符集为 `[A-Za-z0-9._:-]`。首次启动返回 `202 Accepted`：

```json
{
  "runId":"run_...",
  "sessionId":"sess_...",
  "status":"queued",
  "reply":null,
  "error":null,
  "createdAt":"2026-12-23T04:00:00Z",
  "completedAt":null
}
```

`status`：`queued`、`running`、`succeeded`、`failed`、`cancelled`。返回的 run 可能很快已经是 `running` 或终态，调用方应以返回的 `runId` 查询/订阅事件。

同一会话重复使用同一个 `Idempotency-Key` 且消息相同时，返回原 run 和 `200 OK`，不会创建新 run；消息不同返回 `409 conflict`。没有 key 的请求重试可能重复创建。空消息、过长消息、非法 key 和错误请求体返回 `400`。

运行限流与 token 配额（v0.30）：配置 `agentx.limits.run-starts.max`/`window-seconds` 与 `agentx.limits.tokens.max`/`window-hours` 后（默认 0 关闭），平台按 token 中的 tenant/workspace/agent/externalUserId 主体、在按 Unix epoch 对齐的固定窗口内计数。已存在的幂等键重放先返回原 run (200)，不消耗额度；无效 message/session 不进入限额检查。token 配额先检查（当前窗口 `used >= max` 返回 `429 too_many_requests`、`Run token quota exceeded`），v0.36 起再检查成本配额（`agentx.limits.cost.max`/`window-hours`，按 `agentx.cost.currency` 与主体在独立固定窗口累计 `model.cost.totalCost`，`>= max` 返回 `429 too_many_requests`、`Run cost quota exceeded`），通过后才尝试新 run start 计数（窗口已满返回 `429 too_many_requests`、`Run rate limit exceeded`）。被拒绝的请求不创建 run。每次 `model.usage` 写入后把 `totalTokens` 记入该主体当前窗口，并在有 `model.cost` 事件时把成本记入币种成本窗口；token 累计严格大于 max 时当前 run 失败为 `error="Run token quota exceeded"`，成本严格大于 max 时为 `error="Run cost quota exceeded"`，两者都保留已记录的 usage/cost 事件与部分回复；token 与 cost 配额都先记账再判定超限。计数存于 `agentx_quota_window`（schema V6）与 `agentx_cost_window`（schema V7）；并发 run 之间没有 token/成本预留，配额是 provider 报告后的用量控制，不是调用前预估/计费。详见 [ADR 0032](0032-run-rate-limits-and-token-quota.md) 与 [ADR 0037](0037-cost-quota.md)。

### GET /v1/limits/current（v0.43）

需要任意有效的 embed bearer token；只返回该 token 主体当前 epoch 对齐窗口的使用量快照。窗口边界与限额执行使用同一对齐方式；`windowEnd` 是排他上界，`limit=0` 表示该配额关闭。读取是只读的，不消耗 run-start 计数，也不返回用户标识、token 或其他主体的数据。

```json
{
  "runStarts": {"limit": 20, "used": 1, "windowStart": "2026-12-25T14:00:00Z", "windowEnd": "2026-12-25T15:00:00Z"},
  "tokens": {"limit": 100000, "used": 3500, "windowStart": "2026-12-25T00:00:00Z", "windowEnd": "2026-12-26T00:00:00Z"},
  "cost": {"currency": "USD", "limit": 1.50, "used": 0.004200000000, "windowStart": "2026-12-25T00:00:00Z", "windowEnd": "2026-12-26T00:00:00Z"}
}
```

三个对象分别对应 `agentx.limits.run-starts`、`agentx.limits.tokens` 与 `agentx.limits.cost`；没有启用限额（limit 0）时仍返回窗口与当前已用值。缺失/无效 token 返回 `401 unauthenticated`。若配置了 `agentx.limits.overrides[]`，返回的 `limit` 是该主体当前生效的覆盖值（`null` 继承基础值、`0` 关闭；匹配与优先级见 README，窗口始终用基础配置）。没有查询其他主体、重置计数或查询历史窗口的 API。

### GET /v1/runs（v0.202）

需要当前 embed bearer token。返回当前 token 的 `tenant/workspace/agent/externalUserId` 四字段拥有的跨 session `RunView[]`，按 `(createdAt DESC, runId DESC)` 排序并做 keyset 分页；不要求 sessionId，不扩大为管理员全局视图，不返回其他主体的 run。可选 `limit` 默认 50、范围 1–200；`cursor` 只接受上一页 `X-AgentX-Run-Next-Cursor`，越界/非法 cursor 返回 `400 invalid_request`，末页可无该头（CORS 已暴露）。可选 `status=queued|running|succeeded|failed|cancelled`（大小写不敏感，其它 400），以及带时区偏移 ISO-8601 instant 的 `createdAfter`/`createdBefore`（非法 400 并指出字段；分别严格晚于/早于该时刻，可相等表示空窗口）；所有过滤在 keyset/LIMIT 前以 AND 收窄。响应体只含既有 RunView 字段，不返回额外 input/prompt/工具参数或结果。无 schema/迁移/新事件；单 session 的 `GET /v1/sessions/{sessionId}/runs` 仍按 session ownership 独立校验。

### GET /v1/runs/{runId}

只对 run 所属用户返回运行视图，否则 `404`。

### GET /v1/runs/{runId}/events（v0.154 增加可选 after；v0.173 增加 type；v0.183 增加 limit；v0.204 增加截断后续 sequence 响应头）

只对 run 所属用户返回已记录事件的 JSON 数组，否则 `404`：

```json
[
  {"runId":"run_...","sequence":1,"type":"run.queued","occurredAt":"...","text":null,"error":null},
  {"runId":"run_...","sequence":2,"type":"run.started","occurredAt":"...","text":null,"error":null},
  {"runId":"run_...","sequence":3,"type":"tool.call.started","occurredAt":"...","text":null,"error":null,"data":{"toolCallId":"call_1","toolName":"lookup_customer"}},
  {"runId":"run_...","sequence":4,"type":"tool.call.completed","occurredAt":"...","text":null,"error":null,"data":{"toolCallId":"call_1","toolName":"lookup_customer"}},
  {"runId":"run_...","sequence":5,"type":"model.usage","occurredAt":"...","text":null,"error":null,"data":{"modelCallId":"...","modelName":"qwen-test","inputTokens":10,"outputTokens":5,"cachedTokens":0,"cacheCreationTokens":0,"reasoningTokens":0,"toolUsePromptTokens":0,"totalTokens":15,"timeSeconds":0.1}},
  {"runId":"run_...","sequence":6,"type":"message.delta","occurredAt":"...","text":"hello","error":null},
  {"runId":"run_...","sequence":7,"type":"run.completed","occurredAt":"...","text":"hello","error":null}
]
```

`run.failed` 的 `error` 是给调用方的摘要；失败原因的内部细节不应直接暴露到公共事件。

v0.154 可选 `after=<sequence>`：只返回持久化 sequence 严格大于该值的公共事件（仍是 `RunEvent[]`，按 sequence 升序），省略时返回全部事件；非法或负数 `after` 返回 400；run 不存在/不属于当前主体仍返回 404。v0.173 另可选 `type`：trim 后必须为 1–64 字符，否则 400；在相同的 run owner 校验之后按事件 `type` 精确过滤，可与 after 同时使用（AND）；未知类型返回空数组，不报错。v0.183 另可选 `limit`：必须为 1–500 的整数，否则 400；在 after/type 过滤后按原 sequence 升序返回前 N 条。v0.204 起，若因 limit 截断，响应头 `X-AgentX-Run-Event-Next-After` 给出本次最后返回事件的 sequence，可直接作为下一次 `after`；无截断/未带 limit 时不返回该头，响应体仍兼容 `RunEvent[]`。该头由 CORS exposedHeaders 暴露（不使用 `*`），不是授权凭证；它复用既有 `eventsAfter` 读取与公共事件模型，不新增字段、事件、权限、表或迁移。

`tool.call.started` 表示模型发起了工具调用；之后会有一个 `tool.call.completed` 或 `tool.call.failed`。`tool.call.failed` 的公共 `error` 固定为 `"Tool call failed"`，工具失败不必然终止 run，模型仍可解释失败并完成回复。`data` 只包含 `toolCallId` 与 `toolName`；工具参数、原始工具结果、模型思考块都不会进入公共事件。工具事件同样受 worker 租约和取消 fencing 约束。

`model.usage` 是每次模型调用结束后的平台用量事件，`data` 字段全部是数值计量或非敏感的调用标识：`modelCallId`、`modelName`、`inputTokens`、`outputTokens`、`cachedTokens`、`cacheCreationTokens`、`reasoningTokens`、`toolUsePromptTokens`、`totalTokens`、`timeSeconds`。数值由模型供应商报告，缓存/推理等可能是子集；`timeSeconds` 是 provider 自报耗时，不是平台延迟指标。prompt、回复文本、工具参数与原始响应不进入该事件。

`model.cost`（v0.34）只在 `model.usage` 已被接受且 `agentx.cost.models` 中存在该 `modelName` 的单价时追加。`data` 为 `modelCallId`、`modelName`、`currency`、`inputPerMillionTokens`、`outputPerMillionTokens`、`inputTokens`、`outputTokens`、`inputCost`、`outputCost`、`totalCost`；成本以 `pricePerMillion * tokens / 1_000_000`、`HALF_UP` 计算并固定 12 位小数。只对 input/output token 计价；缓存/推理/tool-use-prompt token 没有单独折扣，没有币种换算、税费、账单或价格生效时间。未配置价格的模型不产生该事件；事件不含 prompt、回复、工具参数/结果或模型原始对象。它是估算，不是 provider 账单。

审批相关公共事件（v0.12）：

- `approval.requested`：写工具 PENDING 审批创建成功时产生。`data` 只有 `{"approvalId":"apr_...","toolCallId":"call_...","toolName":"create_refund","status":"pending"}`。
- `approval.decided`：PENDING 实际迁移到 `approved`、`rejected`、`expired` 或 `cancelled` 之一时产生。`data` 结构相同，`status` 为对应小写值。run 被取消/失败/租约过期回收导致 PENDING 批量取消时，每个被取消的审批各产生一条 `status=cancelled` 的 `approval.decided`，与 run 终态事件同事务提交。

`approval.*` 事件永不包含工具参数、`decidedBy` 或上游/内部错误细节；重复提交相同审批决定不会重复写事件。`APPROVED → EXECUTED/FAILED` 的结果由后续 `tool.call.completed` / `tool.call.failed` 表示。

服务端可选配置 `agentx.run.max-total-tokens`（默认 `0`，不限制）。把同一次 run 的 `totalTokens` 累加，超过上限时 run 的事件中已经留下触发的 `model.usage`，之后追加 `run.failed`，`error="Run token budget exceeded"`，已产生的回复保留为部分回复。检查发生在模型调用完成之后，不能阻止这一笔已经产生的模型用量。

### GET /v1/runs/{runId}/events/stream（v0.175 增加可选 type）

SSE 事件流，`Accept: text/event-stream`。可选查询参数 `after=<sequence>`，或请求头 `Last-Event-ID`（`after` 优先），用于断线续传；默认从 1 开始。v0.175 可选 `type`：trim 后必须为 1–64 字符，否则 400；与事件列表相同的精确事件类型过滤，仅发送匹配的公共事件。未匹配事件仍推进服务端内部 sequence 游标，避免重复读取；run 终态时即使没有匹配事件也会正常关闭连接。事件 `id` 仍为原始 sequence，`after`/`Last-Event-ID` 与公共事件字段不变；未知类型合法但不会产出 data 事件。v0.176 起该路由在参数非法、认证失败或资源不属于当前主体等错误时也返回对应状态码的 `application/json` `ErrorView`（即使请求带 `Accept: text/event-stream`）。

- 响应类型 `text/event-stream`。
- 首先发送注释 `: connected`。
- 每条事件以 `id: <sequence>`、`data: <RunEvent JSON>` 发送，使用默认 SSE `message` 事件。
- 历史事件先回放，再等待新事件；run 进入 `succeeded`、`failed` 或 `cancelled` 后连接自动关闭。
- 不属于当前主体的 run 在建立连接前返回 `404`。
- 连接期间事件来自数据库，因此跨实例部署也能读到同一个 run 的完整事件；当前轮询间隔默认 100ms。

示例：

```text
id: 5
data: {"runId":"run_...","sequence":5,"type":"run.completed","occurredAt":"...","text":"AgentX echo: hello","error":null}
```

### POST /v1/runs/{runId}/cancel

取消 `queued` 或 `running` 的 run。成功返回 run 视图（`status=cancelled`、`completedAt` 非空）并追加 `run.cancelled` 事件；重复取消同一个已取消 run 仍返回 200 且不重复写事件。已成功/失败的 run 返回 `409 conflict`；不属于当前主体返回 `404`。

取消语义：排队 run 不会被执行；运行中的 run 立即在数据库转为 `cancelled` 并释放租约。后台执行器以 `agentx.run.cancel-check-interval-ms`（默认 250ms，`AGENTX_RUN_CANCEL_CHECK_INTERVAL_MS`）检测持久化状态离开 `running`：一旦检测到，取消运行时上游 Reactor 订阅（停止模型流并触发 `agent.close()`）、调用 `AgentRuntime.interrupt`（AgentScope 下调用 `agent.interrupt(context)`）并中断正在执行工具的线程；HTTP 连接器会取消底层 HTTP 请求。开始审批等待的工具会取消 PENDING 审批并退出。

仍是协作式取消：跨实例取消依赖共享数据库可见性（约一个检查间隔内生效）；**已经通过审批并发送到上游的写操作不会被回滚**，结果未知的 APPROVED/EXECUTED 记录需人工对账。

### GET /v1/runs/{runId}/approvals（v0.161 增加 status；v0.167 增加 toolName；v0.186 增加 limit；v0.206 增加 cursor）

返回 run 的所有写工具审批记录，按创建时间排序。run owner 可访问；同 tenant/workspace/agent 且 embed token 带 `approver` 角色的主体也可访问（v0.15）。其他主体返回 `404`。`arguments` 是该次写工具调用参数，会返回给 owner/审批人用于决定；它不出现在 SSE 或普通 run 事件中。v0.161 可选 `status=pending|approved|rejected|cancelled|expired|executed|failed`（大小写不敏感，其它值 400）：沿用同一授权，并先执行既有非 RUNNING run 的 PENDING→CANCELLED 归一化，再按精确状态返回同一 `ToolApprovalView[]`（不增字段、参数保密规则不变）。v0.167 另可选 `toolName`：trim 后必须为 1–128 字符，否则 400；按审批记录的精确工具名过滤，可与 status 同时使用（AND），仍在既有授权/PENDING 归一化之后执行，不改变返回字段或顺序。v0.186 另可选 `limit`：整数 1–200，否则 400；在既有 status/toolName 过滤之后按 `(createdAt ASC, approvalId ASC)` 原创建顺序返回前 N 条。v0.206 起，因 `limit` 截断时响应头 `X-AgentX-Approval-Next-Cursor` 给出本次最后一条的 opaque keyset 位置，作为下一次 `cursor`；无截断/未带 limit 不返回该头，响应体仍是 `ToolApprovalView[]`（无 offset）。`cursor` 可同时带 status/toolName/limit，严格只返回该位置之后的已过滤记录；空/过长/非法 cursor 返回 `400 invalid_request`。该头已由 CORS 暴露（不使用 `*`），不是授权凭证，每次仍重新执行 owner/approver 权限、run 归属和 PENDING 归一化。

### GET /v1/runs/{runId}/approvals/{approvalId}（v0.211）

返回单个 `ToolApprovalView`，与 list 使用同一 run 可见性：run owner 或同 tenant/workspace/agent 且带 `approver` 角色的主体可读。`approvalId` 不存在、不属于该 `runId`、run 未知或调用方越权统一返回 `404 not_found`；非 RUNNING run 的 PENDING 审批仍通过既有 `ToolApprovalService` 归一化为 CANCELLED 后再返回视图。返回字段/参数保留规则与 list 相同（不新增参数、事件或字段），不返回其他审批或投票历史。SDK 为 `getApproval(runId, approvalId)`。

推荐交互：客户端订阅 SSE，收到 `approval.requested`（`data.approvalId`）后调用本接口获取 `arguments` 并展示确认框，批准后调用下面的 approve/reject，随后会收到 `approval.decided`；也可在 `tool.call.started` 后主动查询作为兜底。

**参数保留期**：终态审批（`rejected`/`cancelled`/`expired`/`executed`/`failed`）的参数超过 `AGENTX_APPROVAL_RETENTION_MS`（默认 24 小时）后会被后台清理为 `{}`（审批行与状态/时间戳保留）；`pending` 和 `approved` 状态的参数不会被清理。脱敏后本接口对这些记录返回 `"arguments": {}`。

```json
[
  {
    "approvalId": "apr_...",
    "runId": "run_...",
    "toolCallId": "call_...",
    "toolName": "create_refund",
    "arguments": {"orderId": "o-1", "amount": 42},
    "status": "pending",
    "createdAt": "...",
    "decidedAt": null,
    "decidedBy": null,
    "completedAt": null,
    "error": null,
    "decisionReason": null,
    "approvalsReceived": 0,
    "requiredApprovals": 1
  }
]
```

`approvalsReceived` 是 V10 投票表中该审批已记录的不同批准人数，`requiredApprovals` 是当前配置的批准门槛（默认 1）。`decisionReason` 是最终审批决定的可选纯文本理由（v0.60，trim 后最多 500 字符；未提供/空白为 null）；多审批门槛下为最后一票的理由。`status` 可能是 `pending`、`approved`、`rejected`、`cancelled`、`expired`、`executed` 或 `failed`。run 不再为 `running` 时，遗留的 `pending` 记录会被规范化为 `cancelled`；`approved` 之后的写操作可能已经开始，不能撤销。

### GET /v1/runs/{runId}/approvals/{approvalId}/votes（v0.64；v0.190 增加 limit；v0.207 增加 cursor）

只读返回该审批的已记录 quorum 票（V10 `agentx_tool_approval_vote`），按 `(decidedAt, approverExternalUserId)` 升序：

```json
[
  {"approverExternalUserId": "alice", "decidedAt": "...", "reason": "first review"},
  {"approverExternalUserId": "bob", "decidedAt": "...", "reason": "second review"}
]
```

需要与 `GET /v1/runs/{runId}/approvals` 相同的 embed token 可见性：run owner 或同 tenant/workspace/agent 且带 `approver` 角色的主体；未知 run/approval、run 与 approval 不匹配或越权统一返回 `404`。只返回已记录的批准票（同一 externalUserId 重复投票幂等不新增）；拒绝不记票、普通拒绝的 `decisionReason` 仍从审批视图读取；JDBC 单审批门槛批准也会记录一票。理由可为 null，无审批 arguments/事件内容。v0.190 可选 `limit`：整数 1–200，否则 400；在既有可见性/审批归属校验后按原 `(decidedAt, approverExternalUserId)` 升序返回前 N 条。v0.207 起，因 `limit` 截断时响应头 `X-AgentX-Approval-Vote-Next-Cursor` 给出本次最后一条的 opaque keyset 位置，作为下一次 `cursor`；无截断/未带 limit 不返回该头，响应体仍是 `ApprovalVoteView[]`（无 offset）。可选 `cursor` 严格只返回该位置之后的票，可与 limit 组合；空/过长/非法 cursor 返回 `400 invalid_request`。该头已加入 CORS exposedHeaders（不使用 `*`），不是授权凭证，每次仍重新执行 run/approval 归属与可见性；不新增事件字段/表/迁移。

### GET /v1/approvals/pending

跨 run 待审批队列（v0.16；v0.22 增加过滤与游标分页）。需要 embed bearer token 且 `roles` 含 `approver`，否则 `403 forbidden`。只返回**其他用户**在当前 token 的 tenant/workspace/agent 内、对应 run 为 `running` 的 `pending` 审批，按 `created_at`、`approval_id` 升序；自己 run 的审批不进入队列（owner 用 run 级列表或本 run 的 SSE）。

| 查询参数 | 含义 |
|---|---|
| `limit` | 可选，默认 50，范围 1–200；越界返回 `400 invalid_request`。 |
| `toolName` | 可选，精确匹配工具名，1–128 字符。 |
| `externalUserId` | 可选，精确匹配请求所属用户（run owner），1–128 字符。 |
| `cursor` | 可选，上一页响应头 `X-AgentX-Approval-Next-Cursor` 的不透明值；非法游标返回 `400 invalid_request`。 |

过滤值不能为空或超长，非法值返回 `400 invalid_request`；所有过滤条件都只在原队列内继续收窄，不能改变 tenant/workspace/agent 作用域、排除自己的 run、`running`/`pending` 条件或排序。返回 `ToolApprovalView[]`，结构与 `GET /v1/runs/{runId}/approvals` 相同，**包含 `arguments`**（只有 approver 角色可读取）；响应体形状保持旧客户端兼容。只要还有更多待办，响应头 `X-AgentX-Approval-Next-Cursor` 就返回游标，把该值原样作为下一次请求的 `cursor` 即可继续，最后一页不返回该头。游标只编码上一页最后一条的 `(createdAt, approvalId)` keyset 排序位置，不是授权凭证。没有推送；批准/拒绝仍调用下面的 run 级 approve/reject 接口或批量决策接口，并由 `ApprovalAccessPolicy` 再次校验四眼规则。

```json
[
  {
    "approvalId": "apr_...",
    "runId": "run_...",
    "toolCallId": "call_...",
    "toolName": "create_refund",
    "arguments": {"orderId": "o-1", "amount": 42},
    "status": "pending",
    "createdAt": "...",
    "decidedAt": null,
    "decidedBy": null,
    "completedAt": null,
    "error": null,
    "decisionReason": null,
    "approvalsReceived": 0,
    "requiredApprovals": 1
  }
]
```

### POST /v1/runs/{runId}/approvals/{approvalId}/approve

### POST /v1/runs/{runId}/approvals/{approvalId}/reject

可选 JSON 请求体 `{"reason":"..."}`（v0.60；无 body 或 `{}` 兼容），返回更新后的 `ToolApprovalView`。理由去掉首尾空白，空/空白视为 null，最长 500 字符（超长 `400 invalid_request`，审批状态不变）；最终审批理由存 V12 `agentx_tool_approval.decision_reason`，多审批门槛下的每张批准票理由存 `agentx_tool_approval_vote.reason`。默认由 run owner 决定；同 tenant/workspace/agent 且带 `approver` 角色的主体也可决定。重复相同决定返回当前已批准/拒绝的记录（幂等），相反决定、审批已终结、审批已不再 pending 或 run 不处于 `running` 时返回 `409`，未知 approvalId 或 run 不匹配返回 `404`，无权限主体也返回 `404`。批准后 worker 才会调用写工具；拒绝/过期/取消不会执行写工具，模型会收到安全失败结果。理由不进入 SSE/公开事件，也不是条件批准。

启用 `agentx.approval.require-independent-approver=true` 后，run owner（即使 token 带 `approver` 角色）可以查看自己 run 的审批，但 approve/reject 返回 `403 forbidden`（`An independent approver is required to decide this approval`）；需要同 tenant/workspace/agent、externalUserId 不同的 `approver` 主体才能决定。这是“发起人 ≠ 批准人”的四眼模式，不是两名审批人依次批准；审批人可用 `GET /v1/approvals/pending` 获取跨 run 待办队列。

**多人审批门槛（v0.55）**：`agentx.approval.required-approvals` 默认 `1`、允许 `1..10`。大于 1 时，每个有资格且满足四眼规则的审批人调用 approve 会向 V10 `agentx_tool_approval_vote` 记录一票（主键 `(approval_id, approver_external_user_id)`，同一 externalUserId 重复调用幂等、不增加计数）；未达到门槛时返回的 `ToolApprovalView` 仍为 `status=pending`、`decidedAt=null`，不写 `approval.decided`。当不同批准票数达到门槛，才原子转为 `approved`、把最后一票的 externalUserId 写为 `decidedBy` 并写一次 `approval.decided`。任何有资格审批人调用 reject 仍立即转 `rejected`（已记录的批准票保留）。配置每次启动读取，改动会作用于已有 pending 审批；服务端使用不支持的审批存储时拒绝 `required-approvals>1`。这不是顺序多级链、条件批准或可撤销投票。

审批等待仍是阻塞轮询，但 v0.29 起等待中的 run 会释放 worker 并发执行 permit，等待结束后重新取得 permit 才继续；run 仍为 `running` 并继续续租。`agentx.worker.max-active-runs`（默认 0=2×`agentx.worker.concurrency`，显式值必须不小于 concurrency）同时约束执行中与等待中的 run 数。默认审批 TTL 为 120 秒（`AGENTX_APPROVAL_TTL_MS`），run 默认超时为 300 秒（`AGENTX_RUN_TIMEOUT_MS`）。详见 [ADR 0031](0031-approval-wait-worker-slot-release.md)。

写幂等（v0.12）：审批通过后，平台把该审批的 `approvalId` 作为幂等键传给 `WriteTool`（`ToolInvocation.idempotencyKey()`）。内置 HTTP 写连接器自动把它放进配置的幂等请求头（默认 `Idempotency-Key`），上游系统可据此去重；但平台不保证上游已实现幂等，也不提供补偿或撤销。

OpenAPI 写操作导入（v0.24）：`agentx.connectors.http.openapi-write` 只影响启动时注册的 `WriteTool` 配置，不新增或改变公共 HTTP 路由、审批视图或事件。被显式允许的写操作仍以普通 `WriteTool` 身份出现在 run 的工具集中，必须先走本节的审批；导入不提供跳过审批、放宽作用域或读取 spec security schemes 的路径。见 [ADR 0026](0026-openapi-write-import.md)。

受控 MCP 客户端（v0.25）：`agentx.connectors.mcp` 启动时读取 `tools/list` 快照，只把 `allowed-tools` 中白名单工具映射到既有 `ReadOnlyTool`/`WriteTool` 端口；只有 `read-only-tools` 是只读，其余允许工具仍是本节的审批写工具。没有新增公共路由、事件、审批字段或幂等字段；MCP 写调用只把 `approvalId` 放进 `tools/call` 的 `_meta["agentx/idempotencyKey"]` 扩展。v0.27 起可在服务器配置 `credential-header` 并由 `DelegatedCredentialProvider` 按 `ToolInvocationContext` 解析每次 `tools/call` 的凭据（发现阶段仍用静态 header；缺失时不联系上游且不回退静态值）。见 [ADR 0027](0027-mcp-client.md) 和 [ADR 0029](0029-mcp-delegated-credentials.md)。

### POST /v1/approvals/batch-decide（v0.26）

一次提交 1–50 条显式审批决定。需要 embed bearer token；每一项仍按单条 approve/reject 的 `ApprovalAccessPolicy` 校验作用域、`approver` 角色、四眼模式和 RUNNING/PENDING 条件，批量不授予额外权限：

```json
{"decisions":[
  {"runId":"run_...","approvalId":"apr_...","decision":"approve","reason":"looks good"},
  {"runId":"run_...","approvalId":"apr_...","decision":"reject","reason":"missing approval"}
]}
```

结构合法时返回 `200 {"results":[...]}`，结果与输入下标一一对应：`index`、`ok`、成功项的 `approval`（完整 `ToolApprovalView`）或失败项的 `error`（`code`/`message`，不返回审批参数）。`decision` 只允许 `approve`/`reject`，ID 为 1–160 字符且同批次 `approvalId` 不可重复；每项可选 `reason` 同单条规则（v0.60，全部项在决定前结构校验，超长会整体 400）；空/超限/缺字段/null/未知 decision/畸形 JSON 整体 `400 invalid_request`，不会执行任何一项。**各项目独立、非原子**：成功项不会因后续失败回滚，逐项缺失/越权/冲突在结果中返回 `not_found`/`forbidden`/`conflict` 等既有安全错误码；重复同一决定幂等、相反决定冲突。不新增事件类型/字段（成功迁移仍写既有 `approval.decided`），不支持条件/自动/顺序多级批准；v0.29 的等待槽位释放由普通审批等待监听器完成，不是批量接口的新能力。见 [ADR 0028](0028-batch-approval-decisions.md)。

### 写执行台账与人工核销（AX-010A/010B）

审批决定不再等同于写工具执行结果。每次审批通过后，平台在调用写工具前用唯一 `approval_id` 原子占据 V14 `agentx_write_execution` 的 `EXECUTING`；写工具返回后记录 `SUCCEEDED`、`FAILED` 或 `UNKNOWN_OUTCOME`。`UNKNOWN_OUTCOME` 只能人工核销为 `RESOLVED_SUCCEEDED` / `RESOLVED_FAILED`，不能回到 `EXECUTING`，自动路径不重试。台账不存工具参数、header、凭据或上游响应正文；只暴露安全回执摘要（`sha256:<hex>`）和固定 `failure_class`。

```http
GET  /v1/approvals/executions?status=unknown_outcome&toolName=...&runId=...&limit=50&cursor=...
GET  /v1/approvals/executions/{executionId}
POST /v1/approvals/executions/{executionId}/resolve
Authorization: Bearer <embed token with approver or auditor role>
Content-Type: application/json

{"outcome":"succeeded","note":"verified upstream order #9001"}
```

- 列表仅对同 tenant/workspace/agent 且带 `approver` 或 `auditor` 角色的主体开放；`auditor` 只读。`status` 为 `pending_execution`、`executing`、`succeeded`、`failed`、`unknown_outcome`、`resolved_succeeded`、`resolved_failed` 之一；`limit` 默认 50、范围 1–200；按 `(createdAt DESC, executionId DESC)` 用不透明 keyset `cursor` 分页，禁止 offset。响应 `{items: WriteExecutionView[], nextCursor}`；未知/越界资源统一 404，无角色 403，未认证 401。
- 核销仅限 `approver`，`outcome` 只接受 `succeeded`/`failed`，`note` 必填、去首尾空白后 1–500 字符。`UNKNOWN_OUTCOME` 以外返回 409；重复相同结论返回 200（幂等），相反结论 409；未知/越界 404。`require-independent-approver=true` 时发起人不可自行核销（403）。核销只更新 `resolvedBy/resolvedAt/resolutionNote` 与状态，**绝不再次调用写工具**，也不增加台账 `attemptCount`。
- 控制台同源封装为 `/console/api/approvals/executions`（列表）与 `/console/api/approvals/executions/{executionId}/resolve`（核销），只接受独立审批人 Cookie/CSRF，不接受管理员 Cookie 或 admin key。

#### 可选 durable-resume 原型

默认 `agentx.approval.durable-resume=false`，审批等待仍是原有阻塞轮询。设为 `true` 时，写工具先创建 PENDING 审批和 V15 最小 checkpoint，Run 保持 `running`；审批离开 PENDING 后，[RunWorker](../agentx-server/src/main/java/com/agentx/platform/server/worker/RunWorker.java) 以 Run 租约条件领取 checkpoint，只续执行已批准写步骤，不重放整轮 ReAct。checkpoint 只存定位元数据与安全摘要，不存 ThinkingBlock、参数、凭据、长 token 或框架对象。公开 `/v1` Run 状态/事件协议不新增 `waiting_approval`。详见 [ADR 0300](0300-durable-approval-resume.md)。

### GET /v1/audit/tool-calls

只读连接器工具调用审计（v0.18；v0.20 增加过滤与游标分页）。需要 embed bearer token 且 `roles` 含 `auditor`，否则 `403 forbidden`（`The auditor role is required`）。只返回 token 的 tenant/workspace/agent 作用域内所有 run 的 `tool.call.started` / `tool.call.completed` / `tool.call.failed` 事件，按 `occurred_at`、`sequence`、`run_id` 降序（最新在前）；不按 run owner 过滤，包含 auditor 自己的 run。所有过滤条件都只在 token 作用域内继续收窄，不能改变作用域。

| 查询参数 | 含义 |
|---|---|
| `limit` | 可选，默认 100，范围 1–500；越界返回 `400 invalid_request`。 |
| `runId` | 可选，精确匹配 run id，1–80 字符。 |
| `externalUserId` | 可选，精确匹配 run owner，1–128 字符。 |
| `toolName` | 可选，精确匹配工具名，1–128 字符。 |
| `eventType` | 可选，只允许 `tool.call.started`、`tool.call.completed`、`tool.call.failed`。 |
| `from` / `to` | 可选，带 offset 的 ISO-8601 时间（例如 `2026-12-24T08:00:00Z`）。`from` 含、`to` 不含，按持久化的事件毫秒时间比较；`from` 晚于 `to` 返回 400。 |
| `cursor` | 可选，上一页响应头 `X-AgentX-Audit-Next-Cursor` 的不透明值；非法游标返回 `400 invalid_request`。 |

过滤值不能为空或超过上述长度；`eventType` 不在允许集合、时间无法解析或 `from` 晚于 `to` 均返回 `400 invalid_request`。过滤按精确匹配，不修改数据、不产生审计事件。

响应体仍是 `ToolCallAuditView[]`（兼容旧客户端），字段固定为 `runId`、`externalUserId`、`toolCallId`、`toolName`、`eventType`、`sequence`、`occurredAt`；**不含**工具参数、结果、错误文案、模型文本或审批细节。只要还有下一页，响应头 `X-AgentX-Audit-Next-Cursor` 就返回游标；最后一页不返回该头。翻页时把该值原样放入下一次请求的 `cursor`。游标只编码上一页最后一条的 `(occurredAt, sequence, runId)` 排序位置，不是授权凭证；即使被篡改，也仍受 token 的 auditor 角色与 tenant/workspace/agent 作用域限制。CORS 白名单 origin 的浏览器可以读取该响应头。

示例：`GET /v1/audit/tool-calls?toolName=lookup_customer&eventType=tool.call.completed&from=2026-12-24T00:00:00Z&limit=100`

```json
[
  {
    "runId": "run_...",
    "externalUserId": "alice",
    "toolCallId": "call_...",
    "toolName": "lookup_customer",
    "eventType": "tool.call.started",
    "sequence": 12,
    "occurredAt": "2026-12-24T08:00:00Z"
  }
]
```

### GET /v1/audit/tool-calls/export

审计元数据导出（v0.21）。使用与 `GET /v1/audit/tool-calls` 相同的认证、`auditor` 角色、token 作用域、排序和过滤参数（`runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to`/`cursor`）；过滤只能收窄，不能改变作用域。额外参数：

| 查询参数 | 含义 |
|---|---|
| `format` | 可选，`csv`（默认）或 `jsonl`；其他值返回 `400 invalid_request`。 |
| `maxRows` | 可选，默认 1000，范围 1–5000；`limit` 对导出无效。 |

响应体是导出文件内容（附件），字段与列表接口完全相同的 7 个元数据字段：`runId`、`externalUserId`、`toolCallId`、`toolName`、`eventType`、`sequence`、`occurredAt`，**不含**工具参数、结果、错误文案、模型文本或审批细节。

- `format=csv`：`Content-Type: text/csv;charset=UTF-8`，第一行是表头 `runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt`，随后每行一条事件，行结束符 CRLF。字段中的逗号、引号和换行按 RFC 4180 转义；以 `=`、`+`、`-`、`@` 或前导 tab/CR/LF 开头的文本值会加 `'` 前缀以中和电子表格公式注入。
- `format=jsonl`：`Content-Type: application/x-ndjson;charset=UTF-8`，每行一个 JSON 对象，字段与 `ToolCallAuditView` 相同。
- 两种格式都带 `Content-Disposition: attachment`（文件名 `agentx-tool-call-audit.csv` / `agentx-tool-call-audit.jsonl`）、`Cache-Control: no-store` 和 `X-Content-Type-Options: nosniff`。
- 单次最多返回 `maxRows` 行；仍有更多数据时返回 `X-AgentX-Audit-Next-Cursor` 响应头，把该值原样作为下一次的 `cursor` 查询参数继续导出；没有该头表示已经到末尾。游标仍只是 keyset 位置，不是授权凭证。

示例：`GET /v1/audit/tool-calls/export?format=csv&toolName=lookup_customer&from=2026-12-24T00:00:00Z&maxRows=1000`

### POST /v1/audit/tool-calls/deliver（v0.45）

仅当 `agentx.audit.siem.enabled=true` 且配置了 `agentx.audit.siem.url` 时存在。需要 embed bearer token 且带 `auditor` 角色；token 作用域、过滤参数（`runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to`/`cursor`）与导出接口完全相同，不能通过请求指定 webhook URL、header 或超出 token 作用域。平台按 `agentx.audit.siem.max-rows`（1–5000）读取一页，向管理员配置的固定 URL POST `application/x-ndjson` 的 7 字段审计元数据；配置 `bearer-token` 时带 `Authorization: Bearer`。不跟随重定向，使用 `request-timeout-ms`。

成功返回 `200 {"delivered":true,"rows":N}`；还有更多数据时响应头仍有 `X-AgentX-Audit-Next-Cursor`。空页不发起 webhook 请求并返回 `rows:0`。webhook 非 2xx、超时或网络失败返回固定 `500` 文案 `Audit SIEM delivery failed`，不回显上游 body；手动接口没有自动重试或去重，调用方用同一 cursor 重试时可能重复投递。未启用时该路由不存在。

**自动调度（v0.53，无 HTTP 路由）**：当同时配置 `agentx.audit.siem.enabled=true` 与 `agentx.audit.siem.schedule.enabled=true` 时，内部调度器使用配置的 `tenant-id`/`workspace-id`/`agent-id`（启用时必填，1..128 字符）作为只读 `auditor` 服务主体；`interval-ms` 默认 60000，允许 1000..86400000；`agentx.audit.siem.max-rows` 限制每 tick 行数。它按 `(occurredAt ASC, sequence ASC, runId ASC)` 读取该作用域的工具调用元数据，成功向同一固定 webhook 投递后，把最后一行位置（与导出/审计 cursor 同格式的不可伪造 keyset 位置）保存到 V9 表 `agentx_audit_siem_cursor`，供下一 tick 继续。一次 tick 使用条件 UPDATE 的租约（`max(2×interval, request-timeout-ms+5000)`），跨实例至多一个执行者；webhook 失败保留旧游标，下一次 tick 自动重试。崩溃/超时在 HTTP 成功与游标提交之间可能重复投递（至少一次，非 exactly-once）；没有死信队列、手动回退、按时间范围过滤、重放 API 或 Prometheus 指标；手动 `POST .../deliver` 不推进也不读取该调度游标。调度启用配置缺失/非法时启动失败。

### GET /v1/audit/tool-calls/summary（v0.28）

按 token 作用域对工具调用生命周期事件做只读聚合。认证与 `auditor` 角色要求同 `GET /v1/audit/tool-calls`：必须带 embed bearer token 且 `roles` 含 `auditor`，否则 `403 forbidden`（`The auditor role is required`）。作用域仍只来自 token 的 tenant/workspace/agent；所有过滤只在这个作用域内继续收窄。与列表/导出不同，`from` 和 `to` **必填**，用来限制聚合范围。

| 查询参数 | 含义 |
|---|---|
| `runId` | 可选，精确匹配 run id，1–80 字符。 |
| `externalUserId` | 可选，精确匹配 run owner，1–128 字符。 |
| `toolName` | 可选，精确匹配工具名，1–128 字符。 |
| `eventType` | 可选，只允许 `tool.call.started`、`tool.call.completed`、`tool.call.failed`。 |
| `from` / `to` | 必填，带 offset 的 ISO-8601 时间；`from` 含、`to` 不含，按事件持久化的毫秒时间比较。`from` 可以等于 `to`（合法空窗口）；`from` 晚于 `to` 或窗口超过 31 天返回 `400 invalid_request`。 |

响应体为 `ToolCallAuditSummaryView`：`totalEvents`、`startedEvents`、`completedEvents`、`failedEvents` 和 `tools[]`；每个工具项是 `{toolName,totalEvents,startedEvents,completedEvents,failedEvents}`。总数是三类事件之和；`tools[]` 只含匹配事件中出现过的工具，按 `totalEvents` 降序、同数按 `toolName` 升序；缺失或空白工具名归入 `unknown-tool`。`eventType` 等过滤先于计数。只返回计数与工具名，不包含事件行、run/call id、参数、结果、错误文案、模型文本或审批细节。窗口内所有匹配事件都计入，不截断、不抽样，也没有 `limit`/`cursor` 分页或额外响应头；不新增表或迁移。

示例：`GET /v1/audit/tool-calls/summary?from=2026-12-24T00:00:00Z&to=2026-12-25T00:00:00Z`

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

`from`/`to` 缺失、超出 31 天窗口、非法时间、非法 `eventType`、空或超长过滤值均返回 `400 invalid_request`；非 `auditor` 返回 `403 forbidden`。见 [ADR 0030](0030-tool-call-audit-summary.md)。

### GET /v1/admin/audit/tool-calls（v0.132）

仅 `X-AgentX-Admin-Key`（不开放 CORS，无/错 key 401），跨全部 tenant/workspace/agent 的只读工具生命周期元数据列表。查询参数同上行的 `runId`、`externalUserId`、`toolName`、`eventType`、`from`、`to`（可选收窄；`from` 含、`to` 不含，非法/反向/毫秒范围溢出返回 400），以及 `cursor`（上一页响应头中的不透明 keyset 位置）和 `limit`（默认 100，范围 1–500）。按 `(occurredAt DESC, sequence DESC, runId DESC)` 稳定排序；响应为现有 `ToolCallAuditView[]` 的 7 个安全字段（`runId`、`externalUserId`、`toolCallId`、`toolName`、`eventType`、`sequence`、`occurredAt`），不返回参数/结果/错误/模型文本/审批细节。还有更多结果时只通过 `X-AgentX-Audit-Next-Cursor` 响应头返回游标，末页不出现；该游标只是 keyset 位置，不是授权凭证。与原 `auditor` 作用域列表互不影响，不新增表/迁移/事件。

### GET /v1/admin/audit/tool-calls/export（v0.133）

仅 `X-AgentX-Admin-Key`（不开放 CORS，无/错 key 401），全局元数据导出，复用上一节 list 的 `runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to`/`cursor` 过滤和 keyset 语义；`format` 缺省 `csv`（或 `jsonl`），`maxRows` 默认 1000、范围 1–5000，查询参数 `limit` 对导出无效。CSV/JSONL 只包含上一节列出的 7 个安全字段，不含参数、结果、错误或模型文本；CSV 做 RFC 4180 转义并中和 `=`/`+`/`-`/`@` 与前导 tab/CR/LF 的公式触发值，JSONL 每行是等价视图。响应为附件（`Content-Disposition`）、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`；还有更多行时只通过 `X-AgentX-Audit-Next-Cursor` 返回游标。无新表/迁移/事件，不改变 `auditor` scoped 导出语义。

### GET /v1/admin/audit/tool-calls/summary（v0.122）

仅 `X-AgentX-Admin-Key`（不开放 CORS，无/错 key 401），跨全部 tenant/workspace/agent 的只读工具生命周期聚合；它不是 embed auditor 的替代授权，仍不返回事件行、run/call id、用户标识、参数、结果、错误文案或模型文本。查询参数与响应 `ToolCallAuditSummaryView` 同上行：`runId`、`externalUserId`、`toolName`、`eventType` 可选，`from`/`to` 必填（带 offset ISO-8601 时间，`[from,to)` 最长 31 天）；过滤在全局范围内收窄。返回 `totalEvents`/`startedEvents`/`completedEvents`/`failedEvents` 与按 `totalEvents DESC, toolName ASC` 的 `tools[]` 计数；缺失/空白工具名归 `unknown-tool`。窗口内所有匹配事件都统计，不截断/抽样，无分页/额外响应头；无新表/迁移/事件，不写库、不调用工具。见 [ADR 0122](0122-admin-audit-summary.md)。

### GET /v1/admin/audit/tool-calls/timeline（v0.145）

仅 `X-AgentX-Admin-Key`（不开放 CORS，无/错 key 401）。按 UTC 对齐时间桶返回全局工具生命周期聚合，过滤参数 `runId`/`externalUserId`/`toolName`/`eventType` 与上一节 summary 相同；`from`/`to` 必填且 `[from,to)` 最长 31 天。`bucket` 缺省 `hour`，只允许 `hour`/`day`，其它返回 400。响应结构为 `{from,to,bucket,buckets:[{bucketStart,summary:ToolCallAuditSummaryView}]}`：只返回有事件的桶，按 `bucketStart` 升序；`bucketStart` 是 UTC epoch 向下取整的小时/天起点（窗口非整点开始时首个桶起点可能早于 `from`）。每个 `summary` 只包含计数和工具名，不含事件行、参数、结果、错误文案或模型文本；无新表/迁移/事件或公共审计字段变化。

### GET /v1/admin/oauth/configuration（v0.105）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{sharedClientsEnabled,sharedClients[],userAuthorizationEnabled,userProviders[]}`，按 name 排序。`sharedClients[]` 仅含 `{name,allowedTools,scopes,tokenUriConfigured,revocationUriConfigured,expirySkewSeconds,requestTimeoutMs}`；`userProviders[]` 仅含 `{name,allowedTools,scopes,authorizationUriConfigured,tokenUriConfigured,revocationUriConfigured,redirectUriConfigured,expirySkewSeconds,requestTimeoutMs}`。只读配置目录，不返回 clientId/clientSecret/token/URI 原文；不触发 OAuth 请求、不修改 client/provider，不返回密钥。无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/oauth/token-cache（v0.107）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{enabled,clientCount,cachedClientCount,clients:[{name,cached,expiresAt,refreshAt}]}`，按 name 排序；仅共享 client-credentials 的内存 token 缓存元数据，`cached=false` 时时间字段为 null。只读，不返回 access token/client secret，不触发获取/刷新/撤销，不修改缓存；无/错 admin key 401；无表/迁移/事件。

### POST /v1/oauth/clients/{clientName}/revoke（v0.32）

宿主后端撤销一个已配置 OAuth client 当前缓存的 client-credentials access token。必须带 `X-AgentX-Admin-Key`（不是 embed bearer token；浏览器 CORS 不开放该请求头）。无请求体。平台会向该 client 配置的 `revocation-uri` 发送 `token`（form 编码）与 `token_type_hint=access_token`，并用该 client 的 Basic client auth；不跟随重定向，受 `request-timeout-ms` 约束。

成功返回 `200 {"client":"crm","revoked":true}` 并清空内存缓存；当前没有缓存 token 时是幂等空操作（仍返回 200）。未知 client `404 not_found`；client 未配置 `revocation-uri` 返回 `400 invalid_request`；上游非 2xx 或网络失败返回固定 `500` 文案 `OAuth token revocation failed`，此时保留仍缓存的 token。没有自动撤销、本地撤销列表或按 embed 用户授权。配置与 token 缓存语义见 [ADR 0034](0034-oauth-client-credentials-connector-credentials.md)。

### 按用户 OAuth 授权码连接（v0.38）

当 `agentx.oauth.authorization-code.enabled=true` 时启用。所有端点都要求 embed bearer token，作用域只来自该 token 的 tenant/workspace/agent/externalUserId；不暴露连接 token。这是 host-mediated authorization-code + PKCE(S256) 流程（平台不托管回调页）：宿主在自己的 redirect 页收到 provider 的 `code`/`state` 后，用原用户 embed token 调用 `complete`。

- `POST /v1/oauth/user-connections/{provider}/authorize`：无请求体。返回 `200 {"provider":"crm-user","authorizationUrl":"https://.../authorize?response_type=code&...&code_challenge=...&code_challenge_method=S256","state":"...","expiresAt":"..."}`。`state` 单次使用且 10 分钟过期；PKCE verifier 只在服务端保存。未知 provider 返回 `404 not_found`。
- `POST /v1/oauth/user-connections/{provider}/complete`：请求体 `{"state":"...","code":"..."}`。必须由生成 state 的同一主体调用，state 的 provider/主体/redirect-uri 必须匹配且未过期；匹配后先消费 state，再向配置的固定 token-uri 交换 token。成功返回 `200 {"provider":"crm-user","connected":true,"expiresAt":"...","updatedAt":"..."}`；缺失/空白 state/code、state 不匹配/过期/重放、交换失败或上游响应缺字段返回安全 `400 invalid_request`（不会泄露上游 body；失败后需重新 authorize）。上游必须返回 `access_token`、`token_type=Bearer`、正整数 `expires_in` 和非空 `refresh_token`。
- `GET /v1/oauth/user-connections`：返回当前主体连接状态数组 `[{"provider":"crm-user","connected":true,"expiresAt":"...","updatedAt":"..."}]`，不返回任何 token。
- `POST /v1/oauth/user-connections/{provider}/revoke`：无请求体。用当前 refresh token 向固定 revocation-uri 发 Basic + `token_type_hint=refresh_token`；成功（2xx）删除本地记录并返回 `200 {"provider":"crm-user","connected":false,"expiresAt":null,"updatedAt":null}`；无连接时同样返回未连接且不联系上游；未知 provider 返回 `404 not_found`；上游失败返回固定 `500 internal_error` `OAuth token revocation failed` 且保留连接。

access/refresh token 只以 AES-256-GCM 密文保存在 schema V8 的 `agentx_oauth_user_connection`，state/PKCE verifier 存 `agentx_oauth_authorization_state`（10 分钟过期，在下次 authorize 时清理过期行）。`allowed-tools` 只能精确匹配配置的 provider；同一工具不要同时映射到 client-credentials。未连接/刷新失败时工具调用不会联系上游（连接器返回固定 `No delegated credential available`）。详见 [ADR 0038](0038-user-oauth-authorization-code.md)。

### GET /v1/admin/oauth/user-connections/summary（v0.111）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{enabled,totalConnections,providers:[{provider,connections}]}`，按 provider 排序；`enabled` 来自 `agentx.oauth.authorization-code.enabled`，关闭时计数为 0/数组为空。只返回聚合计数，不含 principal/externalUserId、token/ciphertext 或连接明细；不触发 OAuth 请求或修改连接；无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/limits（v0.91）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回启动时管理员配置的只读快照：`base.runStarts{max,windowSeconds}`、`base.tokens{max,windowHours}`、`base.cost{max,windowHours}`、`currency` 与配置顺序的 `overrides[{tenantId,workspaceId,agentId,externalUserId,maxRunStarts,maxTokens,maxCost}]`（可空 scope 维度/限额表示未约束或继承基础值）。只读取配置，不返回当前窗口用量、调用者身份、token 或计数，不修改/重置配额；无/错 admin key 401。

### GET /v1/admin/admin-keys（v0.96）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{acceptedKeyCount,verificationKeyCount}`：启动时加载的 active + 额外旧验证 admin key 的总数，以及只用于验证的旧 key 数量。只返回计数，不返回任何 key 值、摘要、key id、token 或验证结果；不修改/轮换/撤销 key。无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/embed-keys（v0.94）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{activeKeyId, verificationKeyIds}`：新 embed token 的 active 签名 key id，以及按配置顺序的额外验证 key id（不含 active）。key id 本来就是公开 token 元数据；不返回 signing secret、token、admin key 或验证结果，不签发/轮换/撤销/热加载 key。只读内存 key ring，无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/connectors/mcp/tools（v0.93）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回当前已发布 MCP 工具快照的 `[{serverName,toolName,readOnly}]`（只含管理员配置的 server 名称、平台工具名和只读/写分类；不含 schema/描述/参数/结果或配置细节）。只读快照，不触发刷新、不调用工具；无 connector 404、无/错 admin key 401。空 `allowed-tools` 时可返回空数组。

### GET /v1/admin/connectors/http/catalog（v0.109）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{enabled,readToolNames,writeToolNames,readOpenApi:[{name,allowedOperationIds}],writeOpenApi:[...]}`；`enabled=false` 时各数组为空。只返回 HTTP connector 配置中的工具名与 OpenAPI 源名/显式 operation allowlist；不返回 base URL、path、headers、credential header、schema 或 scope，不触发连接器/导入，不修改配置；无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/connectors/mcp/schedule（v0.102）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{mcpEnabled,refreshEnabled,refreshIntervalMs,schedulerPresent}`：读取上述启动配置与 `McpRefreshScheduler` 是否注册（默认 interval 60000）。只读配置/scheduler 存在性，不返回 server/tool 名，不触发刷新，不修改 allowlist/调度或创建 scheduler；无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/connectors/mcp/status（v0.90）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回内存快照 `{servers,readOnlyTools,writeTools,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError}`：counts 描述当前发布快照，`lastError` 为最近一次失败尝试的异常类名（成功刷新后清空，非空仅提示类型不含上游正文）；只读，不触发刷新、不调用工具、不返回 server/tool 名或配置。未配置 MCP connector 返回 `404 MCP connector is not enabled`；无/错 admin key 401。

### POST /v1/admin/connectors/mcp/refresh（v0.87）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。重新连接当前已配置的 MCP servers，并重新执行 `initialize`/`tools/list`；仍只接受管理员 `allowed-tools` 且以 `read-only-tools` 分类，任何 server 缺失允许工具或刷新失败时返回固定 `500 MCP tool refresh failed` 且保留上一份快照。全部成功后原子替换工具快照，返回 `{"refreshed":true,"servers":N,"readOnlyTools":N,"writeTools":N}`（只计数，不含 server/tool 名或上游错误）；没有配置 MCP connector 时返回 `404 MCP connector is not enabled`。仅手动刷新，不改配置/allowlist/scope/角色或审批，不调用工具，不处理 `tools/list_changed` 推送，不新增持久状态。

### GET /v1/connectors/access-policy（v0.46）

需要 `X-AgentX-Admin-Key`（不是 embed bearer token；CORS 不开放该 header）。只读返回当前启动时 `agentx.connectors.access-policy`：`{"defaultEffect":"allow|deny","rules":[{"tool":string|null,"access":"any|read|write","effect":"allow|deny","tenants":[],"workspaces":[],"agents":[],"users":[],"roles":[]}]}`；空数组表示该维度不限制，`tool:null` 表示任意工具，规则保持配置顺序。不能修改/热加载；非规则型自定义 policy 不可快照时返回固定 `500 internal_error`。

### POST /v1/connectors/access-policy/simulate（v0.46）

相同 admin key；请求体 `{"toolName":"lookup_customer","access":"read|write","tenantId":"...","workspaceId":"...","agentId":"...","externalUserId":"...","roles":["sales"]}`。字段要求非空、≤128 字符；`roles` 可空。返回 `200 {"allowed":true|false}`，仅表示当前收窄策略对假设输入的结果；不调用工具、不改变状态，也**不代表**真实授权（未检查连接器 allowlist、token 作用域、角色门、写审批或上游资源权限）。

### GET /v1/admin/health/database（v0.108）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。执行只读 `SELECT 1` 数据库连接探测，返回 `{reachable,checkedAt}`；可达 200，不可达 503（失败只返回 `reachable=false`，不暴露驱动/异常/数据库凭据），无/错 admin key 401。无写操作、新表、迁移或事件；不替代进程/服务健康检查、Prometheus 指标或 SLA 监控。

### GET /v1/admin/health（v0.124）

仅 `X-AgentX-Admin-Key`（不开放 CORS，无/错 key 401）。复用数据库 `SELECT 1` 探测并返回 `{databaseReachable,version,checkedAt}`：可达 200，不可达 503（失败只返回 `databaseReachable=false`，不暴露驱动/异常/连接串或凭据）；`version` 来自打包 JAR manifest 的 `Implementation-Version`（缺失 `unknown`），`checkedAt` 为本次 Clock 时刻。无写操作、新表、迁移或事件；不替代 `/v1/admin/health/database` 的数据库专用探针、进程存活检查或外部 SLA 监控。

### GET /v1/admin/info（v0.121）

仅 `X-AgentX-Admin-Key`（不开放 CORS），无/错 key 401。返回构建与进程只读信息：

```json
{
  "version": "0.121.0-SNAPSHOT",
  "javaVersion": "17.0.12",
  "startedAt": "2026-12-26T10:00:00Z",
  "uptimeSeconds": 125,
  "checkedAt": "2026-12-26T10:02:05Z"
}
```

`version` 取类所在包/JAR manifest 的 `Implementation-Version`，缺失时为 `unknown`；`startedAt` 为控制器实例创建时点，`uptimeSeconds = max(0, checkedAt-startedAt 的秒数)`，`checkedAt` 为当前 `Clock` 时刻。不返回 admin key、token、环境变量、文件路径、主机名或数据库/连接器配置；不写库、不新增表/迁移/事件，也不替代 `/v1/admin/health/database` 或外部 SLA 监控。

### GET /v1/admin/metrics（v0.51）

必须带 `X-AgentX-Admin-Key`（不是 embed token，CORS 不开放）。返回全库只读聚合快照：

```json
{
  "runsByStatus": {"queued": 0, "running": 0, "succeeded": 2, "failed": 1, "cancelled": 0},
  "toolEventsByType": {"tool.call.started": 2, "tool.call.completed": 2, "tool.call.failed": 1},
  "approvalsByStatus": {"pending": 0, "approved": 1, "executed": 1},
  "sessions": 3,
  "runStartsUsedTotal": 4,
  "tokensUsedTotal": 500,
  "costUsedByCurrency": {"USD": 1.250000000000},
  "quotaWindowRows": 2,
  "oauthConnections": 1,
  "oauthStateRows": 1,
  "generatedAt": "2026-12-25T08:00:00Z"
}
```

`runStartsUsedTotal`/`tokensUsedTotal` 是所有保留的 `agentx_quota_window` 行的求和，`costUsedByCurrency` 是所有保留的 `agentx_cost_window` 行按币种求和（不是只当前窗口）；`quotaWindowRows` 是配额窗口行数；`oauthStateRows` 是当前 OAuth state 行数。均不含用户 ID、事件行、工具参数/结果、模型文本或 token。是查询时点快照，不是内置时间序列、告警或供应商账单对账。

### GET /v1/admin/metrics/prometheus（v0.54；v0.123/0.127/0.138 增加应用信息）

同一 `X-AgentX-Admin-Key` 鉴权、同一聚合快照；返回 `200`、`Content-Type: text/plain; version=0.0.4; charset=utf-8`、`Cache-Control: no-store`，每次 scrape 重新查询数据库。样本（HELP/TYPE 略）：

```text
agentx_runs{status="succeeded"} 2
agentx_tool_events{event_type="tool.call.completed"} 2
agentx_approvals{status="executed"} 1
agentx_sessions 3
agentx_run_starts_used_total 4
agentx_tokens_used_total 500
agentx_cost_used_total{currency="USD"} 1.250000000000
agentx_quota_window_rows 2
agentx_oauth_connections 1
agentx_oauth_state_rows 1
agentx_app_info{version="0.123.0-SNAPSHOT"} 1
agentx_app_started_timestamp_seconds 1798185510.000
agentx_app_uptime_seconds 90
agentx_jvm_heap_used_bytes 67108864
agentx_jvm_heap_max_bytes 2147483648
agentx_jvm_threads_live 18
agentx_jvm_threads_peak 24
agentx_jvm_classes_loaded 15200
agentx_jvm_gc_collections_total 12
agentx_jvm_gc_collection_seconds_total 0.187
agentx_metrics_generated_timestamp_seconds 1798185600.000
```

`agentx_app_info{version="..."} 1` 的 version 来自打包 manifest 的 `Implementation-Version`（缺失/空白为 `unknown`），不是管理凭据或运行环境信息。`agentx_app_started_timestamp_seconds` 为控制器实例启动 Clock 的 Unix 时间（带毫秒小数），`agentx_app_uptime_seconds` 为 non-negative 的整数秒（`max(0, generatedAt-startedAt)`）。`agentx_jvm_heap_used_bytes` 为 `Runtime.totalMemory()-freeMemory`，`agentx_jvm_heap_max_bytes` 为 `Runtime.maxMemory`（均非负整数字节，随 JVM 状态变化）。`agentx_jvm_threads_live`/`agentx_jvm_threads_peak` 来自 `ThreadMXBean` 当前/峰值线程数，`agentx_jvm_classes_loaded` 来自 `ClassLoadingMXBean` 当前已加载类数（均正整数）。`agentx_jvm_gc_collections_total` 与 `agentx_jvm_gc_collection_seconds_total` 为各 `GarbageCollectorMXBean` 的 collection count / collection time 累计和（后者毫秒转 3 位小数秒；未定义负值按 0），是 counter。label 值按 Prometheus 规则转义 `\`、`"`、换行，keys 排序稳定。平台不存历史时间序列、不计算 rate、不主动推送告警；由 Prometheus 抓取保存时间序列。管理员凭据必须在 scrape 配置中，绝不能开放给浏览器 CORS；该端点不新增 audit/query 权限或字段。

### GET /v1/admin/metrics/alerts/config（v0.101）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{failedRunsThreshold,failedToolEventsThreshold,pendingApprovalsThreshold,webhookEnabled,webhookUrlConfigured,webhookRequestTimeoutMs,webhookScheduleEnabled,webhookScheduleIntervalMs}`。只读启动时阈值/webhook 调度配置；阈值 null 表示关闭；仅返回 URL 是否配置的布尔值，绝不返回 webhook URL、bearer token 或告警 payload；不触发投递/评估，不修改配置。无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/metrics/alerts/runtime（v0.100）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回告警 webhook 调度器最近内存 tick 状态：`{webhookEnabled,scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastDelivered,lastAlerts}`；`lastError` 仅为最近失败异常类名，成功清空，`lastDelivered/lastAlerts` 为最近成功 tick 的投递结果。调度器不存在时 `schedulerPresent=false`、时间/错误为 null、计数为 0。只读，不触发投递/webhook，不返回 webhook URL/token 或告警 payload，不是持久历史/队列；无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/metrics/alerts（v0.66）

仅 `X-AgentX-Admin-Key`；每次从新的 `RuntimeMetricsSnapshot` 评估可选阈值，不保存历史、不发送通知：

```json
{
  "generatedAt": "2026-12-26T08:00:00Z",
  "alerts": [
    {"name": "failed-runs", "value": 2, "threshold": 1}
  ]
}
```

可选配置 `agentx.alerts.failed-runs-threshold`（`runsByStatus.failed`）、`failed-tool-events-threshold`（`toolEventsByType["tool.call.failed"]`）、`pending-approvals-threshold`（`approvalsByStatus.pending`）；null/省略关闭该规则，负整数启动失败，0 表示计数大于 0 触发。触发规则严格 `value > threshold`，按 failed-runs、failed-tool-events、pending-approvals 顺序返回；未超阈值时 `alerts` 为空。只读聚合计数，不含用户身份、事件行、参数或历史告警；不能代替外部监控/主动投递告警。

### POST /v1/admin/metrics/alerts/deliver（v0.67）

仅当 `agentx.alerts.webhook.enabled=true` 且路由已注册时可用；仅 `X-AgentX-Admin-Key`。配置 `agentx.alerts.webhook.url` 必须为无 userinfo/query/fragment 的绝对 http(s) URI；可选 `bearer-token`（≤4096 非空白）和 `request-timeout-ms`（100..60000，默认 5000）。每次重新评估当前 `RuntimeAlertView`：无触发规则时返回 `200 {"delivered":false,"alerts":0}` 且不联系 webhook；有告警时以 `Content-Type: application/json` 同步 POST 同一 `RuntimeAlertView`，2xx 返回 `200 {"delivered":true,"alerts":N}`。非 2xx/IO/超时/中断返回固定 `500 Alert webhook delivery failed`，不回显上游响应且不跟随重定向。该请求线程投递无重试、无持久化、无去重/告警历史，调用方重试可能重复；未启用时路由不存在。

**可选定时调度（v0.69）**：同一 `AlertWebhookDeliveryService` 可设 `agentx.alerts.webhook.schedule.enabled=true` 与 `schedule.interval-ms`（1000..86400000，默认 60000）；需 webhook enabled。单线程 daemon 以固定延迟每 tick 重新 evaluate；空 alerts 不 POST；有 alerts 时同步 POST 并按同样 2xx 语义，失败只记录安全摘要、下一 tick 重试。无去重/持久队列/历史，持续告警每 tick 可能重复，进程重启后可能再发；stop/close 取消调度。没有 `schedule.enabled` 时只支持上面的手动调用。

### GET /v1/admin/costs/summary（v0.70）

仅 `X-AgentX-Admin-Key`（不开放 CORS）；必填 `from`、`to` 为 UTC ISO-8601 instant（如 `2026-12-26T00:00:00Z`），窗口 `[from,to)` 最长 31 天，反向/超窗/非法/缺失返回 `400 invalid_request`。对该窗口内已记录的 `model.cost` 事件按 `(modelName,currency)` 汇总：

```json
{
  "from": "2026-12-26T00:00:00Z",
  "to": "2026-12-27T00:00:00Z",
  "events": 3,
  "models": [
    {"modelName": "m1", "currency": "USD", "events": 3,
     "inputTokens": 300, "outputTokens": 150,
     "inputCost": 0.03, "outputCost": 0.06, "totalCost": 0.09}
  ],
  "totalByCurrency": {"USD": 0.09}
}
```

只读平台已记录的估算成本事件；不返回用户身份、run、prompt、结果、参数或事件原文，不提供供应商账单导入、发票核对、汇率换算、用户级归因或历史存储；窗口超过 100000 条 `model.cost` 事件时返回 `400 invalid_request` 要求收窄，不会返回截断数据。`from` 含、`to` 不含。

### GET /v1/admin/audit/siem/schedule（v0.110）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 `{enabled,scheduleEnabled,intervalMs,maxRows,requestTimeoutMs,webhookUrlConfigured,tenantConfigured,workspaceConfigured,agentConfigured,schedulerPresent}`；默认 interval 60000、maxRows 1000、requestTimeout 5000。只返回启动配置与布尔值，不返回 webhook URL/token 或 tenant/workspace/agent ID，不触发投递/修改调度；无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/audit/siem/runtime（v0.97）

仅 `X-AgentX-Admin-Key`（不开放 CORS）。返回 SIEM 调度器最近内存 tick 状态：`{scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastRows,lastLeaseSkipped}`；`lastError` 仅为最近失败异常类名，成功清空，`lastRows` 为最近成功 tick 的投递行数，`lastLeaseSkipped` 表示最近 tick 因未取得 DB 租约而跳过。调度器不存在时 `schedulerPresent=false`、时间/错误为 null；只读，不触发 tick/投递/webhook，不返回 webhook URL/token/审计行，不是持久投递历史/队列。无/错 admin key 401；无新表/迁移/事件。

### GET /v1/admin/audit/siem（v0.65）

仅 `X-AgentX-Admin-Key` 可读（不开 CORS），返回 V9 调度游标的运行状态，不返回 webhook URL、bearer token、游标原文、审计行或用户身份：

```json
{
  "enabled": true,
  "scheduleEnabled": true,
  "cursorPresent": true,
  "leaseActive": false,
  "leaseUntil": null,
  "updatedAt": "2026-12-25T10:00:00Z"
}
```

`enabled`/`scheduleEnabled` 来自配置；`cursorPresent` 表示表内 `cursor_token` 非 null；`leaseActive` 为 `locked_until` 晚于服务器当前时间；没有游标/租约时对应时间为 null。读接口不领取租约、不触发投递。

### POST /v1/admin/audit/siem/replay（v0.65）

仅 `X-AgentX-Admin-Key`。只在没有未过期调度租约时清空 `agentx_audit_siem_cursor.cursor_token` 并释放租约，返回 `{"reset":true}`；仍持有活跃租约返回 `409 conflict`（不会强行清游标）。该请求不调用 webhook、不立即投递；下一次调度 tick 从最早可用事件开始按至少一次语义重投，可能重复已投递的审计元数据。不提供死信队列、逐条重放或 exactly-once。

## 错误语义

| HTTP | code | 含义 |
|---|---|---|
| 400 | `invalid_request` | 字段格式、长度、ttl 或请求体无效 |
| 401 | `unauthenticated` | 缺少/无效/过期 token，或管理员密钥不对 |
| 403 | `forbidden` | 身份有效但缺少动作权限（如四眼模式下 owner 尝试决定自己的审批、无 `approver` 角色访问审批队列、无 `auditor` 角色访问审计） |
| 404 | `not_found` | 资源不存在或不属于 token 主体 |
| 409 | `conflict` | 幂等键被不同消息复用、资源已终结或并发状态冲突 |
| 429 | `too_many_requests` | 运行起始频率超限（`Run rate limit exceeded`）、当前主体 token 配额耗尽（`Run token quota exceeded`）或估算成本配额耗尽（`Run cost quota exceeded`） |
| 500 | `internal_error` | 未预期错误 |

对于会话和运行资源，不区分“不存在”和“不属于你”。

当前审计查询提供 v0.28 的时间窗有界聚合（只返回按事件类型与工具名分组的计数）与 v0.45/v0.53 的 SIEM webhook 手动/可选内部调度投递。scoped auditor 查询仍没有保留期配置、后台导出任务、时间分桶或客户端自选排序；admin-key-only 全局视图另有 v0.132/v0.133 的跨 scope 列表与同步导出、v0.122 的全局聚合，以及 v0.145 的 UTC hour/day 时间线（只返回计数与工具名，窗口最长 31 天）。`toolName` 过滤由 JDBC 适配器在已按作用域/时间/游标收窄的有序结果上精确匹配并提前停止；调度查询不按工具名过滤。v0.53 的 V9 迁移只为 `agentx_audit_siem_cursor` 增加行，不改变既有审计查询语义。

## Agent 配置、发布版本与控制台（v0.299，AX-005～015）

公开 `/v1/**` 路由与既有字段保持兼容；`RunView` 仅追加 `agentVersion`（Long，null 表示旧版未托管运行）。托管 Agent 在 Run 入队时固定已发布版本，Worker 按版本读取提示词与只读工具绑定；已托管但未发布返回 `409 Agent is not published`，旧 Run 不被新发布改变。

控制台路由位于 `/console/api/**`，默认 `agentx.console.enabled=false` 时返回 404；使用服务端同源会话 Cookie（HttpOnly、SameSite=Strict、Path=/console，HTTPS 时 Secure）与每会话 CSRF token，写请求需 `X-AgentX-CSRF-Token`。不接受 `X-AgentX-Admin-Key`，也不把管理员密钥发给浏览器。

| 方法与路径 | 行为 |
| --- | --- |
| `POST /console/api/auth/login` | 校验部署配置中的管理员身份，建立持久会话并返回 `{username,tenantId,workspaceId,csrfToken,expiresAt,approvalEntryAvailable,roles}` |
| `GET /console/api/auth/config` | 公开登录方式配置，仅返回 `{localEnabled, oidcEnabled, oidcDisplayName}`；不含 issuer、client secret 或 JWKS 地址 |
| `GET /console/api/auth/oidc/login` | OIDC 开启时 302 到 IdP 授权端点（Authorization Code + PKCE S256）；`state`/`nonce`/`code_verifier` 服务端一次性存储 |
| `GET /console/api/auth/oidc/callback` | 校验 `state`/`nonce`、PKCE 换 token、RS256/ES256 JWKS 验签与 `iss`/`aud`/`exp`/`iat`/`nbf` 及角色映射；成功签发 V16 管理员会话 Cookie 并 302 到 `/console/`；失败 401/403 且不设 Cookie |
| `GET /console/api/auth/session` | 返回当前管理员会话；无/过期 401 |
| `POST /console/api/auth/logout` | 注销；旧 Cookie 重放 401 |
| `POST /console/api/auth/approver/login`、`/logout`、`GET /session` | 独立审批人会话；与管理员会话分离 |
| `POST /console/api/approvals/token` | 仅审批人会话可签发短时带 `approver` 角色的 embed token（不是 admin key） |
| `GET /console/api/workspace` | 当前作用域的数据库健康布尔值、HTTP/MCP 工具计数、模型引用选项/安全 `modelDetails` 和审批入口可用性 |
| `GET /console/api/connectors/catalog?query=` | 当前作用域的配置工具目录（名称/来源/读写/是否可绑定） |
| `GET /console/api/agents?limit=&cursor=` | 按 `(updatedAt DESC, agentId DESC)` 分页的 Agent 摘要列表，limit 1..200 默认 50 |
| `POST /console/api/agents` | 创建草稿；body `{agentId,name,description,systemPrompt,modelRef,tools}`；重复 409 |
| `GET /console/api/agents/{agentId}` | 当前草稿与最新已发布版本；越界/未知 404 |
| `PUT /console/api/agents/{agentId}/draft` | 按 `revision` 条件保存草稿；旧修订 409 |
| `POST /console/api/agents/{agentId}/publish` | 校验只读工具绑定后发布不可变版本；body `{revision}`；重复/旧修订 409，写工具或不可用工具 400 |
| `GET /console/api/agents/{agentId}/versions` | 返回 `{items:[AgentVersionView]}`，版本号降序 |
| `POST /console/api/agents/{agentId}/versions/{version}/restore-draft` | 将旧版本复制为新的草稿修订（body `{revision}` 为当前草稿修订）；不改变已发布版本 |
| `GET /console/api/agents/{agentId}/tools?query=` | 当前 Agent 作用域的可绑定只读目录 |
| `POST /console/api/agents/{agentId}/debug-token` | 返回受限短时调试 embed token；Agent 未发布 409 |
| `GET /console/api/audit?limit=&cursor=` | 只读管理操作日志，按会话 tenant/workspace 与 `(occurredAt DESC, auditId DESC)` keyset 分页；需要 platform_admin/workspace_admin/auditor |
| `GET /console/api/operations/overview` | 只读运维概览（所有已认证控制台管理员角色可读）：当前会话作用域的数据库健康、Run/Worker 租约/审批/知识库文档状态计数、当前告警评估、SIEM 游标状态、各通道最近投递健康与最近 24 小时成本汇总；不返回 API Key、端点 URL、提示词/参数/正文，忽略 query 作用域覆盖 |

### 服务端多模型配置（AX-017）

`agentx.agents.model-refs` 列出可选引用，`agentx.agents.models.<ref>.*` 提供 `display-name`、`description`、`provider`（当前只支持 `dashscope`）、`model`、`base-url`、`api-key-env`、`max-iters`、`max-retries`。`default` 未显式配置时沿用旧的 `agentx.agentscope.*` 单模型属性；缺少 API Key、provider 不支持、引用缺失或注册表含未在 `model-refs` 声明的引用均在启动时 fail-fast。引用只存在服务端配置，控制台不下发端点、base URL 或密钥。

托管 Run 按入队时固定的 `AgentVersion.modelRef` 真实路由；未托管/旧 Run 使用 `default`，找不到引用时该 Run 失败且不静默回退。`ModelUsage.modelName()` 与成本按实际命中的 provider 模型名记录。`GET /console/api/workspace` 仍返回 `modelOptions: string[]`，并追加只含 `{ref,displayName,description}` 的 `modelDetails`；控制台创建、编辑、发布与版本历史均可展示/保存多个引用。详见 [ADR 0301](0301-multi-model-routing.md)。

### 控制台多账号、角色与操作审计（AX-018）

`agentx.console.admins[]` 可配置多个管理员，字段 `username`、`password`、`tenant-id`、`workspace-id`、`roles[]`；未配置 `admins` 时沿用旧 `agentx.console.admin.*` 单管理员，缺省角色 `platform_admin`。角色为 `platform_admin`、`workspace_admin`、`auditor`、`approver`；管理员配置中的 `approver` 只是主体标记，管理员 Cookie 仍不能进入独立审批人路由/签发审批 token。Agent 写操作需 `platform_admin`/`workspace_admin`，策略变更仅 `platform_admin`，`auditor` 只读，跨作用域读写均不扩大可用资源（写越权 403、跨作用域资源 404）。

控制台会话保存在 V16 `agentx_console_session`，A 实例签发的 Cookie 可在 B 实例验证/注销；注销删除共享行后旧 Cookie 全局失效。`ConsoleAuthProvider` 是认证扩展点；v0.302 起可启用 OIDC/SSO（`agentx.console.oidc.enabled`，默认关闭），回调经完整验签与一次性 state/nonce/code_verifier 校验后复用同一 V16 管理员会话，不改变独立审批人边界。登录失败限流自 v0.302 起由 V21 `agentx_console_login_rate_limit` 跨实例共享（默认 5 次/5 分钟，第 6 次 429；桶键仅 SHA-256 摘要）。密码不落库。V16 `agentx_console_admin_audit` 记录 `username/tenantId/workspaceId/roles/action/targetType/targetId/result/occurredAt`，不记录密码、Cookie、CSRF、API Key、提示词或请求正文；`GET /console/api/audit` 以 `{items,nextCursor}` 返回。详见 [ADR 0302](0302-console-rbac-sessions-audit.md) 与 [ADR 0305](0305-production-delivery-oidc-and-ops.md)。

### 策略版本与 Agent 生命周期（AX-019）

控制台连接器策略路由（tenant/workspace 来自会话）：

| 方法与路径 | 行为 |
| --- | --- |
| `GET /console/api/connector-access-policy` | 返回当前草稿/修订、生效版本与不可变版本列表 |
| `PUT /console/api/connector-access-policy/draft` | body `{revision,defaultEffect,rules}`；`revision=0` 创建首稿，之后按 revision 条件更新；仅 platform_admin |
| `POST /console/api/connector-access-policy/publish` | body `{revision}`；发布当前草稿为新的不可变版本；仅 platform_admin；并发/修订冲突 409 |
| `POST /console/api/connector-access-policy/versions/{version}/rollback` | body `{expectedPublishedVersion}`；将旧版本内容发布为新的当前版本；仅 platform_admin；当前版本已变化 409 |
| `POST /console/api/connector-access-policy/simulate` | 只读模拟候选草稿、指定版本或当前草稿，受会话 tenant/workspace 与静态配置共同约束；不执行工具 |

`rules[]` 沿用 `ConnectorAccessPolicyView.RuleView` 的 `tool/access/effect/tenants/workspaces/agents/users/roles`。运行时把静态 yml 基线与当前已发布策略叠加：静态或动态任一 DENY 即拒绝；动态只能收窄、不能突破静态 DENY，策略读取异常 fail-closed。策略变更写 `policy.change` 管理审计；`auditor` 可读/模拟但不能写。

Agent 生命周期：`AgentView`/`AgentSummaryView` 追加 `status`（`active`/`archived`）；`POST /console/api/agents/{agentId}/archive` 与 `/restore` 需要 Agent 写角色、CSRF/同源检查和二次确认，并写 `agent.archive`/`agent.restore` 审计。已归档 Agent 的新 Run 固定返回 `409 Agent is archived`；历史 Run、版本与审计仍可按原授权只读。详见 [ADR 0303](0303-policy-versioning-and-agent-lifecycle.md)。

只有 `agentx.console.acceptance.enabled=true`（本地浏览器验收专用，默认 false）时才注册 `POST /console/api/acceptance/approvals`（创建“运行中 Run + PENDING 审批”）与 `POST /console/api/acceptance/executions`（创建一条作用域内 `UNKNOWN_OUTCOME` 写执行台账种子）；两者都不执行写工具，不属于生产 API。`agentx.runtime=contract` 是同样的验收用确定性运行时，不是语言模型。

## 下一步协议扩展

- 顺序多级审批、审批条件和写操作补偿。
- 真实 MCP 业务服务器验收、真实业务系统/AgentScope 在线验收、Agent 配置、模型配置与评测 API。
- 宿主令牌交换（非控制台登录）、策略引擎与差异化配额、投递通道的高级重试/死信。

扩展应保持 `/v1` 内已有字段和事件名的兼容性；破坏性变更必须引入新版本。
