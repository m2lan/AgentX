# AgentX Platform

一个从零搭建的、可嵌入任意系统、通过连接器接入业务系统的 Agent 平台。

**开发计划** · [项目评估与六阶段路线图](docs/ROADMAP.md) · [下一轮任务与验收标准](docs/NEXT_ITERATION.md)

它不依赖工作区里的 ERP 模块、`agent-standalone` 或 Spring AI 运行时。当前目录中的代码是一条独立的平台基线：**服务优先、同一内核、自托管与托管同源**。

> 当前状态：**v0.300（阶段四 M1/M2：写操作治理、多模型与企业权限）**。在 v0.299 的控制台和发布版本之上，本轮新增写执行台账/人工核销、跨重启审批恢复原型、服务端多模型真实路由、控制台多账号角色/持久化会话/管理操作审计、连接器访问策略版本化与 Agent 归档生命周期（schema V17）。控制台默认关闭，只有部署配置中的管理员/审批人身份可登录，浏览器不持有管理员密钥。完整 OIDC/SSO、真实 ERP 联调仍待条件成熟，详见[当前边界](#当前边界)与 [ADR 0300](architecture/0300-durable-approval-resume.md)、[ADR 0301](architecture/0301-multi-model-routing.md)、[ADR 0302](architecture/0302-console-rbac-sessions-audit.md)、[ADR 0303](architecture/0303-policy-versioning-and-agent-lifecycle.md)。

## 已经成立的基础

- **统一验收入口（v0.299，AX-002/003）**：`scripts/verify-all.ps1 -Profile Local|Full` 先检查 Java 17、Maven、Node 22 及 Full 所需环境，只打包一次并校验本轮 JAR 的路径/manifest/SHA-256，复用既有 PostgreSQL、MCP SDK、Node 宿主、管理观测与浏览器脚本；控制台构建后 Local 追加前端单测/类型检查/构建，Full 追加控制台端到端。缺依赖标记 BLOCKED 并返回非零，任一步骤失败即停止并在 `target/verification/<run>/report.json` 与 `summary.md` 中指明。
- **Agent 配置与发布版本（v0.299，AX-005/006/011）**：按租户/工作区/Agent 标识保存带修订号的草稿；发布在事务内校验并生成不可变版本，支持版本历史与“恢复为草稿后再发布”的回退流程。Run 入队时固定已发布版本，Worker 按该版本执行；旧版未托管 Agent 保持全局配置，已托管未发布的 Agent 拒绝起始而不会回退。
- **管理控制台（v0.299，AX-007/008/012/013/014）**：`agentx-console/`（Vue 3 + TypeScript + Vite）由服务端提供静态产物；控制台 API 使用服务端会话 Cookie（HttpOnly、SameSite=Strict，HTTPS 时 Secure）与 CSRF 校验，默认关闭。页面覆盖登录、工作台与 HTTP/MCP 只读工具目录、Agent 列表/编辑/发布/冲突提示/版本历史、受限调试（版本/状态/工具事件/取消/回放）以及独立审批人页面；前端不保存管理员密钥或长期凭据。
- **写执行治理（v0.300，AX-010A/010B/010C）**：写工具调用前用唯一 `approval_id` 原子占据 `EXECUTING`，结果分为 `SUCCEEDED`/`FAILED`/`UNKNOWN_OUTCOME`；超时/断连/空回执固定未知且零自动重试，人工只能在 `approver` 身份下核销，核销不再次调用工具。可选 `agentx.approval.durable-resume`（默认关闭）使用最小 checkpoint 跨重启恢复已批准写步骤，不重放整轮 ReAct。
- **多模型与企业权限（v0.300，AX-017/018/019）**：`ModelRegistry` 按 pinned `modelRef` 真实路由 `default`/`fast`；控制台会话经 JDBC 跨实例共享，支持多管理员角色、审计员只读和脱敏操作日志；连接器访问策略按作用域版本化发布/回滚，与静态基线叠加时只能收窄；Agent 支持归档/恢复，归档后拒绝新 Run 并保留历史。
- Java 17、Spring Boot 4.1 的独立服务，启动不依赖 RuoYi 或其他宿主。
- `agentx-protocol` 与内部实现分离，公共响应不暴露 Spring、Spring AI 或 AgentScope 类型。
- 多租户模型从第一条请求开始生效：`tenant + workspace + externalUserId + agent`。
- 会话、运行和事件通过 JDBC 落库；run 状态迁移与对应事件在同一事务中提交。
- 发起运行只写入排队状态并返回；后台 worker 从数据库领取任务，支持多实例竞争领取、启动时恢复排队 run。
- 事件可通过 SSE 实时订阅：支持 `after` / `Last-Event-ID` 历史回放，终态后自动结束；也保留普通 JSON 查询。
- 同一会话内支持 `Idempotency-Key`，重复提交返回同一个 run；可取消排队或运行中的 run，取消是幂等的。
- `RUNNING` run 带有 worker 租约和心跳；其他 worker 不能续租或写入；过期租约由回收逻辑转为 `FAILED` 并追加 `run.failed`。
- 默认提供本地 SQLite 文件数据库；H2 仅用于内存测试；已接入 PostgreSQL 驱动和生产配置入口。
- 宿主机后端使用管理员凭据换取短时 embed token；浏览器只持有短时代币，不接触长期管理员密钥。
- embed token 支持签名密钥轮换：新 token 带签名 key id，`signing-secret` 是唯一签发密钥，`verification-keys` 只用于验证旧 token；旧版无 key id token 在旧密钥仍保留验证期间兼容，移除旧 key 后立即失效。
- embed token 可携带宿主签发的 `roles`：`approver` 有审批语义，同 tenant/workspace/agent 的独立审批人可以查看并决定写工具审批；`agentx.approval.require-independent-approver=true` 时 run owner 即使带 `approver` 角色也不能批准自己的请求，返回 `403`。其他角色可用于 HTTP 连接器的 `allowed-roles` 工具门（v0.17）。
- `GET /v1/approvals/pending` 提供审批人跨 run 待办队列：只用已认证 token 的 tenant/workspace/agent 作用域，只含其他用户的 RUNNING run 的 PENDING 审批，默认 50 条、可按 `limit` 调到最多 200；v0.22 可按 `toolName` / `externalUserId` 过滤，并用 `X-AgentX-Approval-Next-Cursor` keyset 游标翻页。
- 连接器工具可由 run 角色快照限制：创建 run 时把签名 token 的 roles 写入 `agentx_run.roles_json`（schema V5），HTTP 工具声明 `allowed-roles` 后只有角色交集命中的 run 才能看到该工具。
- `auditor` 角色可通过 `GET /v1/audit/tool-calls` 读取同 tenant/workspace/agent 内 run 的工具调用生命周期审计（runId、externalUserId、toolCallId、toolName、eventType、sequence、occurredAt），默认 100 条、最多 500，可按 `runId` / `externalUserId` / `toolName` / `eventType` / `from` / `to` 收窄，并用 `X-AgentX-Audit-Next-Cursor` 响应头的 keyset 游标翻页；不含参数、结果、错误文案或模型文本。
- 审计元数据导出（v0.21）：`auditor` 可用 `GET /v1/audit/tool-calls/export` 把同一作用域与过滤条件下的结果导出为 CSV 或 JSON Lines，单次 `maxRows` 默认 1000、最多 5000，仍有数据时沿用 `X-AgentX-Audit-Next-Cursor` 继续；CSV 中和电子表格公式注入，导出不增加公开字段。
- 工具调用审计聚合（v0.28）：`auditor` 可用 `GET /v1/audit/tool-calls/summary` 在必填且不超过 31 天的 `from`/`to` 窗口内，按事件类型与 `toolName` 汇总同一 token 作用域和过滤条件下的 started/completed/failed 事件数；只返回计数和工具名，不返回事件行、参数、结果、错误或模型文本，不分页、不抽样。
- 浏览器 CORS 白名单（v0.19）：仅显式配置的精确 origin 可跨域调用 `/v1/**`；默认关闭，不允许通配符，`X-AgentX-Admin-Key` 不在允许的请求头中；响应头只额外暴露 `X-AgentX-Audit-Next-Cursor` 与 `X-AgentX-Approval-Next-Cursor`。
- 会话、运行和事件均校验归属；他人的资源返回 `404`，不泄露存在性。
- 统一的 `agentx-core` 处理会话、运行状态、事件记录和运行时端口；HTTP 只是适配器。
- 一个只用于打通链路的 `EchoAgentRuntime`，没有模拟流式输出、没有伪装成 LLM。
- 可选的 AgentScope Java 2.0.5 适配器：用 `ReActAgent` + `DashScopeChatModel` 调用真实模型，并把 AgentScope 文本事件映射为平台 `RuntimeOutput`；默认仍是 Echo。
- 平台自有只读工具契约：宿主按认证后的 run 提供 `ReadOnlyToolProvider`，AgentScope Toolkit 只拿到该次 run 授权的只读工具。
- 工具调用的 `started` / `completed` / `failed` 成为持久化事件，经 JSON 和 SSE 输出；公共事件只含 call id 和工具名，不含参数或结果。
- 内置可选的 HTTP GET 只读连接器：固定 base URL 和路径模板、声明式 query 映射、输入参数校验、配置中的鉴权头、连接/请求超时、响应大小限制、禁止重定向，并按显式 tenant/workspace/agent/user 作用域暴露工具。
- OpenAPI 3.0/3.1 JSON 只读受控导入（v0.23）：管理员在 `agentx.connectors.http.openapi` 中声明本地 spec 与显式 `allowed-operation-ids`，只把 `GET` 操作和 path/query 标量参数映射成 `HttpReadOnlyToolConfig`；base URL、静态 header、凭据、超时和 tenant/role 作用域来自配置而非 spec 的 security 定义，未命名的操作不会被注册。
- OpenAPI 3.0/3.1 JSON 写操作受控导入（v0.24）：独立的 `agentx.connectors.http.openapi-write` 列表只注册显式 `allowed-operation-ids` 点名的 `POST`/`PUT`/`PATCH`/`DELETE` 操作；映射成 `HttpWriteToolConfig` 并进入既有 `HttpWriteToolProvider`，审批、run 角色快照、凭据委派与 `approvalId` 幂等路径不变。只接受 path/query 标量参数和 `application/json` 对象 body 的顶层标量属性，不读取 spec 的 security schemes。
- 受控 MCP 客户端（v0.25）：`agentx.connectors.mcp` 显式配置 Streamable HTTP 服务器、`allowed-tools` 与 `read-only-tools`；启动时完成 JSON-RPC `initialize` 与分页 `tools/list`（支持 `application/json` 和 `text/event-stream` 响应），仅注册白名单中的工具。未列入 `read-only-tools` 的允许工具一律按写工具处理（忽略服务器 `annotations.readOnlyHint`），进入既有审批门禁；工具仍按 tenant/workspace/agent/user/角色快照过滤。v0.27 起支持可选的 `credential-header` + `DelegatedCredentialProvider` 按用户委派凭据。
- 批量审批决策（v0.26）：`POST /v1/approvals/batch-decide` 接受 1–50 条 `approve`/`reject` 决策，按输入顺序逐项应用并返回 `results[]`；每项仍走单条决定的身份、作用域、四眼审批和条件状态迁移，不能用批量绕过审批策略。结构错误整体 `400`，逐项缺失/越权/状态冲突在结果项的 `error` 中返回；成功项不会因后续项失败回滚。
- MCP 按用户委派凭据（v0.27）：MCP 服务器可声明可选的 `credential-header` 并注册宿主 `DelegatedCredentialProvider`；启动发现（`initialize`/`tools/list`）仍使用静态 `headers` 引导，每次 `tools/call` 按已认证的 `ToolInvocationContext` 和工具名解析当次凭据并替换同名静态 header。凭据缺失、为空或提供方异常时返回固定失败且不联系 MCP，不回退共享 token；写工具仍先经过审批，凭据值不进入事件、日志、错误或持久化。
- 同一会话的后续 run 会拿到之前成功 run 的用户输入和助手最终回复；历史按完成时间和字符预算截取，默认最多 10 轮 / 32,000 字符，失败、取消、并发中创建的更晚 run 不进入历史。
- AgentScope 每次模型调用后的 provider 报告 token 用量会成为 `model.usage` 事件（输入、输出、缓存、推理、总 token 和耗时字段）。可选的每 run 总 token 预算超限时，run 以固定错误失败并停止后续输出。
- 写工具通过独立的 `WriteToolProvider` 授权，任何写调用都必须先由平台创建持久化审批，只有审批通过后才执行；同一 token 主体可通过审批 API 查看参数并批准/拒绝，拒绝、过期、取消或租约失效都不会执行写工具。
- 内置可选 HTTP 写连接器（独立 `write-tools` 配置，支持 `POST`/`PUT`/`PATCH`/`DELETE`、显式 `body` 字段映射和幂等请求头），与只读 `tools` 配置分离；批准后以 `approvalId` 作为稳定幂等键透传给上游。
- 审批状态变化会产生公开事件 `approval.requested` 和 `approval.decided`（只含 `approvalId`/`toolCallId`/`toolName`/`status`，不含参数）；终态审批参数超过保留期（默认 24h）自动原地脱敏为 `{}` 并保留审计行。
- 审批等待释放 worker 槽位（v0.29）：run 等待写工具审批时归还其并发执行 permit，其他 run 可立即被 worker 领取；等待结束（批准/拒绝/过期/取消）后先重新取得 permit 再继续。等待中的 run 仍是 `RUNNING` 并继续续租；`agentx.worker.max-active-runs`（默认 2×`concurrency`）同时约束执行中与等待中的 run 数。等待线程仍阻塞，没有新增 run 状态、表或迁移，也不是可跨重启恢复的持久化挂起。
- 运行限流与 token 配额（v0.30）：按服务端解析的 tenant/workspace/agent/user 主体，`agentx.limits.run-starts.max` 限制每个固定窗口内新 run 的起始 attempts，`agentx.limits.tokens.max` 限制同一固定窗口内 `model.usage.totalTokens` 的累计值；超限分别返回 `429 too_many_requests`，固定文案 `Run rate limit exceeded` / `Run token quota exceeded`。计数保存在 `agentx_quota_window`（schema V6），跨实例原子累加；默认均为 0（关闭）。
- 连接器访问策略（v0.31）：在既有 `allowed-*`/`allowed-roles` 过滤之后，`agentx.connectors.access-policy.rules[]` 可按工具名、read/write、tenant/workspace/agent/user/roles 配置只收窄的 allow/deny（deny 优先，`default-effect` 默认 allow）。策略在工具列出时与 `invoke` 前各检查一次，后者使用带 run 角色快照的 `ToolInvocationContext`；拒绝返回固定 `Tool access denied by policy`，不调用底层工具。
- OAuth client-credentials 连接器凭据（v0.32）：`agentx.oauth.enabled=true` 的显式 client 可按 `allowed-tools` 用 `grant_type=client_credentials` 取得 Bearer access token；token 只在内存缓存、按 `expires_in` 提前刷新，仅对列出的工具经 `DelegatedCredentialProvider` 提供；管理员可通过带 `X-AgentX-Admin-Key` 的 `POST /v1/oauth/clients/{name}/revoke` 调用 `revocation-uri` 并清空缓存。这是连接器共享身份，不是按用户授权。
- 验收脚本与真实环境状态（v0.33）：`scripts/acceptance-smoke.ps1` 用公共 HTTP API 完成一次真实服务的 token→session→run→events 验收并打印事件摘要；[验收运行手册](architecture/0035-acceptance-runbook.md) 记录本地自动化、Echo 回环 smoke 与真实 AgentScope/MCP/业务系统在线验收的步骤和当前阻塞（环境缺 `DASHSCOPE_API_KEY`、无真实 MCP/业务端点；Docker 引擎已恢复）。
- 模型成本估算（v0.34）：管理员可配置 `agentx.cost.currency` 与 `agentx.cost.models.<model>.input-per-million-tokens`/`output-per-million-tokens`；每个已配置模型在 `model.usage` 之后追加平台估算事件 `model.cost`（含模型名、币种、单价、token 数与 12 位小数的输入/输出/总估算成本）。未配置价格的模型不产生成本事件；这是可见性估算，不是账单、货币换算或费用控制。
- 官方 MCP SDK 本地协议验收（v0.35）：`acceptance/mcp-sdk` 用官方 TypeScript SDK 启动独立的 Streamable HTTP MCP 回环服务器，`scripts/verify-mcp-sdk-acceptance.ps1` 让真实 `McpConnector` 完成 `initialize`/`tools/list`/读工具与写工具调用；`sdk_echo`/`sdk_write_note` 的读/写分类来自平台配置。该验收通过 Node/npm 显式运行，**不是**默认 `mvn test` 的一部分，也不等同于真实外部 MCP 或真实模型验收。
- 成本配额（v0.36）：`agentx.limits.cost.max` / `agentx.limits.cost.window-hours` 按服务端主体、币种和 epoch 对齐的固定窗口累加 `model.cost.totalCost`；起始检查 `>= max` 返回 `429 Run cost quota exceeded`，每次成本事件后累计严格 `> max` 则当前 run 以同一固定错误失败（保留成本/usage 事件与部分回复）。计数存于新表 `agentx_cost_window`（schema V7），跨实例原子。
- OAuth token 响应边界加固（v0.37）：client-credentials token 响应改为异步请求 + 有界流式读取（64KiB 上限，请求超时覆盖响应头与响应体读取）；超限、超时、非 2xx 或读取失败在读取阶段即失败并返回空，不把无限 body 缓冲到内存、不记录响应正文。
- 按用户 OAuth 授权码连接（v0.38）：`agentx.oauth.authorization-code.providers[]` 显式配置授权码 + PKCE（S256）流程；宿主用 embed token 调 `/v1/oauth/user-connections/{provider}/authorize` 后把 provider 回跳的 `state`/`code` 在 `/complete` 提交；服务端用 Basic client auth 交换 access/refresh token，以 AES-256-GCM 加密存库（schema V8），按用户解析、过期前用 refresh_token 刷新，并支持按用户 `revoke`。不是共享 token：每次工具凭据来自该已认证用户的连接。
- OAuth 工具映射互斥（v0.39）：同时启用 client-credentials 与按用户 authorization-code 时，两种 provider 的 `allowed-tools` 不得重叠，否则启动失败，避免共享身份与用户身份择优歧义；刷新锁改为固定 64 条纹锁，不再按用户组合无限增长锁对象。
- 配额使用查询（v0.43）：`GET /v1/limits/current` 只按认证 embed token 的主体读取当前 epoch 对齐窗口的 run-start（limit/used/windowStart/windowEnd）、token 配额与成本配额（含币种）；`limit=0` 表示关闭，读取不消耗计数，不返回其他主体、用户 ID 或凭据。
- 按主体配额覆盖（v0.44）：`agentx.limits.overrides[]` 可按 tenant/workspace/agent/external-user 的任意非空维度收窄配额上限（`max-run-starts`、`max-tokens`、`max-cost`，null 继承、0 关闭）；窗口仍用全局配置，所有约束 AND 匹配，约束维度最多者优先、同分按配置顺序。覆盖结果同时作用于 run 起始/token 成本判定和 `GET /v1/limits/current` 的 limit。
- 审计 SIEM webhook 投递（v0.45）：`agentx.audit.siem` 配置固定 webhook；带 `auditor` 角色的 embed token 调 `POST /v1/audit/tool-calls/deliver`（沿用审计过滤/cursor），平台把一页 `jsonl` 元数据推送到 webhook 并返回 `{delivered, rows}` 与既有 next cursor 头；v0.53 起另支持内部调度与持久游标，手动接口本身仍无重试。
- 连接器策略快照与模拟（v0.46）：admin key 可 `GET /v1/connectors/access-policy` 读取当前启动时策略，或 `POST .../simulate` 对给定 scope/角色/access 只评估收窄策略；返回 `{allowed}` 且不触达工具/不改变决策，不评估连接器 allowlist、token 范围、审批或上游权限；无编辑/热加载 API。
- PostgreSQL 备份/恢复演练（v0.47）：`scripts/verify-postgres-backup-restore.ps1` 在一次性 PostgreSQL 16 容器上跑全量实库测试后执行 `pg_dump -Fc`，`pg_restore` 到新数据库 `agentx_restore`，比对 schema 版本（8）与全部 AgentX 表行数，随后清理容器；证明备份可恢复，不提供迁移 down/checksum。
- 浏览器嵌入 SDK（v0.48）：无依赖 ES module `embed-sdk/agentx-embed.mjs` 提供会话/run/cancel/events 请求、带 Bearer 的 SSE `streamRun`（`after` 续传）与 `waitForRun`；TypeScript 声明与 Node 内置测试一并提供。宿主后端仍负责签发短时 embed token，浏览器永不接触 admin key。
- 嵌入 SDK Node 宿主验收（v0.49）：`scripts/verify-embed-sdk-acceptance.ps1` 启动真实 Echo 服务，`embed-sdk/acceptance/node-host.mjs` 用 admin key 签发 embed token 后仅通过 SDK 完成 createSession → startRun → SSE → waitForRun → listEvents；实测 `run_a03d8c558eb846eaaaf9809f2afaac80` completed，`message.delta=4`，`AgentX echo: hello embed sdk`；这是第二个技术栈（Node）宿主的无头 API 验收。
- 嵌入 Web Component（v0.50）：`embed-sdk/agentx-chat.mjs` 自动注册 `<agentx-chat base-url token>`：shadow DOM 聊天框、安全 textContent 气泡、流式 delta、退订/取消、`agentx-event`/`run-complete`/`approval-requested`/`error` 事件；不包含审批 UI 或 iframe；jsdom 2 个测试通过。
- 管理运维指标快照（v0.51）：`GET /v1/admin/metrics`（admin key）返回 run/审批/工具事件聚合计数、session 数、跨窗口 run-start/token 用量、按币种成本累计、配额行数、OAuth 连接/state 数及 `generatedAt`；只读聚合，不含用户 ID、参数、结果或事件文本；是即时快照，不是时间序列或 Prometheus 端点。
- iframe 嵌入页（v0.52）：`embed-sdk/agentx-frame.html` 用 URL fragment（`base-url`/`token`/可选 `title`）初始化 `<agentx-chat>`，读取后立即 `history.replaceState` 清理 fragment；`agentx-frame-config.mjs` 校验 http(s) base-url/非空 token 且错误不泄露 token；不取代 CORS、真实浏览器或 UI 皮肤验收。
- 审计 SIEM 自动调度（v0.53）：`agentx.audit.siem.schedule.enabled=true` 配置 tenant/workspace/agent 与 `interval-ms`（默认 60s）后，内部单线程按 `(occurredAt, sequence, runId)` 升序读取同一作用域的审计元数据，每 tick 最多 `max-rows` 行；webhook 成功后才用 V9 `agentx_audit_siem_cursor` 持久化游标（条件 UPDATE 租约，多实例单执行者）；失败保留旧游标，下一 tick 可重试；**至少一次**投递（崩溃窗口可能重复，接收端去重）；无死信/回退/时间序列。
- Prometheus 指标抓取（v0.54）：admin-key `GET /v1/admin/metrics/prometheus` 把同一运维快照渲染为 Prometheus text 0.0.4（`agentx_runs`/`agentx_tool_events`/`agentx_approvals` 标签计数、`agentx_sessions`、`agentx_run_starts_used_total`、`agentx_tokens_used_total`、`agentx_cost_used_total{currency}`、`agentx_quota_window_rows`、OAuth 计数和生成时间）；每次抓取即时查询数据库，不是内置历史时序存储；标签值转义，admin key/非 CORS。
- 多人审批门槛（v0.55）：`agentx.approval.required-approvals`（默认 1，1..10）允许要求 N 个不同 externalUserId 的批准票；票持久化到 V10 `agentx_tool_approval_vote`，达到门槛才 APPROVED 并写一次 `approval.decided`，任何合格审批人拒绝立即 REJECTED；`ToolApprovalView` 追加 `approvalsReceived`/`requiredApprovals`；没有顺序链/条件批准。
- 迁移脚本 SHA-256 校验（v0.56）：V11 `agentx_schema_migration_history` 记录每个已应用脚本的规范化（LF）SHA-256；启动与每次迁移后核对/补齐缺失记录，已记录但校验和不匹配立即拒绝启动；不提供 down migration、签名或防恶意 DBA，也不是零停机迁移。
- 嵌入 SDK 审批辅助方法（v0.57）：`AgentXEmbedClient` 增加 `listApprovals`、`listPendingApprovals`（解包 `X-AgentX-Approval-Next-Cursor` 到 `{items,nextCursor}`）、`approve`、`reject`、`decideBatch`；只封装既有公开审批 API，不绕过 approver 角色/scope/四眼/quorum；Node 测试从 8 增至 9。
- 嵌入 token 角色目录（v0.58）：管理员可配置 `agentx.security.allowed-roles`（最多 64 个唯一合法角色，空=兼容旧行为）；非空时签发 embed token 若请求了目录外角色返回 400；admin-key `GET /v1/admin/roles` 返回 `{restricted,roles}`。只限制新签发，不授予角色，不改变既有 token/权限校验；v0.72 起还会在启动时校验连接器静态 `allowed-roles` 是否属于目录。
- Web Component 主题皮肤（v0.59）：`<agentx-chat theme="light|dark|auto">`；默认 light，dark 显式双主题，auto 跟随 `prefers-color-scheme`；全部颜色走 `--agentx-chat-*` CSS 变量、保留 `part` 皮肤挂点，文本仍只走 `textContent`；jsdom 3 个组件测试（含主题变量/观察属性）。
- 审批决定理由（v0.60）：approve/reject 可选 body `{"reason":"..."}`，批量项可带 `reason`；理由 trim、最多 500 字符、空白视为 null；V12 将最终理由存 `agentx_tool_approval.decision_reason`，多审批票理由存 `agentx_tool_approval_vote.reason`；`ToolApprovalView` 追加 `decisionReason`；不改审批授权/四眼/quorum/事件字段。
- SDK 传递审批理由（v0.61）：`AgentXEmbedClient.approve`/`reject` 支持可选第三参 `{reason}`，省略时仍发送无 body 的兼容请求；`decideBatch` 类型允许每个 decision 带 `reason`；`ToolApprovalView` 类型补 `decisionReason: string | null`。只转发纯文本，服务端仍执行 v0.60 的 strip/500 字符与全部审批授权。
- 真实无头浏览器验收（v0.62）：`scripts/verify-browser-embed-acceptance.ps1` 启动真实 Echo 服务、临时 SQLite、允许 CORS 的临时静态 origin 和无头 Edge/Chrome；页面经 fragment 接收短时 embed token 后清除 URL，由 SDK 完成 session→run→SSE→waitForRun→events，再由 `<agentx-chat theme="dark">` 提交消息并验证 `agentx-run-complete`、两个气泡、回复和 `--agentx-chat-bg=#111827`。同时修复 `AgentXEmbedClient` 保存 fetch 为方法导致真实浏览器 `Illegal invocation` 的 bug（现包成箭头函数）。无头 Windows 实测通过：SDK run `run_389b08a0fca849a7bdbaa355a12437fb`，chat run `run_d4dc5d8651044ab6abf30d90247a3067`，`message.delta=4`、`lastSequence=7`。仅 smoke，不是跨浏览器矩阵、iframe 沙箱或可访问性验收。
- 真实浏览器 iframe 嵌入 smoke（v0.63）：同一无头 Edge 验收再加载 `agentx-frame.html#base-url&token&title` iframe，验证 iframe fragment 在渲染后被清空、`<agentx-chat>` 得到 fragment title、经 iframe 内聊天组件发消息并收到 `agentx-run-complete`/正确回复/气泡；随后移除 iframe。实测 SDK `run_15acc7def703447a9fb878ca194b54bd`、chat `run_e2b19a5318c5429db7bef4fd24995996`、iframe `run_52198b7810714ee5b2c0ce81c27b774c`。仍不是带严格 sandbox/CSP 的安全验收或可访问性验收。
- 审批投票历史查询（v0.64）：`GET /v1/runs/{runId}/approvals/{approvalId}/votes` 返回已记录的 quorum 票 `{approverExternalUserId, decidedAt, reason}`（按时间/用户排序）；沿用 run 归属/scope 的审批可见性（owner 或同 scope approver），未知/不匹配/越权 404。只读，不暴露审批 arguments 或新事件，不改既有 reason 存储/四眼/quorum 权限。
- SIEM 游标状态与手动重放（v0.65）：admin-key `GET /v1/admin/audit/siem` 返回 `{enabled,scheduleEnabled,cursorPresent,leaseActive,leaseUntil,updatedAt}`（不含 webhook URL/token/审计行）；`POST /v1/admin/audit/siem/replay` 仅在无活跃调度租约时清空 V9 游标（否则 409），下一次调度从最早事件按至少一次语义重投，可能重复已投递元数据；不触达 webhook、不新增表/事件/死信队列。
- 指标阈值告警评估（v0.66）：admin-key `GET /v1/admin/metrics/alerts` 以当前 `RuntimeMetricsSnapshot` 评估 `agentx.alerts.failed-runs-threshold`/`failed-tool-events-threshold`/`pending-approvals-threshold`（null=关闭、0=超过 0 就告警、负数启动失败），返回仅包含超阈规则的 `{generatedAt,alerts:[{name,value,threshold}]}`。只读拉取快照，不存储告警历史、不主动推送、不含用户或事件内容。
- 手动告警 webhook 投递（v0.67）：配置 `agentx.alerts.webhook.enabled=true` + 固定 `url`/可选 `bearer-token`/`request-timeout-ms`（100..60000）后，admin-key `POST /v1/admin/metrics/alerts/deliver` 把当前 `RuntimeAlertView` JSON 同步 POST 到 webhook；无触发规则时不联系外网并返回 `{delivered:false,alerts:0}`，成功返回 `{delivered:true,alerts:N}`，非 2xx/IO/超时固定 500。无调度/重试/去重/历史，重试可能重复；配置禁用时路由不存在。
- admin key 轮换验证（v0.68）：`agentx.security.admin-verification-keys`（`AGENTX_ADMIN_VERIFICATION_KEYS`，逗号分隔）接受旧 admin key 作为**仅验证**凭据；`agentx.security.admin-key` 仍为当前 key；所有 key 至少 24 字符、不得重复，非法配置启动失败。移除旧验证 key 后旧 key 立即失效；没有 KMS、自动轮换、按角色管理员或 token 撤销列表。
- 定时告警 webhook（v0.69）：开启 `agentx.alerts.webhook.enabled=true` 后可再设 `schedule.enabled=true` 与 `schedule.interval-ms`（1000..86400000，默认 60000）；单线程固定延迟每次重新评估，有告警才 POST 同一 `RuntimeAlertView`，失败仅日志并在下一 tick 重试。无去重/历史/持久队列，持续告警或实例重启后可能重复，无调度时仍可手动 deliver。
- 模型成本汇总查询（v0.70）：admin-key `GET /v1/admin/costs/summary?from=&to=` 对 `[from,to)` 内 `model.cost` 事件按 `(modelName,currency)` 汇总事件数、输入/输出 token、输入/输出/总成本及币种合计；窗口最长 31 天，非 ISO/反向/超窗/超过 100000 条返回 400；只读已记录估算成本，不是供应商账单、对账文件或用户级费用。
- 供应商结算 CSV 对账脚本（v0.71）：`scripts/reconcile-model-costs.ps1` 读取 admin 成本汇总或 `-SummaryFile` 与含 `modelName,currency,totalCost` 的 CSV 逐 `(model,currency)` 比较，容差默认 0.000001；全部在容差内输出 `RECONCILIATION PASSED`/exit 0，不符输出 `DIFF` 行与 exit 1；只读、非环回 BaseUrl 必须 https、admin key 可用 env 且不打印，不自动调整平台成本。
- 连接器角色目录校验（v0.72）：当 `agentx.security.allowed-roles` 非空时，HTTP 手写 tools/write-tools、OpenAPI/OpenAPI-write 导入配置与 MCP servers 的 `allowed-roles` 也必须全部在目录内；否则启动失败，并给出配置位置。目录空值时保持不限制；不改变运行时授权顺序。
- 会话列表分页（v0.73）：`GET /v1/sessions?limit=&cursor=` 按当前 embed token 的 tenant/workspace/agent/externalUserId 精确作用域列出会话（updatedAt DESC、sessionId DESC），limit 默认 50、1..200，`X-AgentX-Session-Next-Cursor` 响应头提供 keyset 续页；越权会话不返回，非法 cursor/limit 400。仅新增只读列表/CORS exposed 头，不新增表/迁移。
- 嵌入 SDK 会话列表（v0.74）：`AgentXEmbedClient.listSessions({limit?,cursor?}={})` 调 `GET /v1/sessions`，返回 `{items,nextCursor}`，把 `X-AgentX-Session-Next-Cursor` 映射为 `nextCursor`（末页 null）；仅发送 caller 的 embed token、可选非空 query，不绕过服务端作用域/limit/cursor 校验。同步 `.d.ts`/SDK README/Node 测试；不新增服务端字段或表。
- Web Component 会话续接（v0.75）：`<agentx-chat session-id="...">` 可作为初始会话 ID（trim 后使用）；有值时首条消息直接 `startRun`，不调用 `createSession`；`newSession()` 清除该属性并回到新建；发送中不接受属性切换。仍由服务端 Bearer 作用域校验，不新增服务端 API/表。
- 浏览器验收覆盖会话列表（v0.76）：真实无头 Edge/Chrome 的 SDK 流程在 `listEvents` 后调用 `listSessions({limit:50})`，确认返回创建会话并读取 CORS exposed cursor；通过输出新增 `sessionsListed=true`。实测 SDK `run_1fd3a5caf88044f39fb6f60c161fd750`、chat `run_e8efc104e0be4843b19eb84b7a169e1e`、iframe `run_e87d9dda05f44380b6def74c405ce297`，`lastSequence=7`、theme `#111827`。
- 访问策略角色目录校验（v0.77）：当 `agentx.security.allowed-roles` 非空时，`agentx.connectors.access-policy.rules[].roles` 中的角色也必须在目录内，否则启动失败并指出规则位置；空目录保持不限制。只增加配置一致性校验，不改变策略判定、角色门/allowlist/审批或运行时授权顺序。
- Web Component 基础可访问性语义（v0.78）：`<agentx-chat>` 的 chat 区块加 `role="region"`/`aria-labelledby`/`aria-busy`；标题有 id 供 region 引用；messages 保留 `role="log"`/`aria-live="polite"` 并加 `aria-relevant="additions text"`；actions 组有 `aria-label`；按钮/textarea 加 `:focus-visible` outline；发送期间 `aria-busy=true`，完成/失败后恢复 false。仅为 jsdom 语义断言，不是完整键盘/屏幕阅读器/对比度或浏览器可访问性审计。
- 浏览器验收基础可访问性语义（v0.79）：真实无头 Edge/Chrome 验收检查 chat 的 region/aria-labelledby 标题、log/live/relevant、status、textarea/actions label、发送期 aria-busy true→false，输出 `a11ySemantics=true`；实测 SDK `run_4a4f08d7d2d64612bcf734b1580d6dbb`、chat `run_2b731a3b7bcb44ada147d5ac4f14916c`、iframe `run_309b2750ff5e44dfb3dcb1a6c90719fe`，`lastSequence=7`、`sessionsListed=true`。仍非完整可访问性验收。
- 会话运行列表分页（v0.80）：embed token 可 `GET /v1/sessions/{sessionId}/runs?limit=&cursor=` 列出当前主体拥有的会话下 run，按 `(createdAt DESC, runId DESC)` keyset；limit 默认 50、1..200，`X-AgentX-Run-Next-Cursor` 续页（CORS 暴露），非 owner/未知会话 404、非法 cursor/limit 400；返回既有 `RunView[]`，不返回 input/prompt/参数/结果。
- 嵌入 SDK 运行列表（v0.81）：`AgentXEmbedClient.listRuns(sessionId, {limit?,cursor?}={})` 调 `GET /v1/sessions/{sessionId}/runs`，返回 `{items,nextCursor}`，把 `X-AgentX-Run-Next-Cursor` 映射为 `nextCursor`（末页 null）；sessionId 进行 URL 编码，可选 query 仅非空时加入，不绕过服务端 owner/limit/cursor 校验。同步 `.d.ts`/SDK README/Node 测试；不新增服务端字段或表。
- 浏览器验收覆盖运行列表（v0.82）：真实无头 Edge/Chrome 验收在 listSessions 后调用 `listRuns(session.sessionId,{limit:50})`，断言包含刚创建的 runId 并输出 `runsListed=true`；实测 SDK `run_6807049e50664a76b859cae9f0779b36`、chat `run_809e7325435d4456af93d42e968f24f5`、iframe `run_e203c7c59dd44dfa87d6c812a3bcb57c`，`lastSequence=7`、`sessionsListed=true`、`a11ySemantics=true`。
- 嵌入 SDK 审批投票历史（v0.83）：`AgentXEmbedClient.listApprovalVotes(runId, approvalId)` 调 `GET /v1/runs/{runId}/approvals/{approvalId}/votes`，只发送 caller embed token，返回 `{approverExternalUserId, decidedAt, reason}[]`（服务端 owner/同 scope approver 鉴权不变）；同步 `.d.ts` 的 `ApprovalVoteView` 和 Node 测试。无服务端/表/迁移变化。
- 嵌入 SDK 当前配额查询（v0.84）：`AgentXEmbedClient.getCurrentLimits()` 调 `GET /v1/limits/current`，返回 `{runStarts,tokens:{limit,used,windowStart,windowEnd},cost:{currency,limit,used,windowStart,windowEnd}}`；只读取当前 bearer 主体窗口，不消费计数、不返回身份/token，不改变配额。同步 `.d.ts` 的 `QuotaWindowLimit`/`QuotaCostLimit`/`CurrentLimitsView` 与 Node 测试。
- 嵌入 SDK 用户 OAuth 连接辅助（v0.85）：新增 `listUserConnections()`、`startUserAuthorization(provider)`、`completeUserAuthorization(provider,{state,code})`、`revokeUserConnection(provider)`，只调既有 `/v1/oauth/user-connections` 公开路由并携带 caller embed token；返回连接状态/授权 URL/state/过期时间（不含 token）。provider 要 encodeURIComponent；不新增服务端/表/迁移，不改变 PKCE/state 消费/scope 或连接授权语义。
- 嵌入 SDK 审计查询辅助（v0.86）：新增 `listAuditToolCalls({limit?,runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?})` → `{items,nextCursor}`（游标取 `X-AgentX-Audit-Next-Cursor`），以及 `summarizeAuditToolCalls({runId?,externalUserId?,toolName?,eventType?,from?,to?})`，只调现有公开审计查询端点并使用 caller token；服务端仍要求 `auditor` 角色/签名 scope，不返回参数/结果/模型文本，不新增服务端/表/迁移。
- MCP 工具目录显式刷新（v0.87）：admin-key `POST /v1/admin/connectors/mcp/refresh` 重新连接已配置的 MCP 服务器、重新 `initialize`/`tools/list` 并在全部成功后原子替换 `McpConnector` 工具快照；返回 `{refreshed:true,servers,readOnlyTools,writeTools}`（只计数）。失败保留旧快照并固定 `500 MCP tool refresh failed`，无 admin key/未启用 MCP 分别 401/404；仍按既有 `allowed-tools`/`read-only-tools`/scope/角色/审批，不新增动态 `tools/list_changed` 通知处理、不编辑配置、不调用工具。
- MCP 工具目录定时刷新（v0.88）：在 MCP enabled 时可设 `agentx.connectors.mcp.refresh.enabled=true` 与 `refresh.interval-ms`（1000..86400000，默认 60000）；daemon 固定延迟定时调用同一 `McpConnector.refreshTools()`，失败仅记录异常类名并等下一 tick，`close` 取消。无持久队列/去重/通知推送；配置修改仍需重启，刷新失败保留旧快照；无新 HTTP 路由/表/迁移。
- 嵌入 SDK 审计导出辅助（v0.89）：`exportAuditToolCalls({format?,maxRows?,runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?})` 调 `GET /v1/audit/tool-calls/export`，按文本返回 `{text,contentType,nextCursor}`（游标取 `X-AgentX-Audit-Next-Cursor`），不强制 JSON 解析 CSV/JSONL；只发 caller token，auditor 角色/scope、公式中和/转义及 next cursor 由服务端执行，无服务端/表/迁移变化。
- MCP 刷新状态只读查询（v0.90）：admin-key `GET /v1/admin/connectors/mcp/status` 返回当前快照的 `servers/readOnlyTools/writeTools` 计数、`lastAttemptAt/lastSuccessAt/lastFailureAt` 与最近失败异常类名 `lastError`（成功清空）；只读取内存快照，不触发刷新、不返回 server/tool 名或上游错误；无 connector 404、无/错 key 401。
- 配额配置只读查询（v0.91）：admin-key `GET /v1/admin/limits` 返回基础 `runStarts`/`tokens`/`cost` 限额与窗口、功能币种及配置顺序的按主体覆盖 `overrides`（scope 字段 + maxRunStarts/maxTokens/maxCost，可空表示继承）；只读启动配置，不返回当前使用量/调用者身份/token，不修改或重置配额；admin key only、无 CORS。
- 聊天组件键盘取消（v0.92）：`<agentx-chat>` 的消息 textarea 增加 `aria-keyshortcuts="Escape"`；sending 时按 Escape 调用既有 `cancel()` / `cancelRun(runId)`，非 sending 不处理，Enter/Shift+Enter 行为不变；不绕过取消、权限或 SSE 语义，不新增服务端/表/迁移。
- MCP 工具目录只读查询（v0.93）：admin-key `GET /v1/admin/connectors/mcp/tools` 返回当前发布快照的 `[{serverName,toolName,readOnly}]`（顺序同已发布的 server/read-only/写工具快照）；只读、不返回 schema/描述/调用结果/配置，不触发刷新或工具调用；无 connector 404、无/错 key 401，不新增服务端/表/迁移。
- 嵌入签名密钥环只读查询（v0.94）：admin-key `GET /v1/admin/embed-keys` 返回 `{activeKeyId, verificationKeyIds}`（仅公开 key id，按配置顺序且不含 active key）；不返回签名 secret/token，不签发/验证/轮换，只读当前内存 key ring；admin key only、无 CORS，不新增表/迁移。
- 嵌入 SDK SIEM 审计投递辅助（v0.95）：`deliverAuditToolCalls({runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?})` POST `/v1/audit/tool-calls/deliver`（无 body，仅 query）并返回 `{delivered,rows,nextCursor}`（nextCursor 取 `X-AgentX-Audit-Next-Cursor`）；只发 caller token，需 auditor 角色/服务端 scope；不自动翻页/重试、不新增服务端/表/迁移。
- admin key 验证环计数查询（v0.96）：admin-key `GET /v1/admin/admin-keys` 返回 `{acceptedKeyCount,verificationKeyCount}`（含 active 的总接受 key 数与额外旧验证 key 数）；只返回计数，不返回 key 值/摘要/id 或验证结果，不新增/轮换/撤销 key；admin key only、无 CORS，无表/迁移。
- SIEM 调度运行态只读查询（v0.97）：admin-key `GET /v1/admin/audit/siem/runtime` 返回 `{scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastRows,lastLeaseSkipped}`；`lastError` 仅最近失败异常类名，`lastLeaseSkipped` 表示最近 tick 因租约被其他实例持有而跳过；只读内存态，不触发投递/webhook、不返回 URL/token/审计行，不是持久队列/历史。
- Edge/Chrome 双浏览器 smoke（v0.98）：同一份当前 0.97.0 服务构建先后用真实无头 Edge 与 Chrome 运行 `verify-browser-embed-acceptance.ps1`（`-BrowserPath` 指定 Chrome），两者均 `BROWSER SDK ACCEPTANCE PASSED`，覆盖 SDK session/run/SSE/run list、`<agentx-chat>` 暗色主题、iframe 及 `a11ySemantics=true`；仍是 Chromium Edge/Chrome 的 smoke，不是完整跨浏览器矩阵或严格 sandbox/CSP 验收。
- 双浏览器验收包装脚本（v0.99）：新增 `scripts/verify-browser-embed-acceptance-matrix.ps1`，依次用显式 Edge/Chrome 路径运行既有单浏览器脚本、各自写 `target/browser-acceptance-matrix-{edge,chrome}.log`，两次都必须出现 `BROWSER SDK ACCEPTANCE PASSED` 后才输出 `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`；不改变底层验收内容/临时资源清理，不是新浏览器支持。
- 告警 webhook 调度运行态只读查询（v0.100）：admin-key `GET /v1/admin/metrics/alerts/runtime` 返回 `{webhookEnabled,scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastDelivered,lastAlerts}`；错误仅异常类名，成功清空；只读内存态，不触发投递/webhook、不返回 URL/token/告警 payload，不是持久队列/历史。
- 告警配置只读查询（v0.101）：admin-key `GET /v1/admin/metrics/alerts/config` 返回 `{failedRunsThreshold,failedToolEventsThreshold,pendingApprovalsThreshold,webhookEnabled,webhookUrlConfigured,webhookRequestTimeoutMs,webhookScheduleEnabled,webhookScheduleIntervalMs}`；只读启动配置，只显示 URL 是否已配置，不返回 webhook URL/bearer token 或告警 payload，不投递/不改阈值。
- MCP 刷新调度配置只读查询（v0.102）：admin-key `GET /v1/admin/connectors/mcp/schedule` 返回 `{mcpEnabled,refreshEnabled,refreshIntervalMs,schedulerPresent}`；只读启动配置/scheduler 是否注册，不返回 server/tool 名、不触发刷新、不修改调度，不新增表/迁移。
- iframe session-id 续接（v0.103）：`agentx-frame-config.mjs` 从 fragment 读取可选 `session-id`（trim，非空时 ≤160 字符），`agentx-frame.html` 清除 fragment 后把该属性设置到 `<agentx-chat>`，首条消息复用该会话而不新建；真实无头 Edge/Chrome iframe smoke 校验组件 session-id 与 `frameRun.sessionId` 均与创建会话一致。
- iframe theme 透传（v0.104）：`parseFrameConfig` 读取可选 `theme`，仅接受 `light|dark|auto`，非法值抛安全错误；`agentx-frame.html` 把该属性设置到 `<agentx-chat>`；真实 Edge/Chrome iframe smoke 校验 `theme=dark` 与 computed `--agentx-chat-bg=#111827`。
- OAuth 配置只读目录（v0.105）：admin-key `GET /v1/admin/oauth/configuration` 返回 `{sharedClientsEnabled,sharedClients[],userAuthorizationEnabled,userProviders[]}`；仅 name/allowedTools/scopes、URI 是否配置布尔、超时/expiry skew，不返回 clientId/secret/token URI 原文，不触发 OAuth 请求或变更配置。
- 真实浏览器 Accessibility 树 smoke（v0.106）：`browser-host.mjs` 通过 CDP `Accessibility.getFullAXTree` 断言 `<agentx-chat>` 暴露 `region`/"Browser acceptance"、`log`、`status`、`textbox`/"Message"、`button`/"Send" 与 `button`/"New"；Edge/Chrome 验收输出 `axTreeSemantics=true`。仍不等同完整可访问性审计（未覆盖屏幕阅读器/键盘矩阵/WCAG）。
- OAuth token 缓存状态只读查询（v0.107）：admin-key `GET /v1/admin/oauth/token-cache` 返回 `{enabled,clientCount,cachedClientCount,clients:[{name,cached,expiresAt,refreshAt}]}`；只读共享 client 内存缓存元数据，不返回 access token/secret，不触发获取/刷新/撤销，不改缓存。
- admin 数据库健康检查（v0.108）：admin-key `GET /v1/admin/health/database` 执行只读 `SELECT 1` 探测，返回 `{reachable,checkedAt}`；可达 200、不可达 503（不暴露驱动/异常/凭据），无/错 admin key 401；无写操作/表/迁移。
- HTTP 连接器工具目录只读查询（v0.109）：admin-key `GET /v1/admin/connectors/http/catalog` 返回 `{enabled,readToolNames,writeToolNames,readOpenApi:[{name,allowedOperationIds}],writeOpenApi:[...]}`；只暴露配置工具/OpenAPI 源名称与 allowlist operation id，不返回 URL/header/credential/schema/scope，不触发连接器或修改配置。
- SIEM 调度配置只读查询（v0.110）：admin-key `GET /v1/admin/audit/siem/schedule` 返回 `{enabled,scheduleEnabled,intervalMs,maxRows,requestTimeoutMs,webhookUrlConfigured,tenantConfigured,workspaceConfigured,agentConfigured,schedulerPresent}`；只返回配置与布尔值，不返回 webhook URL/token 或 tenant/workspace/agent ID，不触发投递或修改调度。
- OAuth 用户连接聚合摘要（v0.111）：admin-key `GET /v1/admin/oauth/user-connections/summary` 返回 `{enabled,totalConnections,providers:[{provider,connections}]}`，按 provider 聚合排序；只返回计数，不含 principal/externalUserId、token 或连接明细；不触发 OAuth 或修改连接。
- iframe 高度通知（v0.112）：`agentx-frame.html` 在 iframe 内用 `ResizeObserver` 监听内容并在高度变化时 `postMessage({type:"agentx-frame:resize",height}, "*")`；只含正整数高度，不含 token/内容。宿主需校验 `event.source` 与 `event.origin` 后自行调整 iframe；组件不会自动改父页面。真实 Edge/Chrome iframe smoke 均收到非零高度并输出 `resizeReported=true`。
- iframe host helper（v0.113）：新增 `embed-sdk/agentx-frame-host.mjs` 的 `attachAgentXFrame(iframe,{baseUrl,token,title?,sessionId?,theme?,frameUrl?})`；复用 `parseFrameConfig` 校验并设置去 token 的 fragment URL，监听同源/同 source 的 `agentx-frame:resize` 并设置 `iframe.style.height`，返回 cleanup；无效配置不设置 src，不自动泄露 token。
- iframe host helper 浏览器验收（v0.114）：真实 Edge/Chrome 浏览器验收改用 `attachAgentXFrame` 配置 iframe，校验 helper 设置 fragment 后收到 resize 并写入正高度，同时验证 foreign-origin resize 不生效；结果追加 `hostHelperResize=true`。
- iframe host helper 跨源 origin（v0.115）：`attachAgentXFrame` 新增可选 `frameOrigin`（须精确 http(s) origin，缺省为宿主当前 origin），只接受该 origin 的 resize 消息，支持 iframe 静态资源托管在与宿主不同 origin 的场景。
- iframe TypeScript 类型声明（v0.116）：新增 `agentx-frame-config.d.mts` 与 `agentx-frame-host.d.mts`，为 `parseFrameConfig`、`AgentXFrameConfig`、`AgentXFrameTheme`、`AgentXFrameConfigError`、`AttachAgentXFrameOptions`、`attachAgentXFrame` 提供类型；`tsc 5.9.3 --strict --module NodeNext` 临时校验通过（未改 Node/Maven 测试计数）。
- embed SDK NodeNext 类型声明兼容（v0.117）：主 SDK 声明文件由 `agentx-embed.d.ts` 改名为 `agentx-embed.d.mts`（与 `agentx-embed.mjs` 匹配），修复 NodeNext 下 `TS7016` 无法解析声明；tsc 5.9.3 strict NodeNext 导入构造校验通过。
- `<agentx-chat>` 类型声明（v0.118）：新增 `agentx-chat.d.mts`，声明 `AGENTX_CHAT_TAG`、`AgentXChatElement`（`newSession`/`cancel`/`sendMessage`）、`registerAgentXChat(target?)`，并扩展全局 `HTMLElementTagNameMap['agentx-chat']`；tsc 5.9.3 strict NodeNext 校验通过。
- `<agentx-chat>` 类型化事件（v0.119）：`agentx-chat.d.mts` 新增 `AgentXRunStartedDetail`、`AgentXChatErrorDetail`、`AgentXChatEventMap`（run-started/run-complete/run-terminal/agentx-event/approval-requested/error）与 `addEventListener`/`removeEventListener` 重载；只增强 TypeScript，运行时不变。
- 当前边界文档校正（v0.120）：刷新 README “当前边界” 中的过时陈述（真实模型已在线验收、成本汇总/对账/告警、审批理由与多人票数门槛、SIEM 游标重放、MCP 手动/定时刷新、嵌入 SDK/Web Component/iframe 与类型声明、已有限流/配额），保留尚未完成边界；无代码/测试/API/DB 变更。
- 管理员应用信息（v0.121）：admin-key-only `GET /v1/admin/info` 返回 `{version,javaVersion,startedAt,uptimeSeconds,checkedAt}`；版本取 JAR manifest 实现版本（缺失为 `unknown`），不含密钥/环境/路径/主机细节；无/错 key 401，不开放 CORS，无写入/表/迁移/事件。
- admin 全局工具调用审计聚合（v0.122）：admin-key-only `GET /v1/admin/audit/tool-calls/summary` 跨全部 tenant/workspace/agent 聚合同时间段内的工具生命周期事件；`from`/`to` 必填、`[from,to)` 最长 31 天；可再用 `runId`/`externalUserId`/`toolName`/`eventType` 收窄；只返回事件总数/分类型数与按 `(totalEvents DESC, toolName ASC)` 的 `tools[]` 计数，不返回事件行/用户标识/参数/结果/错误/模型文本，无新表/迁移/事件。
- Prometheus 应用版本信息（v0.123）：`GET /v1/admin/metrics/prometheus` 新增 `agentx_app_info{version="..."} 1`，version 复用 `ApplicationBuildInfo.version()`（JAR manifest Implementation-Version，缺失 `unknown`）；沿用 admin key、无 CORS、`Cache-Control: no-store`，不新增数据库查询/表/迁移/事件。
- admin 聚合健康（v0.124）：admin-key-only `GET /v1/admin/health` 复用数据库 `SELECT 1` 探测并返回 `{databaseReachable,version,checkedAt}`；可达 200、不可达 503（不返回驱动/异常/连接串/凭据），无/错 key 401、不开放 CORS；无写入/表/迁移/事件，不替代 `/v1/admin/health/database` 的数据库专用探针或外部 SLA。
- Prometheus 版本指标接线测试（v0.125）：`AdminMetricsControllerTest` 断言 scrape 响应包含 `agentx_app_info{version=<ApplicationBuildInfo.version()>} 1`，确认控制器与 manifest 版本接线；仅测试与文档，不改运行时/实例行为、表或迁移。
- `<agentx-chat>` 输入法组合态（v0.126）：消息输入框 keydown 在 `event.isComposing || event.keyCode === 229` 时直接返回，不触发 Enter 发送、不 preventDefault；组合结束后普通 Enter 仍发送，Escape 取消逻辑不变。仅前端组件与 Node 测试，无服务端/API/DB 变化。
- Prometheus 应用启动时间/uptime（v0.127）：`GET /v1/admin/metrics/prometheus` 新增 `agentx_app_started_timestamp_seconds <启动 Unix 秒>` 与 `agentx_app_uptime_seconds <至今秒数>`（基于控制器启动时 Clock，非负整数秒）；仍 admin key/no-store，无新表/迁移/事件。
- `<agentx-chat>` 错误气泡提示（v0.128）：错误气泡调用 `setAttribute('role','alert')`，保留既有文本安全/状态文本/`agentx-error` 事件；仅前端组件与 Node 测试，无服务端/API/DB 变化。
- admin 观测验收脚本（v0.129）：新增 `scripts/verify-admin-observability.ps1 -ServerJar <jar>`，启动真实 JAR + 临时 SQLite，实际请求 `/v1/admin/health`、`/v1/admin/info`、`/v1/admin/metrics/prometheus`，断言数据库可达、manifest 版本、app_info/uptime/start timestamp 与无 key 401；输出不含 admin key/token，finally 停止服务并清理临时 DB。
- iframe host helper 高度上限（v0.130）：`attachAgentXFrame` 新增可选 `maxHeight`（正整数，默认 100000），把 resize 高度夹在 `maxHeight` 内；非法 maxHeight 在设置 src 前抛 `AgentXFrameConfigError`。同步 `.d.mts` 与 jsdom 测试，Node 仍 23。
- `<agentx-chat>` 流式自动滚动（v0.131）：每个 `message.delta` 追加文本后与最终回复写入后都把消息区滚动到最新内容（`scrollTop=scrollHeight`）；仅前端组件/Node 测试，无服务端/API/DB 变化。
- admin 全局工具调用审计列表（v0.132）：admin-key-only `GET /v1/admin/audit/tool-calls` 跨全部 tenant/workspace/agent 返回工具生命周期元数据（既有 7 字段，不含参数/结果/错误/模型文本）；`limit` 默认 100、范围 1–500，按 `(occurredAt DESC, sequence DESC, runId DESC)` 排序，`X-AgentX-Audit-Next-Cursor` keyset 翻页；可用 `runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to` 收窄。
- admin 全局工具调用审计导出（v0.133）：admin-key-only `GET /v1/admin/audit/tool-calls/export` 沿用全局列表 filters，`format` 默认 csv/可 jsonl，`maxRows` 默认 1000、范围 1–5000，既有 7 字段元数据导出；附件/no-store/nosniff、CSV 公式中和与 JSONL 等价，游标复用 `X-AgentX-Audit-Next-Cursor`；不新增表/迁移/事件。
- 拥有者会话重命名（v0.134）：`POST /v1/sessions/{sessionId}/rename`（embed bearer）仅按认证主体精确 tenant/workspace/agent/externalUserId 归属；body `{title}` trim 后非空且 ≤200，更新 title/updatedAt 且保留 context/createdAt；空白或超长 400，非所有者/不存在 404；新增 `SessionRepository.updateTitle` 供内存/JDBC 实现，不改 schema/事件。
- 嵌入 SDK `renameSession`（v0.135）：`AgentXEmbedClient.renameSession(sessionId, title)` 只 POST 既有 `/v1/sessions/{sessionId}/rename`，发送 caller embed bearer 与 `{title}`（不 trim/不截断，服务端约束不变），返回 `SessionView`；`.d.mts` 同步，仅 SDK/Node 测试/文档。
- `<agentx-chat>.renameSession`（v0.136）：组件方法 `renameSession(title): Promise<SessionView>` 只用当前 `_sessionId`（或 `session-id` 属性回退）调用 SDK，名字/标题仍由服务端校验；无活动会话时 reject `No active session`，成功后返回更新后的会话并保留 session id。`.d.mts` 同步，Node 仍 23。
- 真实浏览器会话重命名 smoke（v0.137）：`browser-host.html` 在既有真实 headless 流程中补 SDK `renameSession` 与 `<agentx-chat>.renameSession` 的 trim 标题/持久化断言，报告 `sdkRenamed=true`、`chatRenamed=true`；用 0.136 JAR 实跑 `BROWSER SDK ACCEPTANCE PASSED`，无服务端/API/DB 改动。
- Prometheus JVM heap 指标（v0.138）：`GET /v1/admin/metrics/prometheus` 新增 `agentx_jvm_heap_used_bytes`（`Runtime.totalMemory()-freeMemory`）与 `agentx_jvm_heap_max_bytes`（`Runtime.maxMemory`），非负整数 gauge，仍 admin key/no-store，无新表/迁移/事件。
- admin 观测脚本补 heap/响应头验收（v0.139）：`verify-admin-observability.ps1` 增加 Prometheus `text/plain` Content-Type、`Cache-Control: no-store`、非负 heap used 与正 heap max 断言，输出 `prometheusJvmHeap=true` / `prometheusCacheControl=no-store`；0.138 JAR 实跑通过，无服务端代码改动。
- Prometheus JVM 线程/类加载指标（v0.140）：新增 `agentx_jvm_threads_live`、`agentx_jvm_threads_peak`、`agentx_jvm_classes_loaded` 三个正整数 gauge，来自 ThreadMXBean/ClassLoadingMXBean；仍 admin key/no-store，无新表/迁移/事件。
- admin 观测脚本补线程/类加载验收（v0.141）：`verify-admin-observability.ps1` 增加 threads live/peak 与 classes loaded 为正整数的断言，输出 `prometheusJvmThreads=true` / `prometheusJvmClasses=true`；0.140 JAR 实跑通过，无服务端代码改动。
- admin 观测脚本补全局审计端点验收（v0.142）：实服务脚本验证 admin-key `/v1/admin/audit/tool-calls` 返回空数组、`/summary` 在时间窗内 totalEvents=0、`/export?format=csv` 返回安全 CSV 头；输出 `adminAuditListed=true` / `adminAuditSummarized=true` / `adminAuditExported=true`；0.141 JAR 实跑通过，无服务端代码改动。
- 真实浏览器 IME Enter 验收（v0.143）：`browser-host.html` 在聊天发送前派发 `KeyboardEvent({key:'Enter',isComposing:true})`，断言不被 preventDefault、textarea 文本保留、无 user bubble、aria-busy=false；报告 `imeEnterGuarded=true`。0.142 JAR 实跑通过，无服务端/API/DB 改动。
- Prometheus JVM GC 指标（v0.144）：新增 `agentx_jvm_gc_collections_total`（所有 GarbageCollectorMXBean 的 collection count 之和）与 `agentx_jvm_gc_collection_seconds_total`（collection time 毫秒转 3 位小数秒的累计和），均为 counter，负值视为未定义按 0；仍 admin key/no-store，无新表/迁移/事件。
- admin 全局审计时间线（v0.145）：admin-key-only `GET /v1/admin/audit/tool-calls/timeline`，`bucket=hour|day`（默认 hour），要求 `from`/`to` 且 `[from,to)` 最长 31 天；复用全局 summary 过滤，返回非空 UTC 对齐桶（bucketStart + 既有计数/工具聚合 view，按桶开始升序），不返回事件行或工具内容；无新表/迁移/事件。
- 审计时间线多桶分页测试（v0.146）：`ToolCallAuditServiceTest` 扩展 500+1 跨两小时桶、跨页 cursor 续读、两 bucketStart/counts 与非法 `bucket=minute` 不读 store 的断言；仅测试/文档，无生产代码变化。
- admin 观测脚本补时间线验收（v0.147）：真服务脚本以当前 UTC `[-1h,+1h)` 请求 `timeline?bucket=hour`，断言 `bucket=hour`、非空 from/to、`buckets=[]`，输出 `adminAuditTimeline=true`；0.146 JAR 实跑通过，无服务端代码改动。
- 会话 run 列表 status 过滤（v0.148）：`GET /v1/sessions/{sessionId}/runs` 新增可选 `status=queued|running|succeeded|failed|cancelled`（大小写不敏感，其他值 400），过滤在 keyset 分页前由 RunStore 执行；SDK `listRuns(...,{status})`/`.d.mts` 同步；无 schema/迁移/事件。
- 真实浏览器 run status 过滤验收（v0.149）：`browser-host.html` 在成功 run 后请求 `listRuns(status='succeeded')` 断言包含该 run 且全为 succeeded，再请求 `status='failed'` 断言空结果；报告新增 `runsStatusFiltered=true`。0.148 JAR 实跑通过，无生产代码改动。
- run status 过滤分页测试（v0.150）：`RunServiceTest` 与 `JdbcRunStoreListBySessionTest` 新增多个 succeeded run，验证 `status=succeeded` 下 limit=1 首尾页及 nextCursor 只续读同状态序列（run_e→run_b）；仅测试/文档，无生产代码变化。
- admin 观测脚本补 GC 指标验收（v0.151）：真服务脚本对 Prometheus 文本新增 `agentx_jvm_gc_collections_total` 非负整数与 `agentx_jvm_gc_collection_seconds_total` 三位小数正则断言，输出 `prometheusJvmGc=true`；0.150 JAR 实跑通过，无服务端代码改动。
- 审计时间线 day 桶测试（v0.152）：`ToolCallAuditServiceTest` 在同一 500+1 数据上调用 `timelineAll(...,"day")`，断言读取次数 4→6、1 个 UTC 日桶起点 `2026-12-24T00:00:00Z` 与 total/started/completed=501/500/1；仅测试/文档，无生产代码变化。
- PostgreSQL 备份恢复演练重验（v0.153）：当前生产代码在一次性 PostgreSQL 16（端口 55496）先跑 326/326 全量验收，再 `pg_dump -Fc` → 新 `agentx_restore` → `pg_restore`，恢复后 schema V12、13 张 AgentX 表逐表行数一致（`agentx_schema_migration_history=12`），`POSTGRES BACKUP/RESTORE DRILL PASSED`；不增 JUnit 计数/不改生产代码，仅恢复演练非 PITR/down migration。
- 运行事件 after 增量查询（v0.154）：`GET /v1/runs/{runId}/events` 新增可选 `after=<sequence>`，仅返回 sequence 大于 after 的事件、缺省返回全部、负数 400；沿用 run owner 404 边界与同一 `RunEvent[]`。SDK `listEvents(runId,{after?})` 仅在非 undefined/null 时附加 query；无 schema/迁移/事件变化。
- 真实浏览器 events after 验收（v0.155）：`browser-host.html` 在成功 run 后请求 `listEvents(...,{after:lastSequence-1})` 断言仅返回最终 `run.completed`、`{after:lastSequence}` 断言空数组，输出 `eventsAfterFiltered=true`；0.154 JAR 实跑通过，无生产代码改动。
- admin 观测脚本补时间线非法桶验收（v0.156）：真服务脚本请求 `timeline?bucket=minute`，断言返回 400，输出 `adminAuditTimelineInvalidRejected=true`；0.155 JAR 实跑通过，无服务端代码改动。
- 会话列表 title 子串过滤（v0.157）：`GET /v1/sessions` 新增可选 `title`（trim 后 1..100 字符，不区分大小写按字面子串匹配并在 keyset 分页前收窄；`%`/`_`/`!` 按字面，空/过长 400）；SDK `listSessions({limit?,cursor?,title?})` 与 `.d.mts` 同步；无 schema/迁移/事件。
- 真实浏览器会话 title 过滤验收（v0.158）：`browser-host.html` 请求 `listSessions({limit:50,title:'SDK ACCEPTANCE'})` 断言包含本次 session 且所有标题匹配，请求不存在的 title 断言空数组；输出 `sessionsTitleFiltered=true`；0.157 JAR 实跑通过，无生产代码改动。
- JDBC 会话 title 过滤游标测试（v0.159）：`JdbcSessionRepositoryListTest` 新增 `title=report` 下 before keyset 续读（sess_b→sess_a）与 `%`/`_`/`!` 按字面区分 other bang! 的断言；仅测试/文档，无生产代码变化。
- 真实浏览器空白 title 过滤验收（v0.160）：`browser-host.html` 向真实服务提交空白 title，断言 SDK 收到 `status=400`、`code=invalid_request`，输出 `sessionsTitleInvalidRejected=true`；0.159 JAR 实跑通过，无生产代码改动。
- 审批列表 status 过滤（v0.161）：`GET /v1/runs/{runId}/approvals` 新增可选 `status=pending|approved|rejected|cancelled|expired|executed|failed`（大小写不敏感，其它值 400）；沿既有 viewable 授权与 PENDING 取消归一化后再过滤；SDK `listApprovals(runId,{status?})` 同步；无 schema/迁移/事件，参数保密/字段不变。
- 真实浏览器审批 status 过滤验收（v0.162）：`browser-host.html` 对 Echo run 断言 `listApprovals` 与 `status=pending` 均空，`status=bogus` 得到 400 `invalid_request`；输出 `approvalStatusFiltered=true`；0.161 JAR 实跑通过，无生产代码改动。
- PostgreSQL 备份恢复演练再次重验（v0.165）：当前生产代码在一次性 PostgreSQL 16（端口 55500）验收 326/326 后 `pg_dump -Fc` → `pg_restore` 到新库，恢复 schema V12 与 13 表行数一致（history=12），`POSTGRES BACKUP/RESTORE DRILL PASSED`；无生产/测试变更，仅恢复演练非 PITR/down migration。
- Node 第二宿主 SDK 验收重跑（v0.166）：使用 0.165 JAR 与临时 SQLite/loopback 运行 `verify-embed-sdk-acceptance.ps1`，Echo 流式 run 完成，`EMBED SDK NODE HOST ACCEPTANCE PASSED`（`run=run_76bb4511601849b5aec76436302e07e0`）；无生产改动。
- 审批列表 toolName 过滤（v0.167）：`GET /v1/runs/{runId}/approvals` 新增可选 `toolName`（trim 后 1..128 字符，非法 400），与 status 在既有授权/PENDING 取消归一化后按精确值组合过滤；SDK `listApprovals(runId,{status?,toolName?})` 同步；无 schema/迁移/事件。
- 真实浏览器审批 toolName 过滤验收（v0.168）：`browser-host.html` 对 Echo run 验证 `listApprovals({status:'pending',toolName:'create_refund'})` 空，`toolName:'   '` 得 400 `invalid_request`；输出 `approvalToolNameFiltered=true`；0.167 JAR 实跑通过，无生产代码改动。
- 会话列表 updatedAfter 过滤（v0.169）：`GET /v1/sessions` 新增可选 `updatedAfter`（带时区偏移 ISO-8601 instant，非法 400），严格 `updatedAt > updatedAfter`，可与 title/cursor 组合并在 keyset/LIMIT 前收窄；SDK `listSessions({updatedAfter?})` 同步；无 schema/迁移/事件。
- 真实浏览器会话 updatedAfter 过滤验收（v0.170）：`browser-host.html` 验证 title+过去下界包含本次 session、未来下界空数组、`updatedAfter=not-a-time` 得 400 `invalid_request`；输出 `sessionsUpdatedAfterFiltered=true`；0.169 JAR 实跑通过，无生产代码改动。
- 会话运行列表 createdAfter 过滤（v0.171）：`GET /v1/sessions/{sessionId}/runs` 新增可选 `createdAfter`（带时区偏移 ISO-8601 instant，非法 400），严格 `createdAt > createdAfter`，可与 status/cursor 组合并在 keyset/LIMIT 前收窄；SDK `listRuns(sessionId,{createdAfter?})` 同步；无 schema/迁移/事件。
- 真实浏览器运行 createdAfter 过滤验收（v0.172）：`browser-host.html` 验证 `listRuns({status:'succeeded',createdAfter:过去})` 包含本次 run、未来下界空数组、`createdAfter='not-a-time'` 得 400 `invalid_request`；输出 `runsCreatedAfterFiltered=true`；0.171 JAR 实跑通过，无生产代码改动。
- 运行事件 type 过滤（v0.173）：`GET /v1/runs/{runId}/events` 新增可选 `type`（trim 后 1–64 字符，非法 400），与 after 在既有 run owner 校验后按精确事件类型过滤（AND），未知类型返回空；SDK `listEvents(runId,{after?,type?})` 同步；无 schema/迁移/事件。
- 真实浏览器事件 type 过滤验收（v0.174）：`browser-host.html` 验证 `listEvents({type:'message.delta'})` 数量与 SSE 一致、`after+type:'run.completed'` 仅终态、未知类型空、空白 type 400 `invalid_request`；输出 `eventsTypeFiltered=true`；0.173 JAR 实跑通过。
- SSE 事件流 type 过滤（v0.175）：`GET /v1/runs/{runId}/events/stream` 新增可选 `type`（trim 后 1–64 字符，非法 400），仅发送匹配的公共事件，但仍推进内部游标并在 run 终态时关闭；after/Last-Event-ID、事件 id/sequence/字段不变；SDK `streamRun(runId,{after,signal,type})` 同步；无 schema/迁移/事件。
- SSE 错误响应协商修复与浏览器验收（v0.176）：`ApiExceptionHandler` 对 `PlatformException` 与畸形 body 显式返回 `application/json` `ErrorView`，修复客户端带 `Accept: text/event-stream` 时 400 被协商成 500；真实浏览器 smoke 验证 `streamRun({type:'message.delta'})` 与空白 type 得 400 `invalid_request`，输出 `streamEventsTypeFiltered=true`；无 schema/迁移/事件。
- Web Component sendMessage 返回最终 RunView（v0.177）：`<agentx-chat>.sendMessage(text?)` 成功时 resolve 最终 `RunView`，失败/取消/错误/重复发送返回 null，`agentx-run-complete` 等事件与 UI 行为不变；`agentx-chat.d.mts` 同步 `Promise<RunView | null>`；真实浏览器输出 `chatSendReturnedRun=true`；无服务端改动。
- 浏览器 SSE 未知 type 与 401 错误协商验收（v0.178）：`browser-host.html` 验证 `streamRun({type:'no.such-browser-event'})` 无事件且正常关闭、无效 token 带 SSE Accept 得到 401 `unauthenticated` JSON 错误；输出 `streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`；仅验收，无生产改动。
- Web Component cancel 返回服务端 RunView（v0.179）：`<agentx-chat>.cancel()` 成功时 resolve `POST /v1/runs/{id}/cancel` 的 `RunView`，无活跃 run/错误时返回 `null`，SSE 终态事件与 UI 行为不变；`agentx-chat.d.mts` 同步 `Promise<RunView | null>`；无服务端改动。
- Web Component sessionId/runId 只读 getter（v0.180）：`<agentx-chat>` 暴露当前会话/运行 ID（无则 null；session-id 属性在会话创建前也反映），`.d.mts` 同步 `readonly sessionId/runId: string | null`；真实浏览器输出 `chatIdentityGetters=true`；无服务端改动。
- Node 第二宿主 SDK 验收再跑（v0.181）：v0.177–v0.180 的外层 SDK/组件改动后，使用含 v0.176 修复的 0.175 JAR 重跑 `verify-embed-sdk-acceptance.ps1`，Echo 流式 run 完成（`run=run_45cf977d70e9432cb4bcc602a50d74d2`）；无生产/测试改动。
- 当前树 Maven/Node 基线重验（v0.182）：v0.181 后对现有源码重新运行默认 Maven 与全部 Node 测试，Maven **326 run / 322 pass / 4 skipped**、Node **23/23**；无生产/测试改动。
- 运行事件列表 limit 上限（v0.183）：`GET /v1/runs/{runId}/events` 新增可选 `limit`（1–500，非法 400），在 after/type 过滤后按 sequence 升序截取前 N 条，不新增游标头（可继续用 `after=最后一条sequence` 取下一页）；SDK `listEvents(runId,{after?,type?,limit?})` 同步；无 schema/迁移/新事件。
- 真实浏览器事件 limit 续页验收（v0.184）：`browser-host.html` 验证 `listEvents({type:'message.delta',limit:1})` 恰好一条 delta，再用其 sequence 作 `after` 续取其余 `counts-1` 条且 sequence 更大；`limit=0` 得 400 `invalid_request`；输出 `eventsLimitFiltered=true`；0.183 JAR 实跑通过。
- Web Component null 返回契约测试（v0.185）：聊天测试改为直接等待 `sendMessage`，断言 429 错误事件同时 `sendMessage` resolve `null`；Escape 取消测试在 `_sending=false` 时断言 `cancel()` resolve `null`；仅测试，无生产改动。
- run 审批列表 limit 上限（v0.186）：`GET /v1/runs/{runId}/approvals` 新增可选 `limit`（1–200，非法 400），在既有 status/toolName 过滤后按原创建顺序截取前 N 条，不新增游标头；SDK `listApprovals(runId,{status?,toolName?,limit?})` 同步；无 schema/迁移/新事件。
- 真实浏览器审批列表 limit 验收（v0.187）：`browser-host.html` 对 Echo run 验证 `listApprovals({limit:1})` 仍为空数组、`limit=0` 得 400 `invalid_request`，报告新增 `approvalLimitFiltered=true`；0.186 JAR 实跑 exit 0。
- Web Component sendMessage 可选幂等键（v0.188）：`<agentx-chat>.sendMessage(text?,{idempotencyKey?}?)` 将可选值透传为 `POST /v1/sessions/{id}/runs` 的 `Idempotency-Key`（同 session 重试可复用已有 run）；省略时沿用 SDK 默认键；`.d.mts` 同步 options。
- 真实浏览器聊天幂等键重放验收（v0.189）：真实浏览器以显式 `idempotencyKey` 调用 `chat.sendMessage`，完成后用同一 session/message/key 再调 `client.startRun`，断言返回同一 runId；报告新增 `chatIdempotencyReplayed=true`；0.188 JAR 实跑 exit 0。
- 审批投票历史 limit 上限（v0.190）：`GET /v1/runs/{runId}/approvals/{approvalId}/votes` 新增可选 `limit`（1–200，非法 400），保持 owner/approver 可见性、审批归属与 `(decidedAt, approverExternalUserId)` 顺序，过滤/授权后截取前 N 条；SDK `listApprovalVotes(runId,approvalId,{limit?})` 同步；无 schema/迁移/新事件。
- PostgreSQL 16 实库验收恢复（v0.191）：恢复 WSL `LxssManager` 后 Docker Desktop 引擎可用，运行 `verify-postgres.ps1 -HostPort 55508` 在当前 v0.190 树通过 **326 run / 326 pass / 0 failures / 0 errors / 0 skipped**（一次性 postgres:16-alpine 已清理，日志 `target/postgres-acceptance-v0191.log`）；v0.176–v0.190 的实库空窗补齐。
- PostgreSQL 备份/恢复演练重验（v0.192）：一次性 PostgreSQL 16（端口 55509）先跑全量 **326/326**，再 `pg_dump -Fc` → 新库 `agentx_restore` → `pg_restore`；恢复后 schema V12、13 张 AgentX 表逐表行数一致（history=12），`POSTGRES BACKUP/RESTORE DRILL PASSED`，容器已清理；日志 `target/postgres-backup-restore-v0192.log`。
- Node 第二宿主 SDK limit 查询验收（v0.193）：Node 宿主用 0.192 JAR 走真实 Echo 全链路后，验证 SDK `listEvents({limit:1})` 返回 1 条、`listApprovals({limit:1})` 保持空数组，输出 `listLimits=true` 与 `EMBED SDK NODE HOST ACCEPTANCE PASSED`。
- 审批投票 limit 变更后的浏览器回归验收（v0.194）：在 v0.190 服务端审批/投票 limit 变更后，用 0.192 JAR 重跑真实浏览器 smoke，退出 0 且全部检查为 true（含 `chatIdempotencyReplayed=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`）；仅验收无代码改动。
- run 列表 createdBefore 上界（v0.195）：`GET /v1/sessions/{sessionId}/runs` 新增可选 `createdBefore`（带时区偏移的 ISO-8601 instant，非法 400），仅返回 `createdAt` 严格早于该时刻的 run，可与 createdAfter/status/cursor/limit 同时使用（AND），在 keyset/LIMIT 前过滤；SDK `listRuns(...,{createdBefore?})` 同步；无 schema/迁移/新事件。
- session 列表 updatedBefore 上界（v0.196）：`GET /v1/sessions` 新增可选 `updatedBefore`（带时区偏移的 ISO-8601 instant，非法 400），仅返回 `updatedAt` 严格早于该时刻的会话，可与 updatedAfter/title/cursor/limit 同时使用（AND），在 keyset/LIMIT 前过滤；SDK `listSessions({...,updatedBefore?})` 同步；无 schema/迁移/新事件。
- 真实浏览器时间上界过滤验收（v0.197）：`browser-host.html` 验证 session `updatedBefore` 包含近期窗口且排除旧窗口、run `createdBefore` 同样；非法值 400 `invalid_request`；报告新增 `sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`；0.196 JAR 实跑 exit 0。
- Web Component isSending 只读 getter（v0.198）：`<agentx-chat>` 暴露发送/取消处理中的布尔只读状态（发送开始时 true、完成后 false），`.d.mts` 同步；无服务端改动。
- 真实浏览器 chat isSending 状态验收（v0.199）：`browser-host.html` 在真实聊天发送期间断言 `chat.isSending === true`、完成后断言 `false`，报告新增 `chatIsSendingState=true`；0.196 JAR 实跑 exit 0。
- chat isSending 错误后复位测试（v0.200）：聊天 429 错误流程断言 `sendMessage` resolve `null` 后 `isSending===false`，正常完成流程同样断言 false；仅测试无生产改动。
- 嵌入体验边界与近期增量同步（v0.201）：README 当前边界补充 sendMessage/cancel 返回 RunView、sessionId/runId/isSending getter、sendMessage 可选 idempotencyKey，以及 events/run approvals/votes/run list/session list 的 limit 与时间上界；仍不宣称完整 UI/审批面板/跨浏览器矩阵/CSP 验收；无代码改动。
- 跨 session 当前主体 run 列表（v0.202）：`GET /v1/runs` 返回当前 token 四字段拥有的跨 session `RunView[]`，按 `(createdAt DESC, runId DESC)` keyset 分页；可选 `limit/cursor/status/createdAfter/createdBefore`（AND，非法 400）；SDK `listOwnedRuns` 同步；不要求 sessionId，不是管理员全局视图；无 schema/迁移/新事件。
- 真实浏览器 owned run 列表验收（v0.203）：`browser-host.html` 调用 `listOwnedRuns({status:'succeeded',createdAfter:now-5m,createdBefore:now+1h,limit:50})` 断言包含刚完成 run，非法 `createdBefore` 返回 400 `invalid_request`；输出 `ownedRunsListed=true`；0.202 JAR 实跑 exit 0。
- run events 截断后续 sequence（v0.204）：`GET /v1/runs/{runId}/events` 因 `limit` 截断时在 `X-AgentX-Run-Event-Next-After` 返回最后返回 sequence（无截断/未带 limit 不返回），CORS 暴露该头；服务层新增 `RunEventPage`/`eventsAfterPage`，SDK 新增 `listEventsPage` 映射 `nextAfter`（无则 null）；无 schema/迁移/新事件字段。
- 真实浏览器 events 分页响应头验收（v0.205）：`browser-host.html` 用 `listEventsPage({type:'message.delta',limit:1})` 断言 `nextAfter===items[0].sequence`，用 `nextAfter` 续取余下 delta 且末页 `nextAfter===null`；输出 `eventsPageCursor=true`；0.204 JAR 实跑 exit 0。
- run approvals 列表 cursor 分页（v0.206）：`GET /v1/runs/{runId}/approvals` 新增可选 `cursor`，截断时在既有 `X-AgentX-Approval-Next-Cursor` 返回最后一条 `(createdAt,approvalId)` keyset 位置，无截断无该头；沿用 owner/approver 授权、run 归属、PENDING 归一化与 status/toolName 过滤；新增 `ToolApprovalPage`/`listPage`，SDK `listApprovalsPage` 返回 `{items,nextCursor}`（并允许 `listApprovals` 透传 cursor、仍返回数组）；无 schema/迁移/新事件。
- 审批投票历史 cursor 分页（v0.207）：`GET /v1/runs/{runId}/approvals/{approvalId}/votes` 新增可选 `cursor`，`limit` 截断时返回 `X-AgentX-Approval-Vote-Next-Cursor`（最后一条 `(decidedAt,approverExternalUserId)` keyset 位置），无截断无该头并加入 CORS exposedHeaders；沿用 run/approval 归属与可见性；新增 `ApprovalVotePage`/`votesPage`，SDK `listApprovalVotesPage` 返回 `{items,nextCursor}`（`listApprovalVotes` 仍返回数组但可透传 cursor）；无 schema/迁移/新事件。
- 审批投票 cursor HTTP 路由验收（v0.208）：`ToolApprovalApiTest` 直接通过 quorum store 造两票，真实 HTTP GET votes `limit=1` 断言第一页 voter-a + `X-AgentX-Approval-Vote-Next-Cursor`、cursor 第二页 voter-b 且无头、非法 cursor 400；仅测试无生产改动。
- 真实浏览器 approvals 空页与非法 cursor 验收（v0.209）：`browser-host.html` 对 Echo run 调 `listApprovalsPage({limit:1})` 断言 `{items:[],nextCursor:null}`；非法 `cursor` 返回 400 `invalid_request`；输出 `approvalsPageCursor=true`；0.208 JAR 实跑 exit 0。
- 审批投票 cursor 编解码边界测试（v0.210）：新增 `ApprovalVoteCursorTest` 断言含冒号/非 ASCII approver id 的 round-trip，和非法 base64、错误版本/段数、null/空/超长 approver 的拒绝；Maven 基线升至 **328 run / 324 pass / 4 skipped**，PostgreSQL 16 **328/328**。
- 单个审批详情（v0.211）：新增 `GET /v1/runs/{runId}/approvals/{approvalId}` 返回单个 `ToolApprovalView`，复用 run owner/同 scope approver 可见性、runId 归属过滤与既有 PENDING 归一化；未知/不属于此 run/越权统一 404；SDK `getApproval(runId, approvalId)` 同步；无 schema/迁移/新事件。
- 审批详情 PENDING 归一化修复（v0.212）：`ToolApprovalService.get` 现在与 list 共用 `normalizePendingForNonRunning(run)`，在读取单条前将非 RUNNING run 的 PENDING 审批取消，避免 detail 返回过期 pending；新增 API 测试在 cancel 后先 GET 单条（在 list 归一化之前）验证 `cancelled`；无 schema/迁移/新事件。
- worker 关闭等待 dispatcher 终止修复（v0.213）：`RunWorker.stop` 在 `dispatcher.shutdownNow()` 后等待其最多 5 秒终止（终止后才处理执行线程池），避免 poll 线程仍在用 SQLite 连接时 Spring 关闭数据源造成 Windows 临时 DB 清理占用；仅关闭路径改动，不改变租约/执行/轮询语义；PostgreSQL 16 连跑两轮通过。
- RunWorker stop 等待 dispatcher 确定性测试（v0.214）：新增 `RunWorkerStopTest` 用代理 RunStore 让 `failExpiredRuns` 阻塞且忽略中断，断言 stop 尚未完成、释放后 6 秒内完成；锁定 v0.213 关闭修复；Maven **329 run / 325 pass / 4 skipped**，PostgreSQL 16 **329/329**。
- 真实浏览器单个审批详情缺失 404 验收（v0.215）：`browser-host.html` 对 Echo run 调 `getApproval(runId,'apr_missing_browser')` 并断言 404 `not_found`；输出 `approvalDetailMissing404=true`；0.214 JAR 实跑 exit 0。
- 同 scope approver 审批详情读取验收（v0.216）：`ToolApprovalApiTest` 用带 `approver` 角色的 carol token（同 tenant/workspace/agent）GET 单条审批详情成功并返回参数；bob 仍 404；仅测试无生产改动。
- 嵌入 SDK 事件自动翻页迭代器（v0.217）：新增 `AgentXEmbedClient.iterateEvents(runId,{after?,type?,pageSize?=100})` async generator，循环 `listEventsPage`、逐条 yield、`nextAfter=null` 停止，并对未前进的 cursor 抛固定错误；`.d.mts`/README 同步；Node mock 断言两页请求与事件序列；无服务端改动。
- 真实浏览器 iterateEvents 自动翻页验收（v0.218）：`browser-host.html` 用 `iterateEvents(started.runId,{pageSize:2})` 遍历真实服务 run 的全部事件，断言与 `listEvents` 序列/类型逐一一致；输出 `eventsAutoPaginated=true`；0.217 JAR 实跑 exit 0。
- SDK 审批与投票自动翻页迭代器（v0.219）：新增 `iterateApprovals(runId,{status?,toolName?,cursor?,pageSize?=100})` 与 `iterateApprovalVotes(runId,approvalId,{cursor?,pageSize?=100})` async generator，逐页 yield 并停止于 nextCursor=null，cursor 不前进抛错；`.d.mts`/README 同步；Node mock 覆盖审批/投票三页；无服务端改动。
- SDK 会话与 run 列表自动翻页迭代器（v0.220）：新增 `iterateSessions`、`iterateRuns`、`iterateOwnedRuns` async generator，透传过滤并逐页 yield，nextCursor=null 停止、cursor 未前进抛错；`.d.mts`/README 同步；新增 Node 测试覆盖三页翻页与 query/Auth，Node 基线升至 **24/24**。
- SDK 待审批队列与审计列表自动翻页迭代器（v0.221）：新增 `iteratePendingApprovals({toolName?,externalUserId?,cursor?,pageSize?=50})` 与 `iterateAuditToolCalls({runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?,pageSize?=100})` async generator，逐页 yield、nextCursor=null 停止、cursor 未前进抛错；`.d.mts`/README 同步；Node mock 扩展现有测试覆盖三页及 query/Auth；无服务端改动。
- 分页迭代器 cursor 未前进保护测试（v0.222）：新增 Node 测试覆盖全部 8 个 async iterator（events/approvals/votes/sessions/runs/ownedRuns/pending/audit）遇到相同 cursor 时抛对应固定错误，且每个迭代器只发一次请求；Node 基线升至 **25/25**。
- 真实浏览器会话与 run 自动翻页验收（v0.223）：`browser-host.html` 用 pageSize=1 的 `iterateSessions`、`iterateRuns`、`iterateOwnedRuns` 跨多页读取并逐一对比对应完整 list，断言 id 顺序/数量一致；输出 `sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`；0.222 JAR 实跑 exit 0。
- SDK 不透明 cursor 多页循环保护（v0.224）：抽取 `iterateCursorPages` 共享 helper，用已见 cursor Set 检测任意重复（含 a→b→a 两页循环），覆盖 approvals/votes/sessions/runs/ownedRuns/pending/audit 7 个字符串 cursor 迭代器；扩展 Node 测试验证 cycle-a→cycle-b→cycle-a 在第 2 次请求后抛错；真实浏览器复验通过。
- 当前树 Maven/PostgreSQL 基线重验（v0.225）：多轮 SDK/文档改动后重新运行默认 Maven **329 run / 325 pass / 4 skipped** 与 PostgreSQL 16（55526）**329/329**；无源码改动，仅验证当前树。
- SDK 事件 cursor 数值合法性校验（v0.226）：`iterateEvents` 对 `nextAfter` 要求非负安全整数且严格大于当前 after，拒绝 `not-a-number` 等畸形响应头；扩展 Node guard 测试验证只发一次请求即抛固定错误；真实浏览器复验通过。
- listEventsPage 边界 cursor 数值校验（v0.227）：将 `nextAfter` 非负安全整数校验前移到 `listEventsPage`，直接调用者也不会收到 NaN cursor；`iterateEvents` 保留严格递增校验；Node guard 测试补充直接 page 调用畸形头断言，真实浏览器复验通过。
- Windows Edge/Chrome 双浏览器 smoke（v0.228）：验收脚本向 Node 传递 `AGENTX_BROWSER_NAME`，结果输出实际 `browserName`；分别显式运行 Edge 159.0.4402.78 与 Chrome 159.0.8154.113 的全套 SDK/chat/iframe 验收，均 exit 0；不代表 Firefox/Safari/移动端矩阵。
- README 当前边界同步（v0.229）：修正 CORS 已暴露 header 列表（补 run event next-after 与 approval vote next-cursor）；更新嵌入 SDK 的 `getApproval`、自动翻页迭代器、cursor 循环/数值校验及 Windows Edge+Chrome 实测状态；保留仍未完成边界，无代码/API/DB 改动。
- waitForRun 向 getRun 传递 AbortSignal（v0.230）：`getRun(runId,{signal?})` 将 signal 传入 fetch；`waitForRun` 在轮询 getRun 时也传同一 signal，取消能中止在途 GET；`.d.mts` 同步；Node 测试验证 signal 身份与 AbortError；Edge 浏览器复验通过。
- 事件列表与分页迭代 AbortSignal（v0.231）：`listEvents`、`listEventsPage`、`iterateEvents` 接受可选 `signal` 并传给 fetch；已中止时 `iterateEvents` 不发请求；Node 测试覆盖预中止/在途中止/信号透传；Edge 浏览器复验通过。
- 其余 SDK 列表与迭代器 AbortSignal（v0.232）：sessions/runs/ownedRuns/approvals/votes/audit/pending 的 list/page/迭代方法均接受 `signal` 并透传；共享 `iterateCursorPages` 每轮 `throwIfAborted`；Node 测试补预中止审批迭代与在途 sessions GET；`d.mts`/README 同步；Edge 复验通过。
- Chrome 当前树 AbortSignal 回归（v0.233）：显式 Chrome 159 运行真实浏览器 smoke，当前 v0.232 SDK 改动后 exit 0；输出 `browserName=chrome`，与 Edge 复验共同保持双浏览器覆盖。
- 其余 SDK 读取方法 AbortSignal（v0.234）：`getSession`、`getApproval`、`getCurrentLimits`、`listUserConnections`、`summarizeAuditToolCalls`、`exportAuditToolCalls` 接受可选 `signal` 并透传到 request/fetch；Node 测试验证 6 个方法均传出同一 signal；`.d.mts` 同步；Edge 浏览器复验通过。
- SDK 写请求 AbortSignal 覆盖（v0.235）：`createSession`、`renameSession`、`startRun`、`cancelRun`、`start/completeUserAuthorization`、`revokeUserConnection`、`deliverAuditToolCalls`、`approve`、`reject`、`decideBatch` 接受可选 `signal` 并传入 fetch；Node 测试验证 11 个方法传出同一 signal；`.d.mts` 同步；Edge 复验通过。
- 当前树 Maven 与 0.235 JAR 浏览器复验（v0.236）：默认 Maven **329 run / 0 fail / 0 error / 4 skipped**；`mvn -DskipTests package` BUILD SUCCESS 生成 0.235.0-SNAPSHOT JAR；以该新 JAR 运行 Edge 真实浏览器 smoke exit 0。
- Chat 初始请求 AbortSignal 传播（v0.237）：`<agentx-chat>.sendMessage` 将同一 `controller.signal` 传给 `createSession`、`startRun`（与既有 `streamRun`/`waitForRun` 一致），disconnect/newSession 等触发的 abort 也能中止初始网络等待；Node chat 测试断言全部消息请求共用同一 AbortSignal；Edge 浏览器复验通过。
- Chat Stop 按钮与 runId 生命周期修复（v0.238）：新消息开始时先清空 `runId`，`_setBusy(true)` 在尚无运行 ID 时禁用 Stop；`startRun` 返回并设置新 runId 后才启用 Stop，避免创建会话/启动 run 阶段 Stop 无作用或误取消上一条旧 run；Node chat 测试补断言；Edge 复验通过。
- Chrome Chat 取消/Stop 回归（v0.239）：显式 Chrome 159 运行当前 v0.238 SDK/验收页与 0.235 JAR 的真实无头 smoke，exit 0；`browserName=chrome`，与 Edge 复验共同覆盖双浏览器。
- SDK 取消契约文档汇总（v0.240）：embed-sdk README 增加 AbortSignal 总览（所有公开网络方法、轮询/聊天全链路共用 signal、迭代器预检查、仅取消客户端等待不能撤销服务端动作、Stop 仅在当前 runId 已知后可用）；README 嵌入边界同步 v0.230–v0.238 现状。
- 当前树 PostgreSQL 16 实库复验（v0.241）：`verify-postgres.ps1 -HostPort 55526 -MavenRepoLocal target\build-m2` 在 v0.240 当前树通过 **329/329、0 skipped**；`PostgreSQL acceptance passed`，一次性容器已清理；日志 `target/postgres-acceptance-v0241.log`。
- SDK 空 opaque cursor 拒绝（v0.242）：共享 `iterateCursorPages` 在 `nextCursor !== null` 后要求非空字符串，否则立即抛既有 `... pagination cursor did not advance`，不会把空 `cursor=` 发到下一请求；Node guard 测试补空 session cursor 只发 1 次请求；Edge 复验通过。
- SDK 事件 cursor ASCII 数字格式校验（v0.243）：`listEventsPage` 仅接受全 ASCII 数字的 `X-AgentX-Run-Event-Next-After`（再要求 safe integer/nonnegative），空/空白、负数、小数、`1e2`、`0x`、超安全整数等一律抛既有 cursor-stalled 错误；Node guard 测试遍历 7 个坏头（page+iterator 各只 1 次请求）；Edge 复验通过。
- SDK 直接 page 方法空 cursor 头校验（v0.244）：新增 `nextCursorFromHeaders`，sessions/runs/owned runs/approvals/votes/audit/pending 的 page 返回及 export/deliver 遇到空 opaque next-cursor 头即抛既有 cursor-stalled 错误，不再把 `''` 返回给 host；Node 断言直接 `listSessions` 200 空头抛错且只 1 次请求；Edge 复验通过。
- v0.244 当前树 package 与双浏览器复验（v0.245）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.244.0-SNAPSHOT JAR；以该新 JAR 分别在 Edge 与 Chrome 运行真实浏览器 smoke，均 exit 0。
- SDK SSE 仅消费 message 事件（v0.246）：`streamRun` 记录 SSE `event` 字段，只解析默认/`message` 事件；忽略 `event: heartbeat` 等命名事件（即使其 data 非 JSON），事件类型在空行后重置；Node 测试在既有流中插入非 JSON 命名心跳；Edge 复验通过。
- SDK SSE Content-Type 校验（v0.247）：`streamRun` 在 2xx/有 body 后要求媒体类型（忽略参数与大小写）为 `text/event-stream`；否则取消未读 body 并抛固定 `AgentX stream did not return text/event-stream`，不再把 JSON 200 当空流；Node 测试覆盖 200 JSON；Edge 复验通过。
- Node 第二宿主 SDK 验收复验（v0.248）：当前 v0.247 SDK 与 0.244 JAR 运行 `verify-embed-sdk-acceptance.ps1`，`EMBED SDK NODE HOST ACCEPTANCE PASSED`、`run.completed`、`lastSequence=7`、`listLimits=true`，exit 0。
- Chrome SSE 校验回归（v0.249）：当前 v0.248 SDK 与 0.244 JAR 显式 Chrome 159 真实无头 smoke，exit 0，`browserName=chrome`；覆盖 v0.246 命名事件过滤与 v0.247 Content-Type 校验。
- SDK baseUrl 凭据/查询/片段拒绝（v0.250）：`AgentXEmbedClient` 构造时除 http(s) 外，新增拒绝 URL userinfo（authority 含 `@`）及 query/fragment，抛固定 TypeError 不回显值；保持反向代理路径前缀可用；Node 测试覆盖 3 个坏 URL；Edge 复验通过。
- iframe base-url 凭据/查询/片段拒绝（v0.251）：`parseFrameConfig` 与 SDK 构造同规则拒绝带 userinfo、`?query` 或 `#fragment` 的 base-url（路径前缀仍允许），抛固定 `AgentXFrameConfigError` 不回显值；Node iframe-config 测试补 3 个坏 URL；Edge 复验通过。
- SDK/iframe token 空白与换行拒绝（v0.252）：SDK 构造拒绝 trim 后为空的 token（固定 `token is required`）与含 CR/LF 的 token（固定 `token must not contain line breaks`）；iframe `parseFrameConfig` 同样拒绝含换行的 token；错误不回显 token；Node 与 Edge 复验通过。
- 校验加固后 Node 第二宿主复验（v0.253）：当前 v0.252 SDK 与 0.244 JAR 再次运行 `verify-embed-sdk-acceptance.ps1`，`EMBED SDK NODE HOST ACCEPTANCE PASSED`、`run.completed`、`lastSequence=7`、`listLimits=true`，exit 0。
- 校验加固后 Chrome 回归（v0.254）：当前 v0.253 SDK 与 0.244 JAR 显式 Chrome 159 完整 smoke，exit 0，`browserName=chrome`；覆盖 SDK/iframe baseUrl 与 token 校验加固后的合法输入路径。
- v0.254 当前树 package 与双浏览器复验（v0.255）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.254 JAR；以该新 JAR 在 Edge 与 Chrome 运行当前验收页，均 exit 0。
- 仅密码 userinfo 的 baseUrl 回归测试（v0.256）：SDK 与 iframe-config 测试新增 `https://:pw@host`（username 为空、仅有 URL 密码字段）断言固定 credentials 错误，锁定 authority `@` 检查；仅测试改动，Node 25/25、tsc 0。
- waitForRun 超时中止挂起轮询（v0.257）：每次 `getRun` 按剩余 deadline 设置本地超时；无 caller signal 时用内部 `AbortController` 在超时时中止挂起 fetch 并抛 `wait_timeout`；有 caller signal 时保留原样 signal 并 race timeout（抛 `wait_timeout`、不 abort 调用方 signal）；Node 测试覆盖挂起 fetch；Edge 复验通过。
- waitForRun 超时修复后 Node 第二宿主复验（v0.258）：当前 v0.257 SDK 与 0.254 JAR 运行 `verify-embed-sdk-acceptance.ps1`，`EMBED SDK NODE HOST ACCEPTANCE PASSED`、`run.completed`、`lastSequence=7`、`listLimits=true`，exit 0。
- waitForRun 超时修复后 Chrome 回归（v0.259）：当前 v0.258 SDK 与 0.254 JAR 显式 Chrome 159 完整 smoke，exit 0，`browserName=chrome`；覆盖 v0.257 deadline/挂起 fetch 修复后的合法路径。
- v0.259 当前树 package 与双浏览器复验（v0.260）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.259 JAR；以该新 JAR 在 Edge 与 Chrome 运行当前验收页，均 exit 0。
- 官方 MCP SDK 本地协议验收复验（v0.261）：当前 v0.260 树运行 `verify-mcp-sdk-acceptance.ps1 -MavenSettings target\local-build-settings.xml -MavenRepoLocal target\build-m2`；`OfficialMcpSdkAcceptance` 1/1、BUILD SUCCESS、`OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0；仍是本地回环协议对端，不是外部 MCP 服务器验收。
- SDK 类型声明 JSDoc 同步（v0.262）：`.d.mts` 构造函数注释记录 baseUrl 禁 userinfo/query/fragment 与 token 非空白/无 CR-LF；`waitForRun` 注释记录 timeout 也约束挂起 getRun、无 signal 时 deadline abort、有 signal 时原 signal 透传且超时仅 reject `wait_timeout`；仅类型注释改动，Node/tsc 复验通过。
- 当前树 PostgreSQL 16 实库复验（v0.263）：`verify-postgres.ps1 -HostPort 55527 -MavenRepoLocal target\build-m2` 在 v0.262 当前树通过 **329/329、0 skipped**，`PostgreSQL acceptance passed`，一次性 `agentx-pg-verify` 容器已清理；日志 `target/postgres-acceptance-v0263.log`。
- 当前树 PostgreSQL 备份/恢复演练（v0.264）：`verify-postgres-backup-restore.ps1 -HostPort 55528 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml` 通过 **329/329、0 skipped**后 `pg_dump -Fc`/`pg_restore`；恢复库 schema 版本 12、13 个 AgentX 表行数一致；一次性容器已清理；日志 `target/postgres-backup-restore-v0264.log`。
- Chat 发送结束清理 AbortController（v0.265）：`sendMessage` 的 finally 在 `_abort === controller` 时清 `_abort` 并 `controller.abort()`；释放成功结束后仍残留的 controller，也可中止 `waitForRun` 超时后仍在途的单次 getRun（caller signal 超时不自动 abort）。Chat 测试断言完成后请求 signal.aborted=true；Node 25/25、tsc 0；Edge 复验 exit 0。
- Chat controller 清理后 Chrome 回归（v0.266）：当前 v0.265 SDK 与 0.259 JAR 显式 Chrome 159 完整 smoke，exit 0，`browserName=chrome`；覆盖发送结束 abort 清理后的合法路径。
- v0.266 当前树 package 与双浏览器复验（v0.267）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.266 JAR；以该新 JAR 在 Edge 与 Chrome 运行当前验收页，均 exit 0。
- SDK 禁用响应缓存与重定向（v0.268）：`AgentXEmbedClient.requestWithMeta` 与 `streamRun` fetch init 增加 `cache:'no-store'`、`redirect:'error'`；避免敏感 GET 响应落入浏览器 HTTP 缓存、避免带 bearer 的请求自动跟随重定向；测试断言 listSessions init，Node 25/25、tsc 0，Node 第二宿主和 Edge 复验通过。
- SDK fetch 加固后 Chrome 回归（v0.269）：当前 v0.268 SDK 与 0.266 JAR 显式 Chrome 159 完整 smoke，exit 0，`browserName=chrome`；覆盖 `cache:'no-store'`/`redirect:'error'` 合法路径。
- 服务端 API 响应统一 no-store（v0.270）：WebMvc interceptor 对 `/v1/**` preHandle 设置 `Cache-Control: no-store`，所有 embed 响应不依赖客户端自设缓存策略；CORS 审计响应测试新增断言；Maven 当前树 **329/325/4 skipped**，BUILD SUCCESS，生成 0.269 JAR。
- API no-store 策略后双浏览器回归（v0.271）：以含 no-store interceptor 的 0.269 JAR 与当前 v0.270 SDK/验收页在 Edge、Chrome 运行完整 smoke，均 exit 0。
- SSE fetch 加固测试覆盖（v0.272）：SDK SSE 测试包装 fetch 捕获 `streamRun` init，断言 `cache==='no-store'`、`redirect==='error'`；仅测试改动，Node 25/25、tsc 0。
- API no-store 后 PostgreSQL 16 实库复验（v0.273）：`verify-postgres.ps1 -HostPort 55529 -MavenRepoLocal target\build-m2` 在 v0.272 当前树通过 **329/329、0 skipped**；一次性容器已清理；日志 `target/postgres-acceptance-v0273.log`。
- SDK 重定向拒绝行为测试（v0.274）：SDK 首测增加真实 302 服务端：`listSessions()` 必须 reject 且目标 `/redirected-target` 未被访问；证明 `redirect:'error'` 实际阻止跟随，仅测试改动；Node 25/25、tsc 0。
- v0.274 当前树 package 复验（v0.275）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成含 no-store 策略的 0.274 JAR（58,623,468 bytes）。
- no-store 当前 JAR Node 第二宿主复验（v0.276）：0.274 JAR + 当前 v0.274 SDK，`verify-embed-sdk-acceptance.ps1` 成功，run completed、lastSequence=7、listLimits=true、`EMBED SDK NODE HOST ACCEPTANCE PASSED`，日志 `target/node-host-v0276.log`。
- 当前 0.274 JAR 双浏览器复验（v0.277）：当前 v0.274 SDK 与 0.274 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0277*.log`。
- API no-store 后 PostgreSQL 备份/恢复演练复验（v0.278）：`verify-postgres-backup-restore.ps1 -HostPort 55530 ...` 通过 **329/329、0 skipped** 后 `pg_dump`/`pg_restore`；恢复库 schema 版本 12、13 张表行数一致；容器已清理；日志 `target/postgres-backup-restore-v0278.log`。
- 官方 MCP SDK 本地协议验收再次复验（v0.279）：当前树显式运行 `verify-mcp-sdk-acceptance.ps1`：`OfficialMcpSdkAcceptance` **1/1**、BUILD SUCCESS、`OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0；仍是本地回环对端，不是外部 MCP 验收；日志 `target/mcp-sdk-v0279.log`。
- v0.279 当前树 package 复验（v0.280）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.279 JAR（58,623,474 bytes）。
- 0.279 JAR Node 第二宿主复验（v0.281）：当前 0.279 JAR + 当前 v0.279 SDK 运行 `verify-embed-sdk-acceptance.ps1` 成功，`EMBED SDK NODE HOST ACCEPTANCE PASSED`，lastSequence=7、listLimits=true；日志 `target/node-host-v0281.log`。
- 0.279 JAR 双浏览器复验（v0.282）：当前 v0.279 SDK 与 0.279 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0282*.log`。
- v0.282 当前树 package 复验（v0.283）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.282 JAR（58,623,469 bytes）。
- 0.282 JAR Node 第二宿主复验（v0.284）：当前 0.282 JAR + 当前 SDK 运行 `verify-embed-sdk-acceptance.ps1` 成功，`EMBED SDK NODE HOST ACCEPTANCE PASSED`，lastSequence=7、listLimits=true；日志 `target/node-host-v0284.log`。
- 0.282 JAR 双浏览器复验（v0.285）：当前 SDK 与 0.282 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0285*.log`。
- v0.285 当前树 package 复验（v0.286）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.285 JAR（58,623,477 bytes）。
- 0.285 JAR Node 第二宿主复验（v0.287）：当前 0.285 JAR + 当前 SDK 运行 `verify-embed-sdk-acceptance.ps1` 成功，`EMBED SDK NODE HOST ACCEPTANCE PASSED`，lastSequence=7、listLimits=true；日志 `target/node-host-v0287.log`。
- 0.285 JAR 双浏览器复验（v0.288）：当前 SDK 与 0.285 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0288*.log`。
- v0.288 当前树 package 复验（v0.289）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.288 JAR（58,623,469 bytes）。
- 0.288 JAR Node 第二宿主复验（v0.290）：当前 0.288 JAR + 当前 SDK 运行 `verify-embed-sdk-acceptance.ps1` 成功，`EMBED SDK NODE HOST ACCEPTANCE PASSED`，lastSequence=7、listLimits=true；日志 `target/node-host-v0290.log`。
- 0.288 JAR 双浏览器复验（v0.291）：当前 SDK 与 0.288 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0291*.log`。
- v0.291 当前树 package 复验（v0.292）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.291 JAR（58,623,462 bytes）。
- 0.291 JAR Node 第二宿主复验（v0.293）：当前 0.291 JAR + 当前 SDK 运行 `verify-embed-sdk-acceptance.ps1` 成功，`EMBED SDK NODE HOST ACCEPTANCE PASSED`，lastSequence=7、listLimits=true；日志 `target/node-host-v0293.log`。
- 0.291 JAR 双浏览器复验（v0.294）：当前 SDK 与 0.291 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0294*.log`。
- v0.294 当前树 package 复验（v0.295）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.294 JAR（58,623,469 bytes）。
- 0.294 JAR Node 第二宿主复验（v0.296）：当前 0.294 JAR + 当前 SDK 运行 `verify-embed-sdk-acceptance.ps1` 成功，`EMBED SDK NODE HOST ACCEPTANCE PASSED`，lastSequence=7、listLimits=true；日志 `target/node-host-v0296.log`。
- 0.294 JAR 双浏览器复验（v0.297）：当前 SDK 与 0.294 JAR 在 Edge、Chrome 完整真实 smoke 均 exit 0；日志 `target/browser-acceptance-v0297*.log`。
- v0.297 当前树 package 复验（v0.298）：默认 Maven `package` **329 run / 0 failures / 0 errors / 4 skipped**、BUILD SUCCESS，生成 0.297 JAR（58,623,472 bytes）。
- 连接器的认证方式支持按用户委派：宿主通过 `DelegatedCredentialProvider` 按已认证的 run 上下文返回短时凭据，平台每次调用解析一次并写入工具配置的 `credential-header`；无凭据、提供方异常或空结果时安全失败且不联系上游，不回退到共享 token，凭据不进入日志、事件或持久化。
- 运行取消/租约失效会被执行器感知，取消模型上游订阅、调用运行时中断钩子、中断工具执行线程并取消底层 HTTP 请求。
- 启动时由版本化迁移管理数据库结构：新库依次应用 V1–V13（当前 schema 版本 **13**），已有 v0.3–v0.16 的数据库按列特征接管版本并原地补齐 lease、attempts、data_json、写工具审批、run 角色快照、配额/成本窗口、按用户 OAuth 连接、SIEM 调度游标、审批投票表、迁移校验历史、审批决定理由与 Agent 配置/版本表（V13）等变更，重复启动不会重复执行；已记录脚本校验和不匹配会拒绝启动。
- **已在真实 PostgreSQL 16.16 容器验收**：并发首次建库（修复了 PostgreSQL `CREATE TABLE IF NOT EXISTS` 并发 `pg_type` 冲突竞态）、v0.3 原地升级、8 worker 领取 32 run 原子竞争、租约 fencing、200 个并发 delta/工具事件 + 审批事件序号连续、40 轮创建审批与取消竞态零残留 PENDING，以及完整 Spring Boot HTTP + 后台 worker 全链路。
- 共 **326 个测试**（322 个默认套件 + 4 个 PostgreSQL 实库验收），覆盖令牌、签名密钥轮换与角色声明、跨用户访问、运行状态机、并发领取/终结/幂等、SSE 回放、取消传播与工具中断、异步 worker、租约心跳/过期回收、数据库持久化、迁移升级、服务重启、AgentScope 流式/失败映射、工具调用链、HTTP 只读/写连接器、OpenAPI 只读/写受控导入、受控 MCP 客户端（握手、分页、JSON/SSE、白名单分类与作用域、按用户委派凭据）、按用户委派凭据、OAuth client-credentials 连接器凭据、按用户 OAuth 授权码连接、会话历史、token 预算、运行限流与 token 配额、模型成本估算、成本配额、连接器访问策略、写工具审批事件与参数保留期、独立审批人角色、四眼审批与跨 run 待审批队列、待审批队列过滤与游标分页、批量审批逐项决策与部分失败结果、连接器角色门与 run 角色快照、连接器工具调用审计、审计查询过滤与游标分页、审计元数据导出、工具调用审计聚合、审批等待释放 worker 槽位、浏览器 CORS 白名单，以及写工具跨模块端到端闭环。

- 另有 1 个显式运行的官方 MCP SDK 协议验收（`OfficialMcpSdkAcceptance`，不匹配默认 `*Test` 命名，因此不计入上表 326 个默认测试；需 Node/npm）。
- 另有 23 个嵌入 SDK 的 Node 内置测试：`node embed-sdk/test/agentx-embed.test.mjs`（10：请求头/JSON/幂等键、结构化错误、会话列表 cursor、运行列表 cursor、分块 SSE 解析与 `after` 续传、轮询终态/超时、审批/投票/待办/批量审批辅助方法、当前配额查询、用户 OAuth 连接辅助、审计查询/汇总/导出/SIEM 投递）+ `node embed-sdk/test/agentx-chat.test.mjs`（7：jsdom Web Component 流式气泡/公共事件、429 安全错误、主题变量/观察属性、session-id 续接/新建清理、可访问性 region/log/aria-busy 语义、Escape 键盘取消、输入法组合态 Enter 不发送）+ `node embed-sdk/test/iframe-config.test.mjs`（4：iframe fragment 解析/规范化、缺失/不安全 URL/token 长度错误且不回显 token、可选 session-id 解析与超长拒绝、可选 theme 取值与非法拒绝）+ `node embed-sdk/test/iframe-host.test.mjs`（2：attachAgentXFrame 设置 fragment/应用 resize/清理、无效配置不设置 src）；运行时无第三方依赖，jsdom 仅为 devDependency，不计入默认 Maven 测试。

## 当前边界

这个版本刻意没有实现的，不要误用为生产能力：

- **真实模型运行时是可选且已在当前环境在线验收**：`agentx.runtime=echo` 默认只回显；切到 `agentscope` 需要 `DASHSCOPE_API_KEY`。2026-12-25 已用 qwen-plus 完成真实在线 run（`run_6ffbe9b79bc2435eb934d110391a236c` succeeded，含 `model.usage=1`）和真实模型→官方 MCP SDK 本地只读工具链（`run_b2552455611f48a8810b969d45a2845b` succeeded，`sdk_echo`）；验收记录见[运行手册](architecture/0035-acceptance-runbook.md)，不代表供应商 SLA 或持续在线保证。
- **对话历史是有界文本快照，不是长期记忆**：同一会话最多带最近 10 个成功 run 的输入和最终回复（默认 32,000 字符预算）。没有 RAG、向量记忆、摘要/压缩、历史编辑、会话分支或跨会话记忆；每轮仍创建新的 `ReActAgent`。预算按字符而非 token 计量，超限时只保留连续的最新历史。
- **用量依赖 provider 报告，不是费用系统**：`model.usage` 只记录模型返回的 token 数据和其自报耗时；缺失 usage 的调用没有可比数据，不做字符到 token 的推测。已有 v0.30 按主体的 run-start/token 配额、v0.34 价格表 `model.cost` 估算、v0.36 成本配额、v0.44 配额覆盖、v0.67/v0.69 阈值告警评估与手动/定时 webhook、v0.70 admin 成本汇总、v0.71 只读供应商结算 CSV 对账脚本。仍没有供应商 API 对账、发票解析、币种换算、价格生效历史、账单/按用户归因或价格 API；run 预算、token/成本配额与成本事件都只在该次调用的用量事件写入后才发生，不能阻止已经发生的模型费用。
- **默认没有任何工具，连接器默认关闭**：HTTP 连接器默认关闭且没有预置工具；`ReadOnlyToolProvider` / `WriteToolProvider` 缺失时工具集为空。写连接器虽内置 `HttpWriteTool`，但必须由宿主在 `write-tools` 显式声明并通过审批后才执行；没有预置业务工具或业务写实现。
- **连接器凭据是宿主实现的身份，不是平台令牌系统**：静态请求头来自配置/环境变量，是共享连接器身份，不会自动按用户委派。v0.13 提供的 `DelegatedCredentialProvider` 让宿主按已认证 run 上下文解析并按用户发送短时凭据，宿主 provider 的凭据不被平台缓存、也不由平台刷新/撤销/轮换。v0.32 提供 OAuth 2.0 client-credentials 的连接器级共享身份（按 `allowed-tools` 缓存/刷新/管理员撤销，见上文）；v0.38 另有按用户授权码 + PKCE 的连接（token 加密存储/refresh/revoke，见上文）。仍没有完整的连接器级 RBAC（v0.17 只有 `allowed-roles` 角色门，v0.31 有只收窄的访问策略）或集中密钥管理。provider 由宿主实现，必须线程安全、不能串用用户凭据；只有 allowlist 过滤不够：远端系统必须按业务资源继续授权，否则共享 token 可能把其他用户的数据暴露给获准使用该工具的任意用户。
- **签名密钥轮换是启动时静态 key ring**：只支持“新密钥签发、旧密钥验证、过期后移除”的手工流程；没有 KMS/HSM、自动轮换、热加载、JWKS 或 token 撤销列表。`verification-keys` 仅在启动时读取；删除仍被使用的旧验证 key 会立即撤销由它签发的未过期 token。轮换负责配置与重启，仍由宿主运维完成。
- **工具授权是宿主责任**：provider 必须按已认证的 tenant/workspace/user/agent 过滤工具，工具自身仍要校验资源归属。`ReadOnlyTool` / `WriteTool` 是接口约定，不是强制沙箱。
- **写审批已有四眼与多人票数门槛，但不是顺序多级审批/条件批准**：默认由 run 所属用户的 embed token 确认；`require-independent-approver` 时 owner 即使带 `approver` 也不能自批。v0.55 的 `required-approvals` 1..10 要求不同 externalUserId 的 approver 累积投票，达到门槛才 APPROVED，任一 reject 立即 REJECTED；v0.60 支持可选决定理由（最长 500 字符，不进入公共审批事件），v0.64 支持查询投票历史；v0.22 跨 run 待审批队列支持过滤/keyset 游标，v0.26 批量决定（1–50 项、非原子，逐项复用授权），v0.29 等待时释放 worker 槽位但仍无可跨重启恢复的持久化挂起。仍没有审批人目录、权限等级、条件/自动批准、顺序多级审批链、可撤销投票、补偿对账或跨重启自动恢复。
- **审计只覆盖工具调用生命周期事件**：`GET /v1/audit/tool-calls` 只对 `auditor` 角色开放，按 token 的 tenant/workspace/agent 返回工具事件元数据，不返回参数、结果、错误文案、模型文本或审批细节；v0.20 支持 `runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to` 过滤和 `X-AgentX-Audit-Next-Cursor` keyset 游标分页；v0.21 支持同范围 CSV/JSON Lines 有界导出；v0.28 新增时间窗有界的只读聚合；v0.132/v0.133 增加 admin-key-only 全局审计列表与导出，v0.122 增加全局聚合，v0.145 增加 admin 全局 UTC hour/day 时间线（仅计数/工具名）；v0.45 支持手动 SIEM webhook，v0.53 支持可选内部调度与游标，v0.65 增加 admin 游标状态与粗粒度重置重放（下一次 tick 从最早事件至少一次重投）。仍没有通用审计平台、保留期配置、任意自定义时间桶/跨 scope 下钻聚合、死信队列或逐条重放。
- **CORS 白名单是启动时精确 origin 配置**：默认关闭；仅允许 `agentx.cors.allowed-origins` 中的 http(s) 精确 origin，不支持通配符/子域/路径，需重启生效。`/v1/**` 的预检只允许 Authorization、Content-Type、Idempotency-Key、Accept、Last-Event-ID；不开放 `X-AgentX-Admin-Key`、不使用 credentials；v0.20 起响应头只额外暴露 `X-AgentX-Audit-Next-Cursor`，v0.22 增加 `X-AgentX-Approval-Next-Cursor`，v0.73 增加 `X-AgentX-Session-Next-Cursor`，v0.80 增加 `X-AgentX-Run-Next-Cursor`，v0.204 增加 `X-AgentX-Run-Event-Next-After`，v0.207 增加 `X-AgentX-Approval-Vote-Next-Cursor`（均不使用 `*`）；CORS 不是授权，所有认证与 scope 校验仍照常执行。
- **写工具幂等与补偿未实现**：审批只保证“先确认再调用”，不保证外部写入可重试/可撤销；宿主工具自身必须实现幂等。审批通过后已开始的写操作不能被取消、租约过期或进程崩溃回滚；崩溃可能留下 `approved` 但结果未知的记录。
- **PostgreSQL 备份/恢复演练已完成（v0.47），但迁移回滚仍未做**：一次性 PostgreSQL 16 容器上已实跑 `pg_dump -Fc` → `pg_restore` 到新数据库并比对 schema 版本与全部 AgentX 表行数（`scripts/verify-postgres-backup-restore.ps1`）；v0.56 已有迁移脚本 SHA-256 校验；仍无迁移回滚（down migration）、生产级定时备份策略和长时间高并发 soak 测试。
- **迁移没有回滚，v0.56 起有校验和**：启动迁移器只支持向前的加法步骤和单一版本记录；v0.47 已做 PostgreSQL 备份/恢复演练，v0.56 在 V11 历史表中记录/校验脚本 SHA-256，但没有 down migration 或零停机迁移。v0.2 及更早的 timestamp schema 不会自动转换，需要导出并重建（v0.1 只有内存存储）。
- **不自动重跑失联 run**：排队中的 run 会在服务重启后重新领取；租约过期的 `RUNNING` run 会被识别并置为 `FAILED`，不会自动再执行一次，因为可能已经产生业务副作用。需要显式重试策略（租约时钟目前依赖应用实例时钟同步）。
- **取消是协作式的，不回滚外部已发出的写**：取消后约一个 `cancel-check-interval`（默认 250ms）内取消模型订阅、中断工具线程并取消 HTTP 交换；但跨实例检测依赖数据库读取可见性，已经开始的外部写调用不会被撤销，模型若忽略中断也不能保证毫秒级强杀。非 HTTP 宿主自定义 `WriteTool` 若自行吞掉 `InterruptedException` 仍需自行配合中断。
- **事件分发仍是数据库轮询**：正确性不依赖进程内广播，适合先跑通；高并发下需要 PostgreSQL NOTIFY、消息总线或长轮询优化。每个 delta 目前仍是一次数据库事务。
- **连接器范围有限**：只有配置驱动的 HTTP GET（只读）与 POST/PUT/PATCH/DELETE（写，经审批）；v0.23 可从 OpenAPI 3.0/3.1 JSON 的只读 `openapi` 列表导入显式命名的 GET 操作（仅 path/query 标量，无 requestBody），v0.24 可从独立的 `openapi-write` 列表导入显式命名的 POST/PUT/PATCH/DELETE 操作（仅 path/query 标量与 `application/json` 对象 body 的顶层标量属性）。两个列表都不导入 header/cookie 参数、外部 `$ref` 或 operation-level server，也不读取 spec 的 security schemes。v0.25 增加受控 MCP 客户端：仅支持管理员配置的 Streamable HTTP 端点、启动时 `tools/list` 快照、显式 `allowed-tools` 白名单与 `read-only-tools` 分类；只有 `type: text` 内容或 `structuredContent` 会返回，忽略服务器 `readOnlyHint`。v0.27 可用 `credential-header` + `DelegatedCredentialProvider` 为 MCP 工具调用按用户解析凭据；v0.87 支持 admin 手动刷新 MCP 工具目录，v0.88 支持可选定时刷新；v0.32/v0.38 分别提供 OAuth client-credentials 与按用户授权码连接。启动发现仍依赖静态引导 header；仍没有 stdio/SSE 服务器推送传输、MCP 通知式动态工具发现（刷新仅手动/定时）、MCP sampling/roots/elicitation、GraphQL、SAML/OIDC 连接器或具体业务系统实现。不要给模型任意 URL、请求头或 HTTP 方法。
- **嵌入体验有 SDK/Web Component/iframe，但不是完整 UI 产品**：v0.48 提供无依赖 `AgentXEmbedClient`，v0.50 提供 `<agentx-chat>`，v0.52 提供 iframe 页面与 fragment 配置，v0.57 起 SDK 支持审批辅助，v0.112/v0.113 增加 iframe 高度通知与 host helper，v0.118/v0.119 增加 Web Component TypeScript 类型与事件类型；v0.177/0.179 的 `sendMessage`/`cancel` 成功时 resolve 最终/取消后的 `RunView`，v0.180/0.198 暴露只读 `sessionId`/`runId`/`isSending`，v0.188 `sendMessage` 支持可选 `idempotencyKey`。SDK 侧 v0.183/0.186/0.190 支持 events/run approvals/votes 的 `limit`，v0.195/0.196 支持 run `createdBefore` 与 session `updatedBefore` 严格上界（均可与既有过滤/游标组合），v0.211 增加 `getApproval`，v0.217–v0.221 增加 events/approvals/votes/sessions/runs/ownedRuns/pending/audit 自动翻页 async iterator，v0.224/0.226/0.227 增加 opaque cursor 循环检测与事件数值 cursor 校验；v0.230–v0.235 为所有公开网络方法补齐可选 AbortSignal（等待轮询、列表/迭代器、读取、写请求、OAuth 授权、审计导出/交付），v0.237–v0.238 让 Chat 的初始请求共用 signal、清空旧 runId 并在当前 runId 已知前禁用 Stop；v0.228/v0.233/v0.239 用 Windows Edge 159 与 Chrome 159 通过当前树双浏览器 smoke（含 `a11ySemantics` 与 CDP AX tree 基础检查），但不代表 Firefox/Safari/移动端矩阵。仍没有完整 UI 皮肤、审批面板、严格 iframe sandbox/CSP 安全验收或完整可访问性验收。
- **管理控制台已支持多账号与企业角色，但不是完整 IdP（v0.300）**：`agentx.console.enabled` 默认关闭；管理员来自部署配置的 `admins[]`（或旧单管理员兼容），角色包含 `platform_admin`/`workspace_admin`/`auditor`/`approver`；会话跨实例持久化、注销全局失效，默认 30 分钟过期。仍不是 OIDC/SSO、在线用户管理或完整 RBAC 管理产品；审批人仍是独立 Cookie/凭据的静态目录，管理员身份不会自动审批或核销。没有 Agent/版本物理删除、在线编辑连接器地址/凭据或真实 ERP 写入。
- **模型路由与 Agent 发布版本（v0.300）**：服务端 `agentx.agents.models.<ref>` 注册多个模型，运行时按 pinned `modelRef` 真实路由；未托管 Run 使用 `default`，缺失引用固定失败不回退。模型端点、base URL 与 API Key 只在服务端配置中，编辑器仍禁止绑定写工具，写操作继续完全走既有 `WriteToolProvider`/审批/作用域/角色门。连接器策略版本可发布/回滚但只能收窄静态基线；归档 Agent 拒绝新 Run，历史 Run/版本仍可读；仍不提供模型评测、A/B 分流、自动回滚或多模型供应商框架管理。
- **`agentx.runtime=contract` 与 `agentx.console.acceptance.enabled` 只用于本地验收**：contract 运行时是确定性测试替身，回复只含版本、提示词摘要与工具名，不是语言模型；acceptance 接口默认关闭，只在本地浏览器验收中创建一个真实 PENDING 审批种子，不调用写工具。二者不能当作真实模型/真实审批写链路或生产功能验收。
- **仍没有 OIDC/SSO、审批人目录与计费**：已有 v0.30/v0.36/v0.44 配额/限流/成本配额、v0.17 `allowed-roles` 连接器角色门、v0.58 角色目录与 `GET /v1/admin/roles`、v0.55 审批票数门槛、v0.300 控制台多账号角色与策略版本；仍没有 OIDC/SSO、审批人目录、完整 IdP/RBAC 管理或真实账单/计费系统。
- **测试引擎**：受当前可验证工具链约束，测试使用 JUnit 5.11.4 和显式 Spring 启动方式；不依赖 `spring-boot-starter-test` 的 JUnit 6 集成。后续可在正常联网 CI 上升级。

## 目录

```text
agentx-platform/
├── agentx-protocol/   公共 wire contract；无框架依赖
├── agentx-core/       租户上下文、会话、运行、事件、运行时端口
├── agentx-persistence-jdbc/  JDBC 存储适配器、事务化 RunStore 与 schema
├── agentx-connector-http/ 配置驱动的 HTTP GET 只读工具与 HTTP 写工具（不依赖 Spring）
├── agentx-connector-mcp/  受控 Streamable HTTP MCP 客户端与白名单工具映射（不依赖 Spring）
├── agentx-runtime-agentscope/  AgentScope Java 适配器（只依赖核心端口）
├── agentx-server/     Spring MVC HTTP 适配器与开发用运行时
├── agentx-console/    Vue 3 + TypeScript + Vite 试点管理控制台及浏览器验收脚本
├── embed-sdk/         浏览器 SDK、Web Component 与 Node/真实浏览器验收
├── scripts/           统一验收入口 verify-all.ps1、实库/浏览器/控制台验收脚本
├── architecture/      平台决策、边界和公共 API 说明
├── CHANGELOG.md       已完成版本的里程碑记录
├── AGENTS.md          本子项目的开发约束
└── pom.xml            独立 Maven reactor
```

模块依赖只能指向内侧：

```text
agentx-server ──► agentx-persistence-jdbc ──► agentx-core ──► agentx-protocol
      │                 ▲                         ▲
      ├─────────────────┘                         │
      ├──► agentx-runtime-agentscope ─────────────┤
      ├──► agentx-connector-http ─────────────────┤
      └──► agentx-connector-mcp ──────────────────┘
```

`agentx-core` 不导入 Spring，也不导入任何模型/运行时框架。AgentScope 或后续数据库适配器只能实现 `agentx-core` 中的端口，不能进入公共协议。

## 本地运行

要求 Java 17+、Maven 3.9+。

```powershell
cd agentx-platform
$env:AGENTX_SIGNING_SECRET = "<replace-with-a-random-secret-of-at-least-32-bytes>"
$env:AGENTX_ADMIN_KEY = "<replace-with-a-random-admin-key-of-at-least-24-characters>"
# 可选：轮换期间仍接受的旧 admin key，逗号分隔
$env:AGENTX_ADMIN_VERIFICATION_KEYS = "<old-key-1>,<old-key-2>"

mvn -pl agentx-server -am package -DskipTests
java -jar agentx-server\target\agentx-server-0.300.0-SNAPSHOT.jar
```

服务默认监听 `8080`，可用 `AGENTX_PORT` 覆盖。没有配置密钥时服务会启动失败，这是有意的：不要在生产使用默认 secret。

**v0.68 admin key 轮换**：`agentx.security.admin-key`（`AGENTX_ADMIN_KEY`）仍是当前 key；`agentx.security.admin-verification-keys`（`AGENTX_ADMIN_VERIFICATION_KEYS`，逗号分隔）是可选的仅验证旧 key 列表。所有 key 必须至少 24 字符且两两不同；只配置空白项忽略，短/重复配置启动失败。轮换步骤：新 key 设为 `admin-key` 并把旧 key 放入验证列表 → 重启/deploy → 调用方切到新 key → 从验证列表移除旧 key → 重启后旧 key 立即失效（全部使用恒定时间摘要比较，不打印 key）。没有 KMS、自动轮换、管理角色或在线吊销；验证列表中的旧 key 也拥有管理员接口访问权（只是不再作为当前 key 签发/配置）。

默认使用当前目录的 `./agentx.db` SQLite 文件数据库，首次启动会按 `db/migration/V1..V17` 建库，已有 v0.3–v0.16 的本地库会原地升级，无需单独安装数据库。**SQLite 只用于本地开发，不应作为生产存储。** 生产部署应把以下三项指向 PostgreSQL：

```powershell
$env:AGENTX_DB_URL = "jdbc:postgresql://<host>:5432/agentx"
$env:AGENTX_DB_USER = "<db-user>"
$env:AGENTX_DB_PASSWORD = "<db-password>"
```

同一镜像/同一代码只改变这些部署配置。PostgreSQL 16 已完成实库验收，可用脚本一键复现（自动启动一次性 Docker 容器、跑全量测试并清理）：

```powershell
./scripts/verify-postgres.ps1
# 如果默认 localRepository 不可写，传入工作区内 Maven 仓库路径：
# ./scripts/verify-postgres.ps1 -MavenRepoLocal "E:\path\to\agentx-platform\target\build-m2"
```

### 统一验收与报告（v0.299）

`scripts/verify-all.ps1` 是本轮唯一验收入口，要求 Java 17+、Maven 3.9+、Node 22+。若 PATH 上的 `node` 不是 22+，用 `-NodePath` 或 `AGENTX_NODE_PATH` 指向 Node 22；脚本会按根 `pom.xml` 的版本精确选择 `agentx-server\target\agentx-server-<version>.jar`，校验 manifest 与 SHA-256，并把同一个 JAR 路径传给所有依赖 JAR 的验收脚本，不会按最近修改时间挑到旧 JAR。

```powershell
cd agentx-platform

# Local：Maven package（含默认测试）、SDK 单测/类型检查、Node 宿主；
# 存在 agentx-console/package.json 时追加前端单测、类型检查和生产构建
./scripts/verify-all.ps1 -Profile Local `
  -NodePath 'D:\project\nvm\v22.17.1\node.exe'

# 传入 Maven settings / 本地仓库（路径可相对仓库根）
./scripts/verify-all.ps1 -Profile Local `
  -NodePath 'D:\project\nvm\v22.17.1\node.exe' `
  -MavenSettings 'target\local-build-settings.xml' `
  -MavenRepoLocal 'target\build-m2'

# Full：Local + PostgreSQL 16 实库 + 官方 MCP SDK 本地对端 + 管理观测 +
# Edge/Chrome 浏览器矩阵 + 控制台端到端
./scripts/verify-all.ps1 -Profile Full `
  -NodePath 'D:\project\nvm\v22.17.1\node.exe'

# 验收入口自身的脚本测试：成功、子命令失败、缺依赖/缺 Docker、Full 接线与旧 JAR 干扰
./scripts/verify-all.tests.ps1
```

每次运行在 `target/verification/<run>/` 生成 `report.json`、`summary.md` 与各步骤日志。报告只包含提交、工作区是否有变更（布尔及文件数）、版本、Java/Maven/Node 版本、Docker/浏览器可用性布尔、选择的服务端 JAR 路径/manifest/SHA-256、各步骤耗时/结果/退出码和安全原因；不记录令牌、凭据、提示词正文或原始工具参数，并在写入前检查敏感模式。成功退出码 0；失败（子命令/校验）退出码 1 并停止后续步骤；缺必需环境标记 **BLOCKED** 退出码 2。失败的步骤会在摘要的 `First non-passing step` 和各步骤日志中指明；本次启动的子进程、临时数据库、浏览器 profile 由各子脚本 `finally` 清理。

**排错**：

- `Node 22 or newer is not available`：默认 `node` 可能是旧版；传 `-NodePath` 或在当前 shell 设置 `AGENTX_NODE_PATH`。Full/Local 的 SDK 与宿主步骤都需要 Node 22。
- Maven 依赖/仓库不可写：传 `-MavenRepoLocal`（可指向仓库内目录）和 `-MavenSettings`；两者都会传给 `verify-postgres.ps1` 和 MCP 验收脚本。
- 某个子步骤失败：先看 `summary.md` 的 `First non-passing step`，再打开同一运行目录下对应编号的 `<nn>-<step>.log`；不要直接改脚本跳过步骤。
- `Full` 报 `Docker engine is not running`：启动 Docker Desktop/引擎后重试，或用 `-PgJdbcUrl`（仅用于已有 PostgreSQL 16 测试实例，会重置其 `public` schema，禁止指向共享/生产库）；缺 Edge/Chrome 时用 `-EdgePath`/`-ChromePath`。
- `Current build artifact is missing`：根 `pom.xml` 版本与 Maven 实际生成 JAR 名不一致；先让 `mvn package` 成功，勿手动放入不同版本 JAR 绕过。
- 首次在干净检出运行：若 `embed-sdk/node_modules`、`agentx-console/node_modules` 或 `acceptance/mcp-sdk/node_modules` 不存在，脚本会执行锁定版本的 `npm ci`；需要可访问 npm registry（或预先缓存）。`mvn clean` 会删除仓库根 `target/`（包括历史报告），需要保留报告时先复制。

### 管理控制台（v0.299，默认关闭）

控制台是独立前端包 `agentx-console/`（Vue 3 + TypeScript + Vite），服务端默认配置 `agentx.console.enabled=false`，此时 `/console/**` 与管理 API 全部不可用。启用需要服务端启动密钥（`AGENTX_SIGNING_SECRET`、`AGENTX_ADMIN_KEY`），并配置试点管理员与作用域；口令只通过部署环境变量提供，不写入源码、前端产物或日志：

```powershell
cd agentx-platform
Push-Location agentx-console
npm ci
npm run build
Pop-Location
mvn -pl agentx-server -am package -DskipTests

$env:AGENTX_CONSOLE_ENABLED = 'true'
$env:AGENTX_CONSOLE_STATIC_DIR = (Join-Path (Get-Location) 'agentx-console\dist')
$env:AGENTX_CONSOLE_ADMIN_USERNAME = 'pilot-admin'
$env:AGENTX_CONSOLE_ADMIN_PASSWORD = '<随机试点管理员口令，至少 12 字符>'
$env:AGENTX_CONSOLE_TENANT_ID = 'tenant-local'
$env:AGENTX_CONSOLE_WORKSPACE_ID = 'workspace-local'
# 可选：独立审批人身份（不使用管理员会话/角色；不配置时审批入口隐藏）
$env:AGENTX_CONSOLE_APPROVER_USERNAME = 'pilot-approver'
$env:AGENTX_CONSOLE_APPROVER_PASSWORD = '<随机审批人口令，至少 12 字符>'
$env:AGENTX_CONSOLE_APPROVER_TENANT_ID = 'tenant-local'
$env:AGENTX_CONSOLE_APPROVER_WORKSPACE_ID = 'workspace-local'
$env:AGENTX_CONSOLE_APPROVER_AGENT_ID = 'support-assistant'
$env:AGENTX_CONSOLE_APPROVER_EXTERNAL_USER_ID = 'approver-local'

java -jar agentx-server\target\agentx-server-0.300.0-SNAPSHOT.jar
# 浏览器打开 http://127.0.0.1:8080/console/
```

控制台会话 Cookie 为 HttpOnly、SameSite=Strict、Path=/console，HTTPS 或 `agentx.console.cookie-secure=true` 时带 Secure；会话默认 30 分钟过期（`AGENTX_CONSOLE_SESSION_TTL_MINUTES`），注销后旧 Cookie 重放被拒绝。写请求需要会话内的 `X-AgentX-CSRF-Token` 并要求同源 Origin。`GET /console/api/auth/session` 只返回当前会话信息，不返回管理员密钥；调试 token 通过 `POST /console/api/agents/{agentId}/debug-token` 单独签发且只存于页面内存。前端目录、测试/构建命令和脱敏配置示例见 [控制台说明](agentx-console/README.md)。

编辑器只允许绑定只读工具名（发布时校验当前作用域工具目录，运行时再与当前授权取交集）；模型端点/密钥只在服务端启动配置中。`agentx.runtime=contract` 是本地验收用确定性运行时（回复只包含版本、提示词摘要和工具名，不是模型）；生产默认仍是 `echo`。`agentx.console.acceptance.enabled=true` 同样只用于本地浏览器验收（创建一个真实 PENDING 审批种子，不执行写工具）。默认演示口令和 token 不会出现在 README 可执行配置中；控制台会话已跨实例持久化，支持多管理员角色和脱敏操作审计；仍不包含 OIDC/SSO、在线用户管理或连接器凭据在线编辑。

### 数据库迁移

平台启动时由 `JdbcSchemaMigrator` 检查 `agentx_schema_version`（单行 id=1）并应用 `agentx-persistence-jdbc/src/main/resources/db/migration/` 中尚未应用的脚本。当前 schema 版本为 **17**：

- 全新库：版本从 0 依次应用 V1 → V2 → … → V16 → V17。
- v0.3 库：识别为 schema 1，追加 V2 leases/attempts、V3 event data_json、V4 approvals、V5 角色快照、V6 配额窗口、V7 成本窗口、V8 OAuth 用户连接/state 表、V9 SIEM 调度游标表、V10 审批投票表、V11 迁移校验历史、V12 审批决定理由列和 V13–V17 后续迁移。
- v0.4/v0.5 库：识别为 schema 2，追加 V3 及后续 V4–V17。
- v0.6–v0.9 库：识别为 schema 3，追加 V4 及后续 V5–V17。
- v0.10+ 库：按已记录版本继续应用尚未执行的后续迁移（v0.300 的 schema 13→17 补 V14 写执行台账、V15 审批恢复 checkpoint、V16 控制台持久会话/管理审计、V17 策略版本与 Agent 状态；v0.299 schema 12 补 V13 Agent 配置/版本表与 Run 版本列）。

迁移版本行同时用条件 UPDATE 租约保护，多个实例同时启动时只有一个执行迁移，其他等待或读取最新版本；崩溃遗留的锁在 30 秒后可被接管，应用版本低于数据库版本时启动失败。旧的 `spring.sql.init` / `db/agentx-schema.sql` 初始化已移除。**v0.56 起** `agentx_schema_migration_history` 对每个迁移资源的 UTF-8 内容做行尾规范化（CRLF/CR→LF）后计算 SHA-256：已记录校验和不匹配时启动失败；缺失记录会自动补齐（用于 V11 升级或崩溃恢复）；校验和只防脚本意外变更/资源漂移，不是签名，也不防有数据库管理权限的攻击者。迁移只向前，没有 down migration；发布前仍应备份，不要修改已发布的 V 文件，新的结构变更追加下一个 V 编号。完整设计见 [ADR 0010](architecture/0010-versioned-schema-migrations.md) 和 [ADR 0056](architecture/0056-migration-checksum-history.md)。

### PostgreSQL 备份/恢复演练（v0.47）

```powershell
./scripts/verify-postgres-backup-restore.ps1 `
  -MavenRepoLocal "E:\doc\ai\hc-new\agentx-platform\target\build-m2" `
  -MavenSettings "E:\doc\ai\hc-new\agentx-platform\target\local-build-settings.xml"
```

脚本在一次性 `postgres:16-alpine` 容器（默认名 `agentx-pg-backup`，可传 `-ContainerName`/`-HostPort`）上先用现有 `verify-postgres.ps1 -KeepContainer` 跑全量 PostgreSQL 实库测试；随后 `pg_dump -Fc`，在同容器创建 `agentx_restore` 数据库并 `pg_restore`；比较 schema 版本（应为 8）及全部 AgentX 表的行数后默认删除容器（`-KeepContainer` 保留以便排查）。这会恢复真实迁移后的 schema/数据，但不提供 down migration、checksum、时间点恢复、定时备份策略或跨主机恢复；生产备份仍按部署环境实现并验证。

### 启用真实模型（可选）

默认 `agentx.runtime=echo`，不会产生模型费用。要启用 AgentScope Java 2.0.5 的最小 ReAct 运行时：

```powershell
$env:AGENTX_RUNTIME = "agentscope"
$env:DASHSCOPE_API_KEY = "<your-dashscope-api-key>"
$env:AGENTX_AGENTSCOPE_MODEL = "qwen-plus"
$env:AGENTX_AGENTSCOPE_SYSTEM_PROMPT = "You are a helpful enterprise assistant. Be concise and accurate."
$env:AGENTX_AGENTSCOPE_MAX_ITERS = "4"
$env:AGENTX_AGENTSCOPE_MAX_RETRIES = "1"
$env:AGENTX_HISTORY_MAX_RUNS = "10"
$env:AGENTX_HISTORY_MAX_CHARS = "32000"
$env:AGENTX_RUN_MAX_TOTAL_TOKENS = "0"
$env:AGENTX_RUN_TIMEOUT_MS = "300000"
$env:AGENTX_RUN_CANCEL_CHECK_INTERVAL_MS = "250"
$env:AGENTX_APPROVAL_TTL_MS = "120000"
$env:AGENTX_APPROVAL_POLL_INTERVAL_MS = "100"
$env:AGENTX_APPROVAL_RETENTION_ENABLED = "true"
$env:AGENTX_APPROVAL_RETENTION_MS = "86400000"
$env:AGENTX_APPROVAL_RETENTION_CHECK_INTERVAL_MS = "60000"
```

`DASHSCOPE_API_KEY` 缺失时服务会启动失败，而不是退回 Echo。当前适配器尚未经过真实模型在线验收，启用会产生真实调用和费用；先阅读 [ADR 0005](architecture/0005-agentscope-runtime-adapter.md) 中的边界。

`AGENTX_RUN_MAX_TOTAL_TOKENS=0` 表示不限制。设置正整数后，累计 `model.usage` 的 `totalTokens` 超过该值的 run 会以 `error="Run token budget exceeded"` 失败，保留已记录的用量事件和当前已生成的部分回复。预算只作用于当前 run，在每次模型调用结束、用量事件写入后检查；它不是调用前的 token 预估，也不是跨 run 的配额。

### 运行限流、token 配额与成本配额（v0.30 / v0.36）

按服务端解析的主体（tenant/workspace/agent/externalUserId）启用固定窗口限制，默认关闭：

```yaml
agentx:
  limits:
    run-starts:
      max: 20            # 每个窗口最多的新 run 起始尝试；0 关闭
      window-seconds: 60
    tokens:
      max: 100000        # 每个窗口累计 model.usage.totalTokens 上限；0 关闭
      window-hours: 24
    cost:
      max: 1.50          # 每个窗口累计 model.cost.totalCost 上限（与 agentx.cost.currency 同币种）；0 关闭
      window-hours: 24
    overrides:             # v0.44，可选；只覆盖上限，不覆盖窗口
      - tenant-id: tenant-a
        max-run-starts: 5
        max-tokens: 10000
      - tenant-id: tenant-a
        external-user-id: alice
        max-tokens: 500    # null/缺省=继承上层；0=关闭该配额
```

对应环境变量为 `AGENTX_LIMITS_RUN_STARTS_MAX`、`AGENTX_LIMITS_RUN_STARTS_WINDOW_SECONDS`、`AGENTX_LIMITS_TOKENS_MAX`、`AGENTX_LIMITS_TOKENS_WINDOW_HOURS`、`AGENTX_LIMITS_COST_MAX`、`AGENTX_LIMITS_COST_WINDOW_HOURS`。窗口以 Unix epoch 毫秒对齐（`floor(now / window)`），不是从第一次请求起算，也不做滑动窗口；修改配置或窗口长度后旧计数仍留在原窗口行。

- 按主体覆盖（v0.44）：`agentx.limits.overrides[]` 的每个条目必须至少指定 tenant/workspace/agent/external-user 中一个非空维度（非空字段都必须匹配，AND），并至少设置 `max-run-starts`、`max-tokens`、`max-cost` 中一个非负上限（null/缺省=继承基础限额，0=关闭该配额）。窗口始终来自基础 `agentx.limits` 配置；命中多个覆盖时选择约束维度最多者，同分按配置顺序取第一个，未命中用基础限额。覆盖直接影响 run 起始的限流/token/成本检查、usage 后的配额累计判断和 `GET /v1/limits/current` 的 `limit`。启动时校验非法条目；没有按租户/用户写 API、没有覆盖窗口长度或历史窗口。
- 发起 run 时，平台先校验 message 和 session 归属，再对已存在的同 session `Idempotency-Key` 直接返回已有 run（不消耗额度）；随后依次检查 token 配额与成本配额，均未耗尽才尝试消耗一次 run-start 计数。非法 message/session 不消耗额度；极端并发竞态下同一幂等键的两个请求可能都先通过检查，最多多计一次 start，但不会多建 run。
- 本次 token 窗口累计 `totalTokens >= max` 时，新的 run 返回 `429 too_many_requests`、`Run token quota exceeded`；成本窗口累计 `model.cost.totalCost >= max` 时返回 `429 too_many_requests`、`Run cost quota exceeded`；run-start 窗口次数用尽时返回 `429 too_many_requests`、`Run rate limit exceeded`。拒绝不会创建 run。`429` 是新错误码，其他错误语义不变。
- 每次 `model.usage` 事件成功追加后，平台把该调用的 `totalTokens` 加到该 run 所属主体的当前 token 窗口；若超出 `max`（严格大于），当前 run 以 `error="Run token quota exceeded"` 失败，但保留已记录的用量事件和当前部分回复（与单 run token budget 相同时机）。起始检查拒绝 `>= max`，因此一次调用可把累计值推过上限后立即停止后续模型调用。配额计数是**事后**基于 provider 报告值的控制，不阻止已经发生的模型调用/费用。
- 成本配额（v0.36）使用 v0.34 的 `model.cost.totalCost`（只来自配置了价格的模型），以 `agentx.cost.currency` 为币种维度存到 `agentx_cost_window`。每次 `model.cost` 追加后累加成本；累计严格大于 `max` 时当前 run 以 `error="Run cost quota exceeded"` 失败，并保留 usage/cost 事件及部分回复。没有价格/成本事件的模型调用不会消耗成本配额。窗口与 token/run-start 独立；价格表或 `agentx.cost.currency` 修改后旧窗口行不会自动清零，需要评估或清理。
- 并发 run 之间没有 token/成本预留：多个已开始的 run 在窗口内都申报用量时可能超过 `max`，它们按各自 usage/cost 事件被后续失败；起始检查读取当前计数，不是原子预留。run-start、token 与成本计数都由对应表的条件 UPDATE/INSERT（或主键行加法）跨实例原子累加。窗口行不会自动清理；v0.43 起可用 `GET /v1/limits/current` 查询当前主体的本窗口使用量，但仍没有重置 API、供应商账单对账或告警。

### 管理运维指标快照（v0.51，可选）

`GET /v1/admin/metrics` 需要 `X-AgentX-Admin-Key`（不是 embed token，CORS 不开放 admin header）。返回全库聚合：`runsByStatus`、`approvalsByStatus`、`toolEventsByType`（仅三个工具生命周期事件）、`sessions`、`runStartsUsedTotal`/`tokensUsedTotal`（`agentx_quota_window` 所有保留窗口行求和）、`costUsedByCurrency`（`agentx_cost_window` 按币种求和）、`quotaWindowRows`、`oauthConnections`、`oauthStateRows`、`generatedAt`。它不返回用户 ID、事件行、工具参数/结果、模型文本或 token。数字是查询时刻的即时快照（不是 rate 或内置历史时序）；累计值跨所有保留窗口行，没有窗口清理/历史保留。仍没有告警或供应商账单对账。

**Prometheus 抓取（v0.54）**：`GET /v1/admin/metrics/prometheus` 使用同一 admin-key 鉴权、同一数据库快照与 `Cache-Control: no-store`，输出 Prometheus text exposition 0.0.4（`text/plain; version=0.0.4; charset=utf-8`）。指标名：`agentx_runs{status}`、`agentx_tool_events{event_type}`、`agentx_approvals{status}`、`agentx_sessions`、`agentx_run_starts_used_total`、`agentx_tokens_used_total`、`agentx_cost_used_total{currency}`、`agentx_quota_window_rows`、`agentx_oauth_connections`、`agentx_oauth_state_rows`、`agentx_metrics_generated_timestamp_seconds`；label 值按 Prometheus 规则转义，keys 排序稳定。每次 scrape 重新查询快照，平台不存历史时序、不计算 rate、不推送告警；Prometheus 服务端抓取才形成时间序列。管理员/宿主的 scrape 配置应带 admin key 且不能暴露给浏览器 CORS。

**指标阈值告警评估（v0.66）**：`GET /v1/admin/metrics/alerts` 同样仅 admin-key 可用（不开放 CORS），每次从新的 `RuntimeMetricsSnapshot` 计算超阈值规则，返回 `{"generatedAt":"...","alerts":[{"name":"failed-runs","value":2,"threshold":1}]}`；未超阈值时 `alerts` 为空。可选配置为 `agentx.alerts.failed-runs-threshold`（`runsByStatus.failed`）、`failed-tool-events-threshold`（`toolEventsByType['tool.call.failed']`）、`pending-approvals-threshold`（`approvalsByStatus.pending`）：省略/null 表示关闭，非负整数；0 表示计数大于 0 即报告，负数启动失败。规则严格按 `value > threshold` 触发，按 failed-runs、failed-tool-events、pending-approvals 顺序返回。它只是拉取式评估，不存告警历史、不发送 webhook/邮件、不包含用户身份/事件行/参数；需要主动告警应结合外部监控。

**手动告警 webhook 投递（v0.67）**：设置 `agentx.alerts.webhook.enabled=true`，并配置固定绝对 http(s)、无 userinfo/query/fragment 的 `agentx.alerts.webhook.url`，可选 `bearer-token` 与 `request-timeout-ms`（100..60000，默认 5000）。`POST /v1/admin/metrics/alerts/deliver`（仅 `X-AgentX-Admin-Key`，不开放 CORS）在请求线程重新评估并同步 POST `RuntimeAlertView` JSON 到该 URL；`alerts` 为空时不联系 webhook，返回 `{delivered:false,alerts:0}`，成功返回 `{delivered:true,alerts:N}`。非 2xx/IO/超时/中断返回固定 `500 Alert webhook delivery failed`（不回显响应体），不重试、不持久化、不去重，调用方重试可能重复；没有告警历史、邮件或 PagerDuty 集成（v0.69 另有可选定时投递）。未启用时路由不存在；配置非法在启用时启动失败。

**可选定时投递（v0.69）**：在 `agentx.alerts.webhook.enabled=true` 时可设 `agentx.alerts.webhook.schedule.enabled=true` 和 `schedule.interval-ms`（1000..86400000，默认 60000；非法启动失败）。单线程 daemon 以固定延迟每 tick 重新评估；无告警时不联系外网，有告警时用同一 Bearer/JSON POST 发送；失败只记录安全摘要并等下一 tick，不阻塞线程退出。无去重、持久队列、历史或重试次数保证，持续告警可能每 tick 重复，重启后 fired 状态重新开始；调度需要 webhook enabled，否则 Bean 依赖/启动校验失败。

**模型成本汇总查询（v0.70）**：`GET /v1/admin/costs/summary?from=<ISO时刻>&to=<ISO时刻>` 仅 `X-AgentX-Admin-Key`（不开放 CORS）；`from` 含、`to` 不含，必须是 UTC ISO-8601 instant（如 `2026-12-26T00:00:00Z`），反向或超过 31 天返回 400。只聚合该窗口 `agentx_run_event` 中 `model.cost` 事件的已记录会计字段，按 `(modelName,currency)` 返回 `models:[{modelName,currency,events,inputTokens,outputTokens,inputCost,outputCost,totalCost}]` 和 `totalByCurrency`；窗口超过 100000 条 `model.cost` 事件会 400 要求收窄（不会返回截断数据）。不返回用户/run/事件内容/参数；不是供应商发票、对账文件、换算或账单系统，也不替代既有配额/成本事件。

**供应商结算 CSV 对账脚本（v0.71）**：`scripts/reconcile-model-costs.ps1` 以管理员凭据读取同一 `GET /v1/admin/costs/summary`（或 `-SummaryFile` 读取已保存的 JSON 响应，供离线重算/测试），与含 `modelName,currency,totalCost` 表头的结算 CSV 按 `(modelName,currency)`（币种大小写归一）比较 `totalCost`。可传 `-BaseUrl <http(s)> -From <ISO> -To <ISO> -InvoiceCsv <path>`，admin key 优先 `-AdminKey` 否则 `AGENTX_ADMIN_KEY`，脚本不打印 key；非 loopback 的 BaseUrl 必须 https。默认 `-Tolerance 0.000001`，在容差内输出 `OK`/`RECONCILIATION PASSED` 并 exit 0；任一模型/币种缺失、重复 invoice 行或差值超容差输出 `DIFF ...`/`RECONCILIATION FAILED` 并 exit 1。脚本只读，不调整平台成本、不读取真实供应商专属格式/账单鉴权；结算金额仍需人工确认。

### 模型成本估算（v0.34，可选）

按 `model.usage` 中 provider 报告的 `inputTokens` / `outputTokens` 与管理员配置的每百万 token 单价，平台会在同一次模型调用已接受的 `model.usage` 之后追加一个 `model.cost` 事件。未配置价格表时不会产生成本事件：

```yaml
agentx:
  cost:
    currency: USD                       # 三位大写币种码，默认 USD
    models:
      qwen-plus:
        input-per-million-tokens: 0.8
        output-per-million-tokens: 2.0
```

- `model.cost` 的 `data` 字段为 `modelCallId`、`modelName`、`currency`、`inputPerMillionTokens`、`outputPerMillionTokens`、`inputTokens`、`outputTokens`、`inputCost`、`outputCost`、`totalCost`；成本固定保留 12 位小数（HALF_UP）。代价只在用量被 `appendModelUsage` 接受并且租约有效时写入，`data` 不含 prompt、参数、结果或模型原始对象。
- 只对 `inputTokens` 与 `outputTokens` 计价，**不**对 `cachedTokens`、`cacheCreationTokens`、`reasoningTokens`、`toolUsePromptTokens` 单独折扣或加价（因此缓存折扣可能未体现，是估算而非精确账单）。没有币种换算、价格生效时间、供应商账单核对、税费、折扣、成本预算、告警或费用 API；价格表修改需重启。`currency` 必须是 3 位大写字母（输入会 trim/转大写），模型名精确匹配 `model.usage.modelName`，价格不得为负，未配置 `output-per-million-tokens` 等不完整项启动失败。
- 成本事件顺序在 `model.usage` 之后、token 配额/预算检查之前写入，因此即使该 usage 随后触发了 token 配额或单 run 预算失败，对应成本事件仍会被保留。`model.cost` 只是追加到事件日志，不改变预算、配额、审批、工具或权限行为。详见 [ADR 0036](architecture/0036-model-cost-estimation.md)。

### 会话历史（默认开启，有界）

`agentx.history.max-runs` 和 `agentx.history.max-chars` 控制历史上下文。只有同一 session 内、在当前 run 创建之前完成且 `status=succeeded` 的 run 才会贡献 `（用户输入，助手回复）`。历史按时间正序放入 `RuntimeRequest.history`；AgentScope 会生成对应的 user/assistant 消息，不共享 Agent 的内存状态。

字符预算按上一轮的用户输入长度加助手回复长度计算。从最新一轮向前连续选取；若下一轮放不下，就停止，不跳回更早的轮次，也不截断单条消息。`max-runs=0` 或 `max-chars=0` 可关闭历史。历史不包含工具参数、工具原始结果、思考块、失败回复或取消的 run。详见 [ADR 0008](architecture/0008-controlled-conversation-history.md)。

### 接入只读工具（可选）

只有 `agentx.runtime=agentscope` 会使用工具。宿主定义一个 `ReadOnlyToolProvider` Bean；服务按每次已认证的 run 调用它，并且只把返回的 `ReadOnlyTool` 注册到该 run 的 AgentScope Toolkit。没有 provider 时工具集为空。

```java
@Bean
ReadOnlyToolProvider readOnlyTools(MyCustomerReader reader) {
    return request ->
        request.tenantId().equals("tenant-a") && request.agentId().equals("agent-1")
            ? List.of(reader)
            : List.of();
}
```

`MyCustomerReader` 实现 `ReadOnlyTool`：提供符合 JSON Schema 的输入描述，在 `invoke` 中用 `ToolInvocation.context()` 再做资源归属校验，并返回 `ToolResult.success(...)` 或 `ToolResult.failure("安全的提示")`。工具名必须符合 `[a-zA-Z][a-zA-Z0-9_-]{0,63}`，公开事件是 `tool.call.started`、`tool.call.completed`、`tool.call.failed`，其 `data` 只含 `toolCallId` 和 `toolName`。详见 [ADR 0006](architecture/0006-read-only-tools.md)。

### 配置 HTTP GET 只读连接器（可选）

内置连接器默认关闭。设置 `AGENTX_HTTP_CONNECTOR_ENABLED=true`，并在配置中显式声明工具；不需要写 Java 代码。

```yaml
agentx:
  connectors:
    http:
      enabled: ${AGENTX_HTTP_CONNECTOR_ENABLED:false}
      tools:
        - name: lookup_customer
          description: "Read-only customer lookup. Returns JSON."
          base-url: https://erp.internal.example.com
          path: /api/customers/{customerId}
          input-schema:
            type: object
            properties:
              customerId: {type: string}
              status: {type: string}
            required: [customerId]
          query:
            status: status
          headers:
            Authorization: "Bearer ${ORDERS_API_TOKEN}"
          allowed-tenants: [tenant-a]
          allowed-workspaces: [workspace-1]
          allowed-agents: [agent-1]
          allowed-users: [alice]
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

`path` 中的 `{name}` 只能引用 `input-schema` 的必填标量参数；`query` 的键是上游 query 参数名，值是输入参数名。`allowed-tenants` 必须显式声明；其他 scope 列表为空表示不额外限制。模型只能提供 schema 参数，不能改变 scheme、host、方法、路径模板、query 映射或请求头。连接器只发 GET、不跟随重定向；非 2xx、超时和超限响应只返回安全错误，响应正文不进入事件。

不要把 token 写进 YAML；使用环境变量占位符。上面的共享 `Authorization` 是连接器身份，不是用户级委派：远端接口仍必须执行自己的资源权限校验。详见 [ADR 0007](architecture/0007-http-read-only-connector.md)。

### 从 OpenAPI 受控导入只读操作（v0.23）

在同一个 `agentx.connectors.http` 配置中增加 `openapi` 列表，可以复用一份本地 OpenAPI 3.0/3.1 JSON，但只有显式列出的 `operationId` 会注册为工具：

```yaml
agentx:
  connectors:
    http:
      enabled: true
      openapi:
        - name: orders
          location: classpath:openapi/orders.json   # 或 file:...
          allowed-operation-ids: [getOrder]
          # 可选：覆盖 spec 的 servers[0].url
          base-url: https://erp.internal.example.com
          headers:
            X-Api-Key: "${ORDERS_API_KEY}"
          # 可选：按用户委派时使用 credential-header
          allowed-tenants: [tenant-a]
          allowed-roles: [finance]
```

- `location` 只支持 `classpath:` 或 `file:` 的 JSON 文件（不接受远程 URL、YAML 或 OpenAPI/Swagger 2）。`allowed-operation-ids` 必填；其中每个 id 必须在文档中唯一存在且对应 `GET`，否则启动失败。未列出的操作（包括写操作）不会进入工具集。
- 只支持 `path` 与 `query` 参数，schema 的 `type` 必须为 `string`、`number`、`integer` 或 `boolean`；路径占位符必须与声明的 path 参数完全一致。`header`/`cookie` 参数、`requestBody`、数组/对象 schema、外部或循环 `$ref`、不支持的参数 `style`/`allowReserved`、operation/path 级 `servers` 都会使启动失败。
- `base-url` 覆盖 spec 的 `servers[0].url`；两者都必须是具体 http(s) URL，server variables（`{region}` 等）不接受。header、鉴权、超时、`max-response-bytes`、`allowed-tenants`/`workspaces`/`agents`/`users`/`roles` 来自这里或 `credential-header` 委派配置，**不读取 spec 的 security schemes**；仍要求显式 `allowed-tenants`，工具名（operationId）必须在所有手写与导入工具中唯一。导入工具沿用现有只读连接器的固定 host、无重定向、请求校验与响应大小边界。详见 [ADR 0025](architecture/0025-openapi-readonly-import.md)。

### 配置 HTTP 写连接器（可选，强制审批）

写工具使用独立的 `write-tools` 列表，**不能**在 `tools` 上改方法。支持 `POST`、`PUT`、`PATCH`、`DELETE`；`body` 显式声明“上游 JSON 字段名 → 输入参数名”，未映射进 `body` 的参数不会进入请求体。`allowed-tenants` 同样必填，与只读工具重名或缺作用域会导致启动失败。只有 `agentx.runtime=agentscope` 时模型才能触发工具，且每次调用都要先通过审批 API 批准。

```yaml
agentx:
  connectors:
    http:
      enabled: ${AGENTX_HTTP_CONNECTOR_ENABLED:true}
      write-tools:
        - name: create_order_note
          description: "Create an order note. Requires confirmation."
          method: POST
          base-url: https://erp.internal.example.com
          path: /api/orders/{orderId}/notes
          input-schema:
            type: object
            properties:
              orderId: {type: string}
              text: {type: string}
            required: [orderId, text]
          body:
            note_text: text
          headers:
            Authorization: "Bearer ${ORDERS_API_TOKEN}"
          idempotency-header: Idempotency-Key
          allowed-tenants: [tenant-a]
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

批准后平台以该审批的 `approvalId` 作为 `Idempotency-Key` 请求头传给上游；上游业务接口需按此键做唯一约束/去重（平台本身不能替上游保证 exactly-once 或补偿）。幂等头名可通过 `idempotency-header` 修改，不能与静态 `headers` 重名。详见 [ADR 0013](architecture/0013-http-write-connectors-and-idempotency.md)。

### 从 OpenAPI 受控导入写操作（v0.24）

写操作使用独立的 `openapi-write` 列表，不会把只读 `openapi` 配置变成写工具。下面只导入 `createOrderNote` 与 `deleteOrderNote`，文档中的 `listOrderNotes`（GET）和未点名的 `cancelOrder` 不会注册：

```yaml
agentx:
  connectors:
    http:
      enabled: true
      openapi-write:
        - name: orders-write
          location: classpath:openapi/orders-write.json
          allowed-operation-ids: [createOrderNote, deleteOrderNote]
          # 可选：覆盖 spec 的 servers[0].url
          # base-url: https://erp.internal.example.com
          headers:
            X-Api-Key: "${ORDERS_API_KEY}"
          idempotency-header: X-Idempotency-Key
          allowed-tenants: [tenant-a]
          allowed-roles: [finance]
```

- `location` 只支持 `classpath:` 或 `file:` 的 JSON 文件（不接受远程 URL、YAML 或 Swagger 2.0）。`allowed-operation-ids` 必填；每个 id 必须在文档中唯一存在且对应 `POST`/`PUT`/`PATCH`/`DELETE`，否则启动失败。`GET` 等其它方法必须走只读 `openapi` 或手写 `tools`，不能混进写白名单。
- `POST`/`PUT`/`PATCH` 必须声明且只声明 `application/json` requestBody；其 schema 必须是 `type: object`，顶层属性只能是 `string`/`number`/`integer`/`boolean`。属性名就是上游 JSON 字段名和模型输入参数名，自动成为显式 body 映射；schema 的 `required` 会进入工具必填参数。`DELETE` 不得声明 requestBody。`additionalProperties` 只允许缺省或 `false`，`allOf`/`oneOf`/`anyOf`/`not` 等组合 schema 会被拒绝；模型不能传入未在 `properties` 声明的 body 字段。
- `path`/`query` 参数规则与只读导入相同：标量、path 必填且占位符完全匹配、`header`/`cookie` 拒绝、不支持的 `style`/`allowReserved` 拒绝。路径参数、query 参数和 body 属性不能重名；外部/循环/无法解析的 `$ref`、operation/path 级 `servers`、server variables 与不是 3.0.x/3.1.x 的文档都会启动失败。
- static header、`credential-header`、`idempotency-header`、超时、`max-response-bytes` 及 tenant/workspace/agent/user/role 作用域全部来自管理员配置，**不读取 spec 的 security schemes**；`allowed-tenants` 仍必填，工具名（operationId）在所有手写与导入工具中不区分大小写唯一。导入结果与手写 `write-tools` 进入同一个 `HttpWriteToolProvider`，仍须经过审批 API、run 角色快照与凭据委派，审批通过后才以 `approvalId` 作为幂等键调用上游。详见 [ADR 0026](architecture/0026-openapi-write-import.md)。

### 接入 MCP 服务器（v0.25）

在独立的 `agentx.connectors.mcp` 下显式声明 Streamable HTTP MCP 服务器。启动时完成握手和工具清单读取，但只有 `allowed-tools` 中的工具名会注册；只有 `read-only-tools` 中明确列出的工具才是只读工具：

```yaml
agentx:
  connectors:
    mcp:
      enabled: true
      servers:
        - name: crm
          url: https://mcp.internal.example.com/mcp
          headers:
            Authorization: "Bearer ${CRM_MCP_TOKEN}"
          allowed-tools: [lookup_customer, create_note]
          read-only-tools: [lookup_customer]
          allowed-tenants: [tenant-a]
          allowed-roles: [sales]
          # 可选：按用户委派 tools/call 的凭据；发现请求仍用上面的静态 header 引导
          credential-header: Authorization
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

- 只支持 Streamable HTTP 的 JSON-RPC 2.0 传输：启动时发送 `initialize`（协议版本 `2025-06-18`，也接受服务器返回 `2025-03-26`）和 `notifications/initialized`，随后按游标读取全部分页的 `tools/list`；调用时发送 `tools/call`，支持 `application/json` 和 `text/event-stream` 两种响应，并带上服务器返回的 `Mcp-Session-Id` 与 `MCP-Protocol-Version`。不跟随重定向，URL 必须是具体的 http(s) 地址（不能含 userinfo、query 或 fragment）；静态 header 中禁止覆盖传输使用的 `Content-Type`/`Accept`/`Mcp-Session-Id` 等头。
- `allowed-tools` 必填且非空；每个名字必须是服务器 `tools/list` 中真实存在、且符合平台工具名校验的操作，否则启动失败。`read-only-tools` 必须是 `allowed-tools` 的子集。**只有** `read-only-tools` 中列出的工具会成为 `ReadOnlyTool`；其余允许的工具一律注册为 `WriteTool` 并进入既有审批门禁，即使服务器返回 `annotations.readOnlyHint: true` 也不改变分类。没有列出的工具（包括标记为只读的）不会暴露给模型。
- `allowed-tenants` 必填；workspace/agent/user/角色列表为空不额外限制，非空则继续收窄 run 的授权。工具名在所有手写工具、HTTP/OpenAPI 和 MCP 导入之间不区分大小写唯一；重名或缺少允许工具时启动失败，不能靠运行时临时发现改权限。MCP 工具仍按 run 的受信任作用域过滤，共享 header token 不是用户级授权，远端服务器仍须执行资源级权限。
- MCP 写调用仍须经过 `ToolApprovalGate`，平台只在审批通过后传递 `approvalId`。MCP 没有标准幂等字段，平台把它放入 `tools/call.params._meta["agentx/idempotencyKey"]`；服务器可以据此去重，但平台不保证上游实现幂等或 exactly-once。MCP 结果只把 `type: text` 内容拼成文本（无文本时回退 `structuredContent` 的 JSON）；`isError`、JSON-RPC 错误、网络/协议错误都返回固定安全失败文案，不回传上游错误正文，图片/音频/资源内容不支持模型消费。
- 按用户委派 MCP 凭据（v0.27）：服务器配置 `credential-header` 时必须存在宿主提供的 `DelegatedCredentialProvider` Bean，否则启动失败。`initialize`/`notifications/initialized`/`tools/list` 等发现请求仍发送静态 `headers` 作为引导凭据；每次 `tools/call` 前平台按已认证的 `ToolInvocationContext`（tenant/workspace/用户/agent/run/session）和平台工具名解析一次当次凭据，只替换配置的 header，保留其余静态 header。凭据缺失、返回空或提供方异常时返回固定 `No delegated credential available`，**不发起 MCP 请求**、不回退静态 header，也不把 provider 异常正文写入结果/日志；凭据不缓存、不写入事件、日志、错误文案或数据库。provider 必须线程安全且不能串用用户；宿主与远端服务仍须执行资源级授权。若 `credential-header` 与静态 header 同名，静态值只用于启动发现，工具调用不会使用它。
- `tools/list` 在启动时、v0.87 的 admin-key `POST /v1/admin/connectors/mcp/refresh` 手动刷新时，以及 v0.88 可选的 `agentx.connectors.mcp.refresh` 定时间隔时读取；仍不支持 `tools/list_changed` 推送，修改配置/静态 allowlist 仍需重启；不提供 stdio 传输、OAuth 授权码/刷新流程、sampling/roots/elicitation；没有新增表、迁移、公共字段或事件，保存的还是管理员显式 allowlist 的工具。详见 [ADR 0027](architecture/0027-mcp-client.md)、[ADR 0029](architecture/0029-mcp-delegated-credentials.md)、[ADR 0087](architecture/0087-mcp-explicit-refresh.md) 与 [ADR 0088](architecture/0088-mcp-scheduled-refresh.md)。

### 按用户委派连接器凭据（可选）

静态 `headers` 中的 token 是共享连接器身份，不是用户授权。v0.13 增加了按用户委派的凭据端口：

1. HTTP 只读或写工具配置里，把要发送凭据的 header 从 `headers` 移到 `credential-header`；HTTP 配置中它不能与静态 `headers` 或写工具的 `idempotency-header` 重名。v0.27 起 MCP 服务器也支持 `credential-header`：启动发现仍需静态 header 引导，允许同名静态值仅用于发现，`tools/call` 会用当次委派凭据替换它。
2. 宿主提供一个 `DelegatedCredentialProvider` Bean，按服务端解析的 `ToolInvocationContext`（tenant、workspace、externalUserId、agent、run、session）和平台定义的工具名返回该用户当前的短时凭据；没有凭据时返回 `Optional.empty()`。
3. 平台在每次工具调用时解析一次凭据，只写入配置的 header。凭据缺失、provider 抛异常或返回空时，工具以 `No delegated credential available` 安全失败且**不会联系上游**，不会回退到共享 token。

```yaml
agentx:
  connectors:
    http:
      enabled: true
      tools:
        - name: lookup_customer
          # base-url、path、input-schema、allowed-tenants 等与 ADR 0007 相同
          credential-header: Authorization
          # 不要同时把这个 header 放进 headers
```

```java
@Bean
DelegatedCredentialProvider delegatedCredentials(MyTokenStore tokens) {
    return (context, toolName) -> tokens.findAccessToken(
            context.tenantId(), context.workspaceId(), context.externalUserId(), toolName)
        .map(token -> new DelegatedCredential("Bearer " + token));
}
```

`toolName` 是配置或工具描述符中的平台定义名（不是模型参数），宿主可据此选择同一用户在不同上游系统的凭据。`DelegatedCredentialProvider` 可能被不同用户、不同 run 并发调用，实现必须线程安全且不能串用凭据；宿主 provider 返回的凭据不被平台缓存，平台只解析并发送当前调用所需的单个值。宿主仍须让上游按该凭据做资源级授权；平台按 v0.38 的按用户 authorization-code 连接管理其自身连接的 token 刷新/撤销，宿主 provider 的令牌刷新/撤销/轮换仍由宿主负责，也不支持按用户动态改变 header 名。写工具仍必须先通过审批：凭据在审批通过后的 `invoke` 中解析，模型和审批人看不到凭据。详见 [ADR 0015](architecture/0015-delegated-connector-credentials.md)。

MCP 服务器也复用同一个 `DelegatedCredentialProvider`（v0.27）：`credential-header` 在每次 `tools/call` 前按 `ToolInvocationContext` 和工具名解析，缺失/异常时不联系 MCP 且不回退静态 token；发现请求使用静态 header 引导。详见上面的 MCP 章节与 [ADR 0029](architecture/0029-mcp-delegated-credentials.md)。

### OAuth client-credentials 连接器凭据（v0.32，可选）

这一节是**连接器级共享身份**的 OAuth 2.0 client-credentials：同一个 client 的 `allowed-tools` 共享一个 access token，不是按用户授权。默认关闭：

```yaml
agentx:
  oauth:
    enabled: true
    clients:
      - name: crm
        token-uri: https://crm.example.com/oauth/token
        revocation-uri: https://crm.example.com/oauth/revoke   # 可选；未配置时撤销 API 返回 400
        client-id: ${CRM_CLIENT_ID}
        client-secret: ${CRM_CLIENT_SECRET}
        scopes: [crm.read, crm.write]
        allowed-tools: [lookup_customer, create_note]  # 必填；平台工具名精确匹配
        expiry-skew-seconds: 30     # 到期前多久刷新，默认 30
        request-timeout-ms: 5000
```

- 以 `grant_type=client_credentials` 向 `token-uri` 请求 Bearer token（Basic client auth；`scopes` 用空格合并），要求响应包含 `access_token`、`token_type=Bearer` 和正整数 `expires_in`。token 只缓存在进程内存中（不写库、不写日志、不进入事件/错误），在 `expires_in - expiry-skew-seconds` 前刷新；刷新失败但旧 token 尚未过期时继续使用旧值直到到期。响应超限、非 JSON、缺少/非法字段或 HTTP 错误都向连接器返回空，由连接器按既有固定文案失败；OAuth provider 自身不回退静态 header。
- `OAuthTokenService` 是 `DelegatedCredentialProvider`，只对 `allowed-tools` 中的工具返回 `Bearer ...`。要真正发送仍需连接器配置 `credential-header`（HTTP 只读/写或 MCP）；MCP 启动发现仍用静态引导 header，`tools/call` 才替换为 OAuth token。OAuth 的 `allowed-tools` 与连接器的 `allowed-tools` 是两层过滤，前者只决定用哪个 token。
- 多个 `DelegatedCredentialProvider` Bean（宿主按用户 provider、OAuth provider 等）按 Spring 顺序组合：第一个非空结果生效；空结果继续，**provider 抛出的异常会继续抛出**，不会因用户 provider 失败而回退到共享 OAuth token。该组合同样适用于 HTTP 和 MCP 连接器的 `credential-header`。
- 管理员用 `POST /v1/oauth/clients/{name}/revoke`（请求头 `X-AgentX-Admin-Key`，不通过浏览器 CORS 开放）触发 `revocation-uri` 撤销当前缓存 token 并清空缓存，成功返回 `{"client":"crm","revoked":true}`。没有缓存 token 时是幂等空操作；未知 client 返回 `404`，未配置 revocation endpoint 返回 `400`，上游失败返回 `500` 且保留仍缓存的 token。撤销不会自动发生，也没有本地 token 撤销列表。
- `agentx.oauth.enabled=true` 必须有至少一个 client。client name 唯一、`allowed-tools` 不跨 client 重复、URI 必须是绝对 http(s) 且无 userinfo/query/fragment、scope 不能含空白/引号/反斜杠；非法配置启动失败。`client-secret` 不出现在配置对象的 `toString` 中。
- 这是 client-credentials 的“授权/刷新/撤销”，不是按用户授权：本路径不支持用户同意页、redirect/callback、PKCE、refresh token、按用户 token 存储、scope 到工具的动态映射或自动轮换/KMS；按用户 authorization-code 连接见下一节（v0.38）。v0.31 的连接器访问策略独立于 OAuth scope。详见 [ADR 0034](architecture/0034-oauth-client-credentials-connector-credentials.md)。

### 按用户 OAuth 授权码连接（v0.38，可选）

上面的 `agentx.oauth.clients[]` 是连接器级共享身份；v0.38 的 `agentx.oauth.authorization-code` 让每个已认证用户连接自己的 OAuth 账号。默认关闭：

```yaml
agentx:
  oauth:
    authorization-code:
      enabled: true
      encryption-key: ${AGENTX_OAUTH_ENCRYPTION_KEY}   # 至少 32 UTF-8 字节；缺失/过短启动失败
      providers:
        - name: crm-user
          authorization-uri: https://crm.example.com/oauth/authorize
          token-uri: https://crm.example.com/oauth/token
          revocation-uri: https://crm.example.com/oauth/revoke
          client-id: ${CRM_OAUTH_CLIENT_ID}
          client-secret: ${CRM_OAUTH_CLIENT_SECRET}
          redirect-uri: https://host.example.com/oauth/callback
          scopes: [crm.read]
          allowed-tools: [lookup_customer]
          expiry-skew-seconds: 30
          request-timeout-ms: 5000
```

这是 **host-mediated authorization-code + PKCE(S256)** 流程：平台不托管浏览器回调页。宿主在自己的已注册 redirect 页收到 provider 的 `code`/`state` 后，用原用户的 embed bearer token 调平台接口完成连接；没有 embed token 的查询参数不会建立连接。所有 endpoint 都只按 token 的 tenant/workspace/agent/externalUserId 作用域操作：

- `POST /v1/oauth/user-connections/{provider}/authorize`（无请求体）→ `{provider, authorizationUrl, state, expiresAt}`。`state` 是一次性随机值、10 分钟过期；authorization URL 含 `response_type=code`、`client_id`、`redirect_uri`、`scope`、`state`、`code_challenge`、`code_challenge_method=S256`；PKCE verifier 只在服务端 DB 中保存，不回传。
- `POST /v1/oauth/user-connections/{provider}/complete` `{state, code}` → 校验 state 的 provider 与服务端四个主体字段全部匹配、未过期后**先消费 state**（单次使用），再以固定 token-uri、Basic client auth、精确 redirect-uri 和 `code_verifier` 交换 token；要求 `access_token`、`token_type=Bearer`、正整数 `expires_in` 和非空 `refresh_token`。返回 `{provider, connected:true, expiresAt, updatedAt}`。
- `GET /v1/oauth/user-connections` → 当前主体自己的连接状态列表 `{provider, connected, expiresAt, updatedAt}`，不含 token。
- `POST /v1/oauth/user-connections/{provider}/revoke` → 用当前 refresh token 调固定 revocation-uri（Basic auth、`token_type_hint=refresh_token`），仅 2xx 才删除本地连接；无连接是幂等空操作，上游失败返回固定 `500 OAuth token revocation failed` 并保留连接。未知 provider/错误主体返回 404 或 400 的安全错误，不泄露连接。

- access/refresh token 只以 AES-256-GCM（每次随机 96-bit nonce）密文存于 `agentx_oauth_user_connection`（schema V8）；`encryption-key` 经 SHA-256 派生成 AES key。state + PKCE verifier 只在 `agentx_oauth_authorization_state` 保存 10 分钟，过期 state 在后续 authorize 时清理。任何 token 不进入公共响应、日志、事件或错误文案；database 只保存密文。改 encryption-key 后旧密文不可解，用户需重新连接。
- `OAuthUserAuthorizationService` 也是 `DelegatedCredentialProvider`：只对管理员 `allowed-tools` 精确匹配的工具返回该用户的 `Bearer` access token，scope 取自服务端 `ToolInvocationContext`；未连接/过期且 refresh 失败时返回 empty（连接器按既有 `No delegated credential available` 安全失败，不联系上游）。access token 在 `expiresAt - expiry-skew-seconds` 前直接使用，之后以 `refresh_token` grant 刷新；响应给了新 refresh_token 就替换保存。刷新锁是进程内固定 64 条纹锁（按 provider+主体 key 散列）；多实例同时刷新旋转 refresh_token 时没有分布式锁/事务 CAS，需单实例或上游容忍。
- 仍需连接器 `credential-header` 和既有 tenant/workspace/agent/user/role/访问策略；`allowed-tools` 只决定哪个 provider 的已连接 token 可被解析，不授予工具可见性。多个按用户 provider 内部、以及与 client-credentials 之间的 `allowed-tools` 都不得重复/重叠，冲突在启动时失败；按用户 provider 仍实现 `Ordered` 优先于共享 provider，但合法配置下不再有同工具歧义。
- 不提供 redirect/callback 服务、同意页、设备码、refresh_token 轮换之外的令牌生命周期、后台自动刷新、scope 到工具的权限映射、按用户 token 撤销列表、encryption key 轮换/KMS 或上游资源级授权；每次调用可能会同步 refresh，失败关闭。详见 [ADR 0038](architecture/0038-user-oauth-authorization-code.md)。

### 连接器工具的角色授权（可选）

v0.17 起，embed token 的 `roles` 在创建 run 时保存为该 run 的角色快照（schema V5 `agentx_run.roles_json`）。HTTP 只读/写工具可声明 `allowed-roles`，只有快照与列表有交集（any-of）时才把工具注册给该 run 的模型：

```yaml
agentx:
  connectors:
    http:
      enabled: true
      tools:
        - name: lookup_invoice
          description: "Read an invoice"
          base-url: https://erp.internal.example.com
          path: /api/invoices/{invoiceId}
          input-schema:
            type: object
            properties:
              invoiceId: {type: string}
            required: [invoiceId]
          allowed-tenants: [tenant-a]
          allowed-roles: [finance, auditor]
```

- `allowed-roles` 省略或为空表示不增加角色限制（保持旧行为）；非空时必须同时满足 `allowed-tenants`/`allowed-workspaces`/`allowed-agents`/`allowed-users` 和角色交集。角色只收窄工具可见性，不会放宽任何既有 scope。
- 角色来自创建 run 时的签名 token 快照，之后 token 过期不会改变已创建 run 的角色；同一 session 的新 run 按新 token 重新快照。升级前旧 run 的角色为空，因此看不到配置了 `allowed-roles` 的工具。
- `approver` 仍是审批角色，不会自动获得连接器工具；要用工具，token 的角色必须命中对应 `allowed-roles`。写工具仍必须经过审批。角色不进入响应或公共事件。详见 [ADR 0019](architecture/0019-connector-role-gating-and-run-role-snapshot.md)。

### 连接器访问策略（v0.31）

在连接器自己的 `allowed-tenants`/`allowed-*`/`allowed-roles` 过滤之后，可以再加一层只收窄的访问策略。未配置规则时保持原行为（`default-effect: allow`，但连接器自身的白名单仍是第一层）：

```yaml
agentx:
  connectors:
    access-policy:
      default-effect: allow     # 无规则命中时：allow（默认）或 deny
      rules:
        - tool: create_refund   # 省略/空白 = 任意工具；精确匹配 ToolDescriptor.name
          access: write         # read | write | any（默认 any）
          effect: deny          # allow | deny（默认 deny）
          tenants: [tenant-a]
          workspaces: [workspace-1]
          agents: [agent-1]
          users: [alice]
          roles: [finance]      # 非空时与 run 角色快照取交集（any-of）
```

- 每条规则的维度是 AND，集合内是 OR；省略的维度或空集合表示不限制。`deny` 始终优先于 `allow`/`default-effect`；全部匹配规则检查完后，`default-effect: deny` 可以用 `allow` 规则组成白名单。`allow` 规则只能收窄，不能把连接器白名单之外的工具放出来。
- 策略在 `toolsFor(RuntimeRequest)` 返回工具前执行一次（决定模型能看到哪些工具），并在每次 `invoke(ToolInvocation)` 前用服务端生成的 `ToolInvocationContext` 再检查一次。v0.31 起该 context 带有 run 的角色快照（来自创建 run 的签名 token，不来自模型参数）；六参旧构造器等价空角色集，角色条件失败关闭。
- 拒绝的调用返回固定 `Tool access denied by policy`、不调用底层工具，也不暴露命中规则、计数或配置。写工具仍必须经过既有 `ToolApprovalGate`；策略不是审批的替代品。
- 当前 Spring 装配只在 `agentx.runtime=agentscope` 时把策略包到工具 provider 上（Echo 运行时不用工具）。核心提供 `ConnectorAccessPolicy` 端口、`ConnectorToolAccess`/`ConnectorAccessRule` 模型与包装器 `PolicyEnforcedReadOnlyToolProvider`/`PolicyEnforcedWriteToolProvider`；配置中的非法 `effect`/`access`、空 scope 项会在启动时失败。
- 策略规则是启动时静态配置，修改需重启；v0.46 起只有 admin-key 的只读快照与模拟接口（见下），无编辑/热加载 API、策略审计事件、条件审批或动态多级策略。它不取代 `allowed-*`、角色门、资源归属检查、审批、审计或配额。详见 [ADR 0033](architecture/0033-connector-access-policy.md)。

#### 管理员策略快照与模拟（v0.46）

只读运维接口仍用 `X-AgentX-Admin-Key`（浏览器 CORS 不开放该 header），不提供编辑/热加载：

- `GET /v1/connectors/access-policy` 返回 `{defaultEffect, rules[]}`；每条规则以稳定顺序给出 `tool`（null=任意）、`access`（`any`/`read`/`write`）、`effect`、以及 `tenants`/`workspaces`/`agents`/`users`/`roles` 数组（空数组=不限制）。
- `POST /v1/connectors/access-policy/simulate` 接收 `{toolName, access, tenantId, workspaceId, agentId, externalUserId, roles[]}`，只调用当前 `ConnectorAccessPolicy` 返回 `{allowed}`；输入仅用于模拟、不是真实授权，**不检查**连接器白名单、token 作用域、角色门、写审批、访问策略以外的约束或上游资源级权限。`access` 只能是 `read`/`write`；字段非空、≤128 字符，roles 可空。

### 连接器工具调用审计（可选）

v0.18 起，宿主可以签发带 `roles: ["auditor"]` 的 embed token，让审计人员用 `GET /v1/audit/tool-calls` 只读查看同 tenant/workspace/agent 内所有 run 的工具调用生命周期事件；v0.20 起支持在 token 作用域内按 run、用户、工具、事件类型和时间过滤，并用 keyset 游标翻页：

```bash
curl "http://localhost:8080/v1/audit/tool-calls?toolName=lookup_customer&eventType=tool.call.completed&from=2026-12-24T00:00:00Z&limit=100" \
  -H "Authorization: Bearer $AUDITOR_TOKEN"
```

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

- 只有 `auditor` 角色的主体可访问（否则 `403`）；`approver` 不自动获得审计权限，反之亦然。`auditor` 只能读审计，不能读 session/run/events 或使用连接器工具。
- 只返回 `tool.call.started` / `tool.call.completed` / `tool.call.failed` 的元数据；不返回工具参数、结果、错误文案、模型文本或审批参数。按 `occurredAt`、`sequence`、`runId` 降序（最新在前）。
- 可选过滤参数都只能收窄 token 作用域，全部精确匹配：`runId`、`externalUserId`、`toolName`、`eventType`（仅三个工具事件）、`from`/`to`（带 offset 的 ISO-8601 时间，`from` 含、`to` 不含，按事件持久化的毫秒时间比较）。过滤值不能为空、`from` 不能晚于 `to`；空值、超长值、非法时间或非法过滤值返回 `400 invalid_request`。
- `limit` 默认 100、范围 1–500。响应体仍是旧客户端兼容的 `ToolCallAuditView[]`；还有下一页时，响应头 `X-AgentX-Audit-Next-Cursor` 给出不透明游标，把它原样作为下一次请求的 `cursor` 查询参数即可继续，最后一页没有该响应头。游标只编码上一页最后一条的 `(occurredAt, sequence, runId)` 排序位置，不是授权凭证，仍经过同一 token 角色与作用域校验；不要解析或自行构造。
- 作用域严格来自 token 的 tenant/workspace/agent；包含该作用域内所有用户的 run（不是 owner 过滤）。白名单 origin 的浏览器可读取审计游标响应头（CORS 只额外暴露审计与审批这两个游标头）。v0.21 起可用下面的导出接口导出元数据；没有实时推送。详见 [ADR 0020](architecture/0020-tool-call-audit-api.md) 与 [ADR 0022](architecture/0022-audit-query-filters-and-cursor.md)。

### 审计元数据导出（v0.21）

`GET /v1/audit/tool-calls/export` 使用与上面完全相同的 `auditor` 角色、token 作用域和过滤参数，导出同一份 7 字段元数据：

```bash
curl -D audit-export.headers \
  "http://localhost:8080/v1/audit/tool-calls/export?format=csv&toolName=lookup_customer&from=2026-12-24T00:00:00Z&maxRows=1000" \
  -H "Authorization: Bearer $AUDITOR_TOKEN" -o audit.csv
```

- `format` 可选 `csv`（默认）或 `jsonl`，其他值返回 `400`。CSV 第一行是表头 `runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt`，随后每行一条事件（CRLF）；`jsonl` 每行是一个与 `ToolCallAuditView` 字段相同的 JSON 对象。
- `maxRows` 默认 1000、范围 1–5000；`limit` 不适用于导出。单次最多返回 `maxRows` 行；仍有更多数据时返回 `X-AgentX-Audit-Next-Cursor` 响应头，把该值作为下一次的 `cursor` 继续导出；没有该头表示已经到末尾。
- 响应带 `Content-Disposition: attachment`、`Cache-Control: no-store` 和 `X-Content-Type-Options: nosniff`。导出只包含上述 7 个字段，绝不包含工具参数、结果、错误文案、模型文本或审批细节。
- CSV 对逗号、引号、换行按 RFC 4180 转义，并中和以 `=`/`+`/`-`/`@` 或前导 tab/CR/LF 开头的电子表格公式触发值（加 `'` 前缀）。JSON Lines 只输出等价的公共字段。
- v0.45 起可以由宿主按 cursor 手动调用下方的 SIEM webhook 投递；v0.53 起还可在同一配置下启用可选内部调度（见下）。没有文件存储或邮件投递。详见 [ADR 0023](architecture/0023-audit-metadata-export.md)。

### 审计 SIEM webhook 投递（v0.45，可选）

```yaml
agentx:
  audit:
    siem:
      enabled: true
      url: https://siem.example.com/audit-hook
      bearer-token: ${SIEM_BEARER_TOKEN}   # 可选；不写日志/响应
      request-timeout-ms: 5000            # 100..60000
      max-rows: 1000                      # 每页 1..5000
      schedule:
        enabled: false                    # 默认关闭
        tenant-id: tenant-a               # 启用时必填
        workspace-id: workspace-1
        agent-id: agent-1
        interval-ms: 60000                # 1000..86400000
```

`POST /v1/audit/tool-calls/deliver` 复用导出接口的 `auditor` 角色、token 作用域、过滤参数和 `cursor`。平台读取一页最多 `max-rows` 的元数据，向管理员配置的固定 webhook URL POST `application/x-ndjson`（每行与 `ToolCallAuditView` 相同，只含 7 个元数据字段）；配置 `bearer-token` 时带 `Authorization: Bearer`。成功返回 `200 {"delivered":true,"rows":N}`，还有更多数据时沿用 `X-AgentX-Audit-Next-Cursor` 响应头；空页不请求 webhook，返回 rows 0。webhook 非 2xx/超时/网络失败返回固定 `500 Audit SIEM delivery failed`，不会回显上游响应正文；手动接口没有自动重试或幂等去重，由调用方用 cursor 重试并承担可能的重复。未启用时该路由不存在；URL 不可来自请求/模型，不跟随重定向。

**可选内部调度（v0.53）**：同时设置 `agentx.audit.siem.enabled=true` 与 `schedule.enabled=true` 时，平台用配置的 `tenant-id`/`workspace-id`/`agent-id` 构造只读 `auditor` 服务主体，按 `(occurredAt, sequence, runId)` 升序读取该作用域内的工具生命周期审计元数据（首次启用从最早已存事件开始追赶，每个 tick 最多 `max-rows` 行），把每页通过同一个固定 webhook 送出的 JSONL 推送成功后，才把该页最后位置持久化到 V9 表 `agentx_audit_siem_cursor`。默认 60 秒；`interval-ms` 允许 1000..86400000。调度租约是同一行的条件 UPDATE（租约长度 `max(2×interval, request-timeout+5s)`），多个实例同时运行时至多一个实例执行 tick；webhook 失败会保留旧游标并释放租约，下一次 tick 可自动重试。崩溃/超时在 webhook 成功与游标提交之间可能造成**至少一次**重复，接收端必须自行去重；没有 exactly-once、死信队列或按 from/to 过滤调度。手动 `POST .../deliver` 与自动调度游标相互独立（手动投递不会推进调度游标，可能和调度重叠）。启用调度但缺少 scope 字段或间隔非法会启动失败；`schedule.enabled=false` 时不创建调度线程。没有指标或延迟告警。

**v0.65 运维查询与手动重放**：`GET /v1/admin/audit/siem`（仅 `X-AgentX-Admin-Key`，不开放 CORS）返回 `{enabled,scheduleEnabled,cursorPresent,leaseActive,leaseUntil,updatedAt}`；不返回 webhook URL、bearer token、游标原文、审计行或用户身份。`POST /v1/admin/audit/siem/replay` 仅当当前无未过期调度租约时清空游标并释放租约（保持行），否则 `409`；请求线程不投递 webhook，下一次调度 tick 从最早可用事件重投，按至少一次语义可重复已投递元数据。它不提供死信队列、逐条重放、即时投递或 exactly-once；租约仍有效时不得强行清游标。

### 工具调用审计聚合（v0.28）

`GET /v1/audit/tool-calls/summary` 使用与列表、导出相同的 `auditor` 角色、token 作用域和 `runId`/`externalUserId`/`toolName`/`eventType` 过滤条件，对必填时间窗口内的事件按事件类型与工具名计数：

```bash
curl "http://localhost:8080/v1/audit/tool-calls/summary?from=2026-12-24T00:00:00Z&to=2026-12-25T00:00:00Z" \
  -H "Authorization: Bearer $AUDITOR_TOKEN"
```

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

- `from` 和 `to` 必填，仍是带 offset 的 ISO-8601 时间；`from` 含、`to` 不含，`from` 不得晚于 `to`，窗口最长 31 天，否则返回 `400 invalid_request`。`runId`、`externalUserId`、`toolName`、`eventType` 沿用列表的精确匹配、长度与取值校验，只能在 token 作用域内继续收窄。
- 只统计 `tool.call.started` / `tool.call.completed` / `tool.call.failed` 三种事件。`totalEvents = startedEvents + completedEvents + failedEvents`；`eventType` 过滤发生在计数之前，因此只查 `tool.call.failed` 时 started/completed 计数为 0。
- `tools[]` 只包含匹配事件出现过的工具名，按 `totalEvents` 降序、同数按 `toolName` 升序；每项字段与总量字段语义一致。事件缺少工具名或工具名为空白时归入 `unknown-tool`。
- 整个窗口内所有匹配事件都会被计数，不截断、不抽样，也没有 `limit` 或 `cursor` 分页。响应只有计数与工具名，不含事件行、`runId`/`toolCallId`、参数、结果、错误文案、模型文本或审批细节；没有新增响应头、表或迁移。
- 只有 `auditor` 可访问（非 auditor 为 `403 forbidden`）；聚合只读，不产生审计事件。详见 [ADR 0030](architecture/0030-tool-call-audit-summary.md)。

### 浏览器嵌入 SDK 与 Web Component（v0.48 / v0.50，可选）

`embed-sdk/agentx-embed.mjs` 是一个无依赖 ES module，封装公开 HTTP API：`createSession`、`startRun`（自动或显式 `Idempotency-Key`）、`getRun`、`cancelRun`、`listEvents`、`streamRun`（`fetch` + `ReadableStream` 解析 SSE，带 `Authorization: Bearer`，可用 `after` 续传）、`waitForRun`，以及 v0.57 的审批辅助方法 `listApprovals`、`listPendingApprovals`（返回 `{items,nextCursor}`）、`approve`、`reject`、`decideBatch`；v0.61 起 `approve`/`reject` 可选第三参 `{reason}`（省略即保持原无 body 请求），批量项可带 `reason`。示例、类型声明和限制见 [embed-sdk/README.md](embed-sdk/README.md)；Node 内置测试可用 `node embed-sdk/test/agentx-embed.test.mjs` 运行（5 个测试）。

- 宿主后端必须用 admin key 先调 `POST /v1/embed-tokens` 换取短时 embed token，再把 token 交给页面；**不要把 admin key 放在浏览器**。跨 origin 时把页面 origin 加入 `agentx.cors.allowed-origins`。
- SDK 不发起 admin 请求，不自动重连 SSE（用最后 `sequence` 作为 `after` 再调用），不绕过 `run.owner` / 审批 / 配额 / 权限；读取 `approval.requested` 后应按既有审批 API 展示并由有权主体决定。
- v0.50 起 `embed-sdk/agentx-chat.mjs` 自动注册 `<agentx-chat base-url="..." token="..." title="AgentX">` Web Component：shadow DOM 聊天框、用户/助手气泡（只通过 `textContent`，不把模型输出当 HTML）、`message.delta` 增量、Stop 取消、New 重置。属性 `base-url`/`token` 必填，`title`/`placeholder`/`session-title` 可选；v0.59 起 `theme="light|dark|auto"` 可选（默认 light；dark 显式深色；auto 跟随 `prefers-color-scheme`），所有颜色可通过 `--agentx-chat-*` CSS 变量覆盖，元素仍有 `part` 挂点。方法 `sendMessage(text?)`/`cancel()`/`newSession()`；事件 `agentx-event`（每个 RunEvent）、`agentx-run-started`、`agentx-run-complete`、`agentx-run-terminal`、`agentx-approval-requested`、`agentx-error`。`agentx-approval-requested` 只转发公共事件 data（没有参数）；组件不替用户自动批准，宿主仍需按既有审批 API 获取 arguments 并决定。jsdom 测试：`node embed-sdk/test/agentx-chat.test.mjs`（3 个）。
- v0.52 起可把 `embed-sdk/agentx-frame.html` 嵌入 iframe：`iframe.src = frameUrl + '#' + new URLSearchParams({'base-url': apiBase, token: embedToken, title: 'Support'})`。页面只从 fragment 读取配置，读取后立即 `history.replaceState` 清理 URL fragment，再渲染 `<agentx-chat>`；fragment 不会发给静态文件服务器。`agentx-frame-config.mjs` 校验 http(s) base-url/非空 token，错误不回显 token。iframe 页面仍需托管在 CORS 允许的 origin；没有浏览器 UI/沙箱策略验收。测试：`node embed-sdk/test/iframe-config.test.mjs`（2 个）。
- v0.59 提供 light/dark/auto 主题变量和 `part` 挂点；v0.62 起 `scripts/verify-browser-embed-acceptance.ps1` 在真实无头 Edge/Chrome 中通过临时 CORS origin 验收 SDK 和 `<agentx-chat theme="dark">`（需本机浏览器，显式运行）；v0.63 同一次运行还加载非 sandbox 的 `agentx-frame.html` iframe，验证 fragment 清除、title 和 iframe 内聊天。仍没有完整 UI 皮肤、自动重连、严格 iframe 沙箱/CSP 或可访问性自动化验收。v0.49 已通过 Node 22 第二宿主无头验收：`scripts/verify-embed-sdk-acceptance.ps1 -ServerJar <server jar>` 启动真实 Echo 服务，Node 宿主仅经 SDK 完成 token→session→run→SSE→waitForRun→listEvents，输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`。本次实测 run `run_a03d8c558eb846eaaaf9809f2afaac80`，`message.delta=4`，回复 `AgentX echo: hello embed sdk`。

### 浏览器 CORS 白名单（可选）

嵌入页面与平台不同 origin 时，需要显式配置允许的浏览器 origin：

```yaml
agentx:
  cors:
    allowed-origins:
      - https://embed.example.com
      - http://localhost:3000
```

也支持逗号分隔的 `AGENTX_CORS_ALLOWED_ORIGINS`。白名单为空或不配置时完全不启用 CORS（默认）；每项必须是精确的 `http(s)` origin（scheme + host + port），拒绝 `*`、子域通配符、路径、query、userinfo，非法配置启动失败；修改需重启。

只有白名单 origin 的 `/v1/**` 预检通过，允许 `GET`/`POST`/`DELETE`/`OPTIONS` 和 `Authorization`、`Content-Type`、`Idempotency-Key`、`Accept`、`Last-Event-ID` 请求头，不使用 cookies。`X-AgentX-Admin-Key` 不在允许列表，管理员接口仍只能由宿主后端调用。CORS 不代替认证和 scope 校验。详见 [ADR 0021](architecture/0021-cors-allowlist.md)。

### 写工具与审批 API

宿主既可用上面的 `write-tools` 声明 HTTP 写工具（产生 `HttpWriteToolProvider`），也可通过 `WriteToolProvider` Bean 提供自定义 `WriteTool`；两者会合并进 run 级写工具集（重名即失败）。只有 `agentx.runtime=agentscope` 会执行工具，每次写调用都会在 `tool.invoke` 之前经过 `ToolApprovalGate`，没有“跳过审批”的开关。

```java
@Bean
WriteToolProvider writeTools(MyRefundWriter writer) {
    return request -> request.agentId().equals("agent-1")
        ? List.of(writer) : List.of();
}
```

人工确认流程：

1. SSE 出现 `approval.requested`（`data` 含 `approvalId`、`toolCallId`、`toolName`、`status=pending`）后，run 所属用户调用 `GET /v1/runs/{runId}/approvals` 查看完整 `arguments`。
2. 调用 `POST /v1/runs/{runId}/approvals/{approvalId}/approve` 或 `.../reject`；同一主体重复相同决定幂等且不重复写事件，相反决定或已结束审批返回 `409`，其他用户访问返回 `404`。
3. 决定落库后 SSE 出现 `approval.decided`（`status` 为 `approved`/`rejected`/`expired`/`cancelled`）。批准后工具才执行并进入 `executed`（成功）或 `failed`（工具失败），随后出现 `tool.call.completed` / `tool.call.failed`。拒绝、过期、取消或租约失效都不会执行写工具。

默认审批等待 `AGENTX_APPROVAL_TTL_MS=120000`、轮询 `AGENTX_APPROVAL_POLL_INTERVAL_MS=100`，run 默认超时 `AGENTX_RUN_TIMEOUT_MS=300000`。审批等待仍是阻塞轮询，但 v0.29 起会释放 worker 并发执行 permit：等待期间其他 run 可以被领取，等待结束后先重新取得 permit 才继续；run 保持 `RUNNING` 并继续续租。`agentx.worker.max-active-runs`（`AGENTX_WORKER_MAX_ACTIVE_RUNS`，默认 `0` 表示 2×`agentx.worker.concurrency`）同时限制执行中与等待中的 run 数，显式值必须不小于 concurrency。建议审批 TTL 小于 run 超时；取消、TTL、读取错误和重新取得 permit 时的中断都不会导致 permit 泄漏或重复释放。审批参数只通过所有者审批 API 返回，不进入 SSE 或公共事件；终态参数默认保留 24 小时后由 `ApprovalRetentionWorker` 脱敏为 `{}`（`AGENTX_APPROVAL_RETENTION_MS` 可调，`AGENTX_APPROVAL_RETENTION_ENABLED=false` 关闭自动清理）。详见 [ADR 0011](architecture/0011-write-tool-approvals.md)、[ADR 0014](architecture/0014-approval-events-and-argument-retention.md) 和 [ADR 0031](architecture/0031-approval-wait-worker-slot-release.md)。取消与中断语义见 [ADR 0012](architecture/0012-cancellation-propagation-and-interruption.md)。

### 独立审批人角色与四眼审批（可选）

embed token 请求可带宿主后端的 `roles` 数组；本轮只有 `approver` 有语义。角色写在签名 token 中（`v3` payload），不能由浏览器请求体或模型参数追加。`roles` 最多 16 个、去重排序，名字须匹配 `[A-Za-z][A-Za-z0-9_.:-]{0,63}`；非法值签发时返回 `400`。

**v0.58 可选角色目录**：`agentx.security.allowed-roles` 配置允许写入新 embed token 的角色名（`AGENTX_SECURITY_ALLOWED_ROLES` 可用逗号分隔；最多 64 个唯一合法名）。为空时保持旧行为、只做角色名字格式校验；非空时 `POST /v1/embed-tokens` 请求任一目录外角色返回 `400 invalid_request`（现有 token 到期前仍有效，不会被撤回）。`GET /v1/admin/roles` 需要 `X-AgentX-Admin-Key`，返回 `{"restricted":true|false,"roles":["approver","auditor"]}`（排序）。目录约束新 token 签发且不授予角色；v0.72 起若非空，还会在启动时校验 HTTP 手写 tools/write-tools、OpenAPI/OpenAPI-write 配置与 MCP servers 的 `allowed-roles` 必须在目录内（否则启动失败并指出配置位置），但不改变运行时授权顺序；不是用户角色管理/KMS/策略模板。配置非法（空名、非法名、重复、超过 64）启动失败。详见 [ADR 0058](architecture/0058-embed-token-role-catalog.md)。

```bash
curl -X POST http://localhost:8080/v1/embed-tokens \
  -H "X-AgentX-Admin-Key: $AGENTX_ADMIN_KEY" \
  -H "Content-Type: application/json" \
  -d '{"tenantId":"tenant-a","workspaceId":"workspace-1","externalUserId":"bob","agentId":"agent-1","ttlSeconds":900,"roles":["approver"]}'
```

- 同一个 tenant/workspace/agent 内，带 `approver` 角色的非 owner 用户可以 `GET /v1/runs/{runId}/approvals` 查看参数并 `approve`/`reject`；run owner 始终可以查看自己 run 的审批。
- 默认 `agentx.approval.require-independent-approver=false`，保留 owner 自批；设为 `true`（`AGENTX_APPROVAL_REQUIRE_INDEPENDENT_APPROVER=true`）后，owner **即使带 `approver` 角色**也不能批准/拒绝自己的 run，返回 `403`。另一个同作用域且 `approver` 角色的用户才能决定。
- 审批人用 `GET /v1/approvals/pending?limit=50` 发现待办：仅 `approver` 角色可用（否则 `403`），按 token 的 tenant/workspace/agent 过滤，只含其他用户的 RUNNING run 的 PENDING 审批（排除自己的 run），按 `created_at`、`approval_id` 升序；`limit` 默认 50、范围 1–200。返回与 run 级列表相同的 `ToolApprovalView`，含 `arguments`。v0.22 起可选 `toolName`/`externalUserId` 精确过滤（`externalUserId` 是请求所属用户，不是审批人），还有更多待办时响应头 `X-AgentX-Approval-Next-Cursor` 给出不透明游标，把该值原样作为下一次的 `cursor` 即可继续，最后一页没有该头；没有推送，处理后再次轮询即可。详见 [ADR 0024](architecture/0024-approval-queue-filters-and-cursor.md)。
- 无角色、跨 tenant/workspace/agent 的用户看不到 run 的存在，返回 `404`；这仍是资源归属校验，不是连接器级 RBAC。v0.55 支持**多人审批门槛**（`agentx.approval.required-approvals`，默认 `1`，范围 `1..10`）：当值大于 1 时，每个同作用域、满足 `approver`/四眼规则的审批人投一票，审批保持 `pending`，达到 N 个**不同 externalUserId** 的批准票后才转为 `approved` 并写一次 `approval.decided`；任何有资格的审批人拒绝则立即 `rejected`。重复投票（同 externalUserId）幂等且不增加计数；最后一票的审批人作为 `decidedBy`。票存储在 V10 `agentx_tool_approval_vote`（已批准的历史审批升级时回填一票）。`ToolApprovalView` 追加 `approvalsReceived`（已记录的不同批准票数）和 `requiredApprovals`。配置在重启时读取，改动后同样作用于已有 PENDING 审批；不是顺序多级链、条件批准或复选审批。详见 [ADR 0017](architecture/0017-independent-approver-role-and-four-eyes.md)、[ADR 0018](architecture/0018-approver-pending-queue.md) 和 [ADR 0055](architecture/0055-multi-approver-quorum.md)。
- v0.60 起 approve/reject 可带可选 JSON body `{"reason":"..."}`（无 body/空对象兼容），`/v1/approvals/batch-decide` 每项也可带 `reason`。理由会去掉首尾空白，最长 500 字符，空白视为未提供；超长返回 `400 invalid_request`。最终审批的 `decision_reason` 存 V12 `agentx_tool_approval` 并在 `ToolApprovalView.decisionReason` 返回；批次的全部结构校验仍在任何决定执行前完成，批内某项超长会整体 400。多审批门槛下每张批准票的理由写入 `agentx_tool_approval_vote.reason`，最终 `decisionReason` 是达到门槛时的最后一张票理由。拒绝理由也按同一规则保存。理由是纯文本，不是 HTML/Markdown，不进入 SSE/公开事件，也不是条件批准。
- v0.64 起 `GET /v1/runs/{runId}/approvals/{approvalId}/votes` 可读取审批的投票历史：返回按 `(decidedAt, approverExternalUserId)` 排序的 `{approverExternalUserId, decidedAt, reason}` 数组；仅 run owner 或同 tenant/workspace/agent 的 `approver` 可读（与审批列表同一可见性），未知/不匹配/越权统一 `404`。只读，无分页，不返回审批 arguments；普通 reject 无票、单审批门槛的批准在 JDBC 实现中也会有一票（`requiredApprovals=1`）。理由仍是纯文本，中间票 reason 现可通过此接口查看。

### 批量审批决策（v0.26）

`POST /v1/approvals/batch-decide` 允许一次提交最多 50 条独立审批决定，适合审批人处理一页待办；它只是输入分组，不改变任何单项授权的条件：

```bash
curl -X POST http://localhost:8080/v1/approvals/batch-decide \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"decisions":[
    {"runId":"run_...","approvalId":"apr_...","decision":"approve"},
    {"runId":"run_...","approvalId":"apr_...","decision":"reject"}
  ]}'
```

```json
{
  "results": [
    {"index":0,"ok":true,"approval":{"status":"approved"},"error":null},
    {"index":1,"ok":false,"approval":null,
     "error":{"code":"not_found","message":"Approval not found"}}
  ]
}
```

- 请求体 `decisions` 必须包含 1–50 项；`decision` 只接受 `approve` 或 `reject`，`runId`/`approvalId` 须为 1–160 字符且同一批次内 `approvalId` 不能重复。空/超限/缺字段/重复/未知 decision/畸形 JSON 整体返回 `400 invalid_request`，不会执行任何一项。
- 请求结构合法时 HTTP 状态是 `200`，每项按输入顺序返回 `index`、`ok`、成功时的完整 `approval`（与单条决定相同的 `ToolApprovalView`）或失败时的安全 `error`。每一项仍执行与单条决定相同的 `ApprovalAccessPolicy`、run 归属/scope、`approver` 角色、四眼 `require-independent-approver` 和 run 仍为 RUNNING 的条件状态迁移；batch 没有提升权限或绕过四眼。
- 各项彼此独立、**不是原子事务**：前面的成功决定不会因为后面的失败或冲突回滚；失败项常见 `not_found`（未知/跨作用域/不属于该 run）、`forbidden`（四眼模式下 owner 自批）或 `conflict`（已批准/已拒绝/run 已结束）。重复同一成功决定仍幂等，相反决定仍是冲突。不会新增审批事件字段；每次实际状态迁移仍由既有存储写 `approval.decided`。
- 该接口只批量提交单项决定，不提供按需过滤自动批准、条件批准、顺序多级审批或后台批处理；v0.60 起每项可选 `reason`（校验与单条相同）；仍按 v0.11–v0.24 的单条审批语义执行。v0.29 的等待槽位释放由普通审批等待监听器完成，不是批量接口的新能力。详见 [ADR 0028](architecture/0028-batch-approval-decisions.md)。

### embed token 签名密钥轮换（可选）

`agentx.security.signing-secret` 是唯一用于签发新 token 的 active key，默认 key id 为 `k1`（可用 `AGENTX_SIGNING_KEY_ID` 修改）。轮换步骤：

1. 生成新的随机 secret，把 `AGENTX_SIGNING_SECRET` 设为它，并把 `AGENTX_SIGNING_KEY_ID` 设为新的唯一 id（如 `k2`）。
2. 把旧 secret 配到 `verification-keys`（包含旧 id），重启服务。新 token 只由 active key 签发，旧 key 只用于验证；旧 token 在最长 TTL（3600 秒）内仍可用。
3. 等旧 token 过期后从 `verification-keys` 移除旧 key 并重启；用旧 key 签发的未过期 token 会立即返回 `401`。

```yaml
agentx:
  security:
    signing-secret: ${AGENTX_SIGNING_SECRET}
    signing-key-id: ${AGENTX_SIGNING_KEY_ID:k2}
    verification-keys:
      - id: k1
        secret: ${AGENTX_OLD_SIGNING_SECRET}
```

`verification-keys` 不能签发 token，key id 不能与 active key 重复。v0.13 及更早版本签发的无 key id token 仍可验证，只要它的签名密钥还在 active 或 `verification-keys` 中；删除该密钥即撤销它们。密钥只在启动时加载；没有 KMS、自动轮换、热加载或撤销列表。详见 [ADR 0016](architecture/0016-embed-token-signing-key-rotation.md)。

### 获取嵌入凭据

宿主**后端**调用 token 签发接口。这里的 `X-AgentX-Admin-Key` 是当前基线的引导管理员凭据，生产环境应改为平台操作员身份/授权体系。

```bash
curl -X POST http://localhost:8080/v1/embed-tokens \
  -H "X-AgentX-Admin-Key: $AGENTX_ADMIN_KEY" \
  -H "Content-Type: application/json" \
  -d '{"tenantId":"tenant-a","workspaceId":"workspace-1","externalUserId":"alice","agentId":"agent-1","ttlSeconds":900}'
```

响应中的 `token` 交给嵌入端或受信任的浏览器组件使用，TTL 为 30–3600 秒；长期管理员密钥不能发送给浏览器。

### 创建会话并发起一次运行

```bash
# 假设 TOKEN 是上一步返回的 token
curl -X POST http://localhost:8080/v1/sessions \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"title":"第一个会话","context":{"page":"customer:42"}}'

curl -X POST http://localhost:8080/v1/sessions/<sessionId>/runs \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: hello-001" \
  -H "Content-Type: application/json" \
  -d '{"message":"hello"}'

# 返回 202 和 runId；随后订阅事件流，终态后连接自动关闭
curl -N "http://localhost:8080/v1/runs/<runId>/events/stream?after=0" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Accept: text/event-stream"

# 或者查询已记录的 JSON 事件
curl http://localhost:8080/v1/runs/<runId>/events \
  -H "Authorization: Bearer $TOKEN"
```

当前 `agentx.runtime=echo` 的回复是 `AgentX echo: hello`，仅用于证明链路。完整接口语义见 [architecture/API.md](architecture/API.md)。

## 测试

```powershell
cd agentx-platform
mvn test

# 只跑核心
mvn -pl agentx-core -am test
```

2026-12-28（v0.299 下一轮）从干净的模块输出执行 `mvn test`：默认 Maven 测试共 **349 项，344 通过、0 失败、5 项跳过**；5 项全部是 PostgreSQL 专项用例（`PostgresJdbcAcceptanceTest` 4 项与 `PostgresServerApiAcceptanceTest` 1 项，未设置 `AGENTX_PG_TEST_URL` 时跳过）。新增覆盖 Agent 草稿/发布并发冲突、SQLite 重启恢复、V12→V13 升级、Run 固定版本与旧宿主兼容、只读工具绑定交集与撤销、多 Agent 并发隔离、控制台会话/CSRF/越权/调试 token/独立审批身份、会话过期。`embed-sdk` Node 测试 **25/25**、`agentx-console` Vitest **13/13** 均通过；统一验收与真实浏览器证据见 `target/verification/` 报告及[Agent 配置契约 ADR](architecture/0299-agent-configuration-and-console.md)。实库及浏览器的历史证据见[验收运行手册](architecture/0035-acceptance-runbook.md)。

**v0.299 Full 验收结果（提交 `b129a9b`，干净工作区）**：`./scripts/verify-all.ps1 -Profile Full -NodePath <node22>` 退出码 0，报告为 `target/verification/20261228-094534-69c59b39/report.json` / `summary.md`。步骤 `dependency-check`、`maven-package`、`sdk-test`、`sdk-typecheck`、`node-host`、`console-test`、`console-typecheck`、`console-build`、`postgres`、`mcp-sdk`、`admin-observability`、`browser-matrix`、`console-e2e` 全部通过；PostgreSQL 16 实库全量 **349/349、0 skipped**，JAR `agentx-server-0.299.0-SNAPSHOT.jar` SHA-256 `3e332be86b9245afcda8fccff981c68d1b0e3f12418ad45bf89e165b532409f9`，报告 `workspaceDirty=false` 且脱敏检查通过。缺 Docker 场景由 `verify-all.tests.ps1` 的阻塞用例覆盖；真实外部 MCP/业务系统和在线模型验收仍单列，不由该报告推断。

**干净检出复现（提交 `b129a9b`）**：在独立 `git worktree` 中对没有 `node_modules`/`target`/`dist` 的提交运行 `-Profile Local` 退出码 0，全部 10 个步骤通过（包含 `sdk-install` 与 `console-install` 两次 `npm ci`、SDK/控制台单测与类型检查、Node 宿主、控制台构建），报告 `target/verification/20261228-094926-9ea67c48-clean-worktree/report.json`（`workspaceDirty=false`）。

以下为早期版本使用项目内 `target/build-m2` Maven 仓库的历史记录。

- 默认 `mvn test`（不设置 `AGENTX_PG_TEST_URL`）：**322 通过 / 0 failures / 0 errors / 4 skipped**（跳过的是 2 个 PostgreSQL 实库测试类中的 4 个用例）。
- v0.175 的 PostgreSQL 实库验收（历史结果）：在 Docker Desktop 的 PostgreSQL 16 中运行 `./scripts/verify-postgres.ps1`（一次性 `postgres:16-alpine` 容器，`-HostPort 55505`，已清理）：全量 **326 个测试，326 通过 / 0 failures / 0 errors / 0 skipped**。v0.176 修复 ApiExceptionHandler 的 JSON 错误响应协商后，Docker Desktop 引擎在启动尝试后仍不可用（WSL `LxssManager` 已停止），未获得 v0.176–v0.190 期间的 PostgreSQL 实库结果；该期间仅改 HTTP Content-Type、查询 limit 与嵌入 SDK/组件。
- **v0.191 恢复实库验收**：启动 WSL `LxssManager` 并启动 Docker Desktop 后，`docker version` 返回 29.6.1；在当前 v0.190 树运行 `./scripts/verify-postgres.ps1 -HostPort 55508 -MavenRepoLocal target\build-m2`（一次性 `postgres:16-alpine` 容器，已清理）：全量 **326 个测试，326 通过 / 0 failures / 0 errors / 0 skipped**，`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55508/agentx_test`，日志 `target/postgres-acceptance-v0191.log`。默认无 PostgreSQL 时仍是 322 通过 / 4 skipped。

### 验收脚本与真实环境状态（v0.33）

`scripts/acceptance-smoke.ps1` 对已经启动的真实服务走公共 HTTP API：用管理员密钥签发 embed token、创建 session、启动 run、等待终态、输出事件类型计数与工具调用事件数；可选 `-RequireToolEvents` 和 `-ExpectedReply`。脚本不打印 token、管理密钥、参数或结果。

```powershell
./scripts/acceptance-smoke.ps1 -BaseUrl http://127.0.0.1:8080 `
  -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY -Message "acceptance smoke"
```

当前状态（2026-12-26）：本地全量测试、Echo HTTP smoke 与**官方 MCP TypeScript SDK 本地 Streamable HTTP 协议验收**已通过；**真实 AgentScope 在线模型 qwen-plus 验收也已通过**：run `run_6ffbe9b79bc2435eb934d110391a236c` succeeded，回复 `agentx-ok`，事件含 `model.usage=1`、`message.delta=2`、`run.completed=1`（`DASHSCOPE_API_KEY` 只从用户环境变量加载到进程，未写入仓库/日志）。另一次**真实模型 qwen-plus + 官方 MCP SDK 本地只读工具链**也已通过：run `run_b2552455611f48a8810b969d45a2845b` succeeded，回复 `agentx-tool`，`model.usage=2`、`tool.call.started=1`、`tool.call.completed=1`（工具 `sdk_echo`，loopback 官方 SDK 对端；不是外部 MCP 服务器验收）。**PostgreSQL 16 实库验收也已通过**：Docker Desktop 启动后运行 `./scripts/verify-postgres.ps1`（一次性 `postgres:16-alpine` 容器，`-HostPort 55505`，已清理），**326 个测试全部 326 通过 / 0 skipped**，覆盖 V1–V12 迁移、JDBC 并发/配额、SIEM 调度游标、管理、运行态与调度配置、Prometheus 指标快照、指标阈值告警评估与手动/定时 webhook 投递及运行态/告警配置只读快照、模型成本汇总、审批投票门槛与决定理由、迁移校验历史、嵌入 token 角色目录及连接器/访问策略角色校验、admin key 轮换验证与验证环计数、嵌入签名密钥环元数据、配额配置只读快照、会话/运行分页、MCP 显式/定时刷新与状态/工具目录/调度配置查询、OAuth client/provider 配置只读目录、token 缓存状态与 user 连接聚合摘要、admin 数据库健康检查、HTTP 连接器工具目录、管理员应用信息、服务重启与 HTTP API。**真实外部 MCP 服务器与真实业务系统连接器验收尚未执行**——没有可用的真实 MCP/业务端点和凭据。官方 SDK 验收是独立实现的本地对端（`acceptance/mcp-sdk`，通过 `./scripts/verify-mcp-sdk-acceptance.ps1` 显式运行），不是默认 `mvn test` 套件，也不能当作真实外部 MCP 验收。启动真实服务、验收标准和解除阻塞后的记录要求见[验收运行手册](architecture/0035-acceptance-runbook.md)。

## 设计起点

详细决策见 [architecture/0001-foundation.md](architecture/0001-foundation.md)，异步运行与事件流见 [architecture/0003-async-runs-and-event-streams.md](architecture/0003-async-runs-and-event-streams.md)。四条不可破坏的规则：

1. **服务优先，薄嵌入**：独立服务是主形态；后续的 iframe/Web Component/JS SDK 只是接入方式。
2. **同一内核，两种部署**：自托管与托管不 fork 代码；差异只在配置、控制面和基础设施组合。
3. **公共协议稳定，框架可替换**：运行时、持久化、模型供应商都藏在端口后面。
4. **授权在工具执行前完成**：模型可以提出动作，但不能决定权限；宿主不能靠隐藏 URL 充当访问控制。

## 下一步顺序

v0.300 已按 [NEXT_ITERATION](docs/NEXT_ITERATION.md) 交付 **AX-010A/B/C、AX-017、AX-018、AX-019**：写执行台账与人工核销、跨重启审批恢复原型、服务端多模型路由、控制台多账号/多角色/持久化会话/操作审计、策略版本化与 Agent 归档生命周期（schema V17），并保持统一验收与真实浏览器控制台端到端全绿。**AX-004 / AX-009**（第二阶段真实 ERP 接入）仍因外部 `wl95` 环境、最小权限账号与真实模型 Key 未就绪而保持条件待办。下一步安排见[路线图](docs/ROADMAP.md)，已完成版本见 [CHANGELOG.md](CHANGELOG.md)。

### 后续专项储备

1. **身份与凭据治理**：补全连接器级 RBAC、角色管理和策略模板；补 KMS、自动轮换与更完整的凭据生命周期，并验证真实外部 OAuth 提供商。
2. **连接器与业务验收**：接入真实外部 MCP 服务器和真实业务系统，验证资源级授权、租户隔离和写入链路；补 MCP 通知式动态工具发现/自动调度（v0.87 已有 admin 手动 refresh，v0.88 已有可选定时间隔）。
3. **写操作治理**：补跨重启可恢复的审批挂起、副作用分级、条件审批、顺序多级审批与补偿对账，并检查上游写入的幂等实现。
4. **可观测性与吞吐**：补指标告警、供应商账单对账、SIEM 死信/重放；评估 PostgreSQL `LISTEN/NOTIFY` 或批量 delta 写入，并补 down migration、零停机迁移和高并发 soak 验证。
5. **嵌入体验**：v0.59 已有 `<agentx-chat>` 的 light/dark/auto 主题变量与 CSS parts；v0.62 已有真实无头 Edge 的 SDK/聊天组件 smoke，v0.63 增加 iframe 嵌入 smoke；仍补跨浏览器矩阵、严格 iframe 沙箱/CSP、可访问性验收和完整 UI 皮肤。

在这些完成前，不增加多 Agent、代码沙箱、语音、计费或连接器市场。
