# AgentX Platform 开发约束

本目录是从零构建的独立平台，不属于根目录的 ERP + Spring AI 项目。不要将 `wl95/`、`agent-standalone/` 的类、模型、装配或数据库表复制进来。

## 模块规则

- `agentx-protocol`：公共 wire contract，无 Spring、模型 SDK 或运行时依赖。
- `agentx-core`：领域、应用服务、端口。不得依赖 HTTP、Spring、AgentScope 或模型客户端。
- `agentx-server`：HTTP 适配器和开发用实现；业务规则不要写进 Controller。
- `agentx-persistence-jdbc`：数据库适配器；状态迁移与事件的原子性在这个模块内完成，不要拆回服务层各自写库。
- `agentx-runtime-agentscope`：只把 AgentScope 事件适配成 `AgentRuntime`/`RuntimeOutput`。AgentScope、Spring 类型不得进入核心或协议；每轮运行创建新 `ReActAgent`，不要跨租户或跨 run 共享携带会话状态的 Agent 实例。
- `agentx-connector-http`：配置驱动的 HTTP 连接器（只读 `HttpReadOnlyTool` 仅 GET；写工具 `HttpWriteTool` 实现 `WriteTool`，支持显式 POST/PUT/PATCH/DELETE），不依赖 Spring/AgentScope。不要给模型可控制 host、method、任意 header、重定向或响应正文大小的入口；只读配置禁止加 `method` 开关，写操作走独立的 `HttpWriteToolConfig`（显式 `body` 字段映射与 `allowed-tenants`）和平台审批门禁。
- `agentx-connector-mcp`：配置驱动的受控 Streamable HTTP MCP 客户端，只依赖协议/核心、JDK HttpClient 和 Jackson，不依赖 Spring/AgentScope。只做显式白名单工具到 `ReadOnlyTool`/`WriteTool` 的映射，不把 MCP 协议对象、原始响应或服务器注解带进核心；只读分类只来自管理员 `read-only-tools`，其余允许工具一律按写处理。
- 后续可增加 `agentx-connector-sdk`、运行时适配器、嵌入 SDK；它们依赖协议/核心，反向依赖禁止。

## 不可违背的边界

- 租户、工作区、用户、Agent 的归属以服务端解析出的主体为准，不信任请求体或模型参数。
- 公共响应只使用平台自己的类型；不暴露框架内部事件、异常栈或模型原始对象。
- 运行前授权，写操作须有确认与幂等；未知/不属于主体的资源返回 404。
- 不要假装流式；没有真实增量事件时，不把最终文本切片推送。
- 不在源码、测试、日志或默认配置中写入真实密钥。测试使用合成的非生产密钥。
- 状态迁移必须经过 `RunStore` 并在同一事务内写对应事件；不要新增“先保存状态、稍后补事件”的路径。
- 启动 run 只入队，后台 worker 通过 `claimForExecution`/`executeClaimed` 执行；不要在 Controller 或 SSE 线程中直接调用 runtime。
- SSE 只消费公共 `RunEvent` 和持久化事件；不要发送框架内部事件。发送顺序是先读状态、再读事件，避免漏掉终态。
- 本地默认数据库是 SQLite；H2 仅用于内存测试；生产目标是 PostgreSQL。不要恢复对 `SELECT ... FOR UPDATE` 的无条件依赖。
- 所有 worker 的 delta/终态写入必须带 worker ID 和生效租约条件；不要为了“能写进去”绕过 lease fencing 或自动重跑过期 run。
- AgentScope 适配只把文本增量和工具生命周期映射为平台事件；不要把 ThinkingBlock、原始 ToolUseBlock/参数、工具结果或 AgentScope 异常对象直接发送到公共 API。不要私自给 Agent 注册会修改业务数据的工具。
- 工具只能经 `ReadOnlyToolProvider` / `WriteToolProvider` 在认证后的 run 范围内授权；provider 按主体过滤，工具自身还必须校验资源归属。不要提供“所有工具对所有请求可见”的默认路径。
- `ReadOnlyTool` 不得修改业务状态。不要绕过工具端口直接挂 AgentScope 工具；工具参数、原始结果和异常不得写入公共事件、日志或错误文案，公开工具事件只含 `toolCallId`/`toolName` 和稳定状态。
- 新增工具事件必须经过 `RunService` 与 `RunStore` 的租约 fencing 和事务写入，不得从 AgentScope 回调线程直接写数据库。
- HTTP 连接器每个工具必须显式声明 `allowed-tenants`；不要恢复全局工具可见性、跟随重定向、把上游错误正文回传模型，或在日志/异常中输出 header、URL query、参数或响应。
- OpenAPI 只读导入（v0.23）：只能通过 `agentx.connectors.http.openapi` 的本地 `classpath:`/`file:` JSON 与显式 `allowed-operation-ids` 注册 `GET` 操作；只支持 path/query 标量参数并映射到现有 `HttpReadOnlyToolConfig` 的安全边界。不得导入写操作、header/cookie 参数、requestBody、外部/循环 `$ref`、operation/path-level servers、`allowReserved` 或非标量 schema，也不得根据 spec 的 security schemes 自动构造 header/凭据。base URL 只能来自 `base-url` 或具体 `servers[0].url`；静态 header、credential-header、timeout、max-response-bytes 与 allowed scopes 必须来自管理员配置，tenant 必须显式声明。导入工具必须与手写工具一起查重，继续使用固定 host/GET/无重定向/响应上限；错误启动时 fail-fast，不把 spec 内容或 header 值写入日志/错误。不要增加未经显式 allowlist 的全量操作/写操作导入或远程获取 spec 的路径。
- OpenAPI 写操作导入（v0.24）：只能通过独立的 `agentx.connectors.http.openapi-write` 本地 `classpath:`/`file:` JSON 与显式 `allowed-operation-ids` 注册 `POST`/`PUT`/`PATCH`/`DELETE`；不得把它合并进只读 `openapi` 或给只读配置加 method 开关。只支持 path/query 标量参数与 `application/json` 请求体对象：请求体必须是 `type: object` 且仅有顶层 `string`/`number`/`integer`/`boolean` 属性，属性名同时是上游 JSON 字段名和输入参数名并自动成为 body 映射；`additionalProperties` 只能缺省或 `false`，拒绝 `allOf`/`oneOf`/`anyOf`/`not` 等组合 schema、嵌套对象/数组、`header`/`cookie` 参数、参数 `content`、不支持的 `style`/`allowReserved`、外部/循环 `$ref`、operation/path-level servers 及 server variables。POST/PUT/PATCH 必须有非空 JSON body，DELETE 不得有 requestBody。base URL、静态 header、credential-header、idempotency-header、timeout、max-response-bytes 与 allowed scopes 必须来自管理员配置，tenant 必须显式声明，不读取 spec 的 security schemes；导入工具与手写 `tools`/`write-tools` 及其他导入工具不区分大小写查重，错误启动 fail-fast 且不把 spec 原文或 header 值写入日志/错误。导入结果只能经 `HttpWriteToolProvider` 进入既有 `WriteToolProvider`，必须继续经过审批门禁、run 角色快照和 `approvalId` 幂等路径，不得新增绕过审批的执行通道。
- 受控 MCP 客户端（v0.25）：只能通过 `agentx.connectors.mcp.servers[]` 显式配置的 Streamable HTTP 端点与静态 header 连接；启动时完成 `initialize`、`notifications/initialized` 和分页 `tools/list`（支持 `application/json` 与 `text/event-stream` 响应），只注册 `allowed-tools` 白名单中存在且通过平台工具名校验的工具，缺失/重名/协议错误/响应超限等启动 fail-fast，不暴露未列出的工具。`read-only-tools` 必须是 `allowed-tools` 的子集且是唯一只读分类来源；不得相信服务器 `annotations.readOnlyHint`，其余允许工具一律是审批门禁后的 `WriteTool`。MCP 结果只消费 `type: text` 内容（无文本时回退 `structuredContent`）并设内容上限；`isError`、JSON-RPC 错误和网络/协议错误返回固定安全失败文案，不回传上游错误正文，不把原始 JSON-RPC 消息、参数、结果或 header 写入公共事件/日志。MCP 工具名与手写工具及 HTTP/OpenAPI 导入工具不区分大小写唯一；作用域来自管理员配置并与 run 的 tenant/workspace/agent/user/角色快照取交集，`allowed-tenants` 必填。端点必须是具体 http(s) URL 且无 userinfo/query/fragment，不跟随重定向，不允许静态 header 覆盖 Content-Type/Accept/Mcp-Session-Id/MCP-Protocol-Version 等传输头；请求/响应受超时与大小上限约束。不支持 stdio、OAuth 授权流程、动态 `tools/list_changed`、sampling/roots/elicitation，也不允许模型选择 URL/header；v0.27 的按用户委派凭据见下一行。MCP 写调用仍必须走既有 `WriteToolProvider` 与审批门禁，只能把 `approvalId` 作为 `_meta["agentx/idempotencyKey"]` 透传，不能宣称上游 exactly-once 或绕过审批。
- 批量审批决策（v0.26）：`POST /v1/approvals/batch-decide` 只接受 1–50 项 `{runId, approvalId, decision}`，`decision` 只能是 `approve`/`reject`，ID 长度为 1–160、同一批次内 `approvalId` 不得重复；空、缺字段、null、超限、重复、未知 decision、畸形 JSON 必须在执行任何决定前整体返回 400。结构合法时返回 200 与按输入顺序的 `results[]`（`index`、`ok`、成功时的 `ToolApprovalView` 或失败时的安全 `error`）。每一项都必须复用单条 `ToolApprovalService.decide(actor, ...)` 的认证后主体、run 归属/作用域、`approver` 角色、四眼 `require-independent-approver` 和 RUNNING run 条件状态迁移；不得因为批量接口放宽权限、跳过四眼、绕过审批事件或让 owner 自批。各项彼此独立且**非原子**，前面成功的决定不会因后面失败回滚；失败项不得返回审批参数，错误码只能是既有安全语义（not_found/forbidden/conflict 等），仍幂等重复同决定、相反决定 conflict。不新增审批事件类型或字段，仍由既有存储写 `approval.decided`；不提供自动/条件批准、多级审批、审批理由或后台批处理；v0.29 的等待槽位释放独立于批量接口。
- MCP 按用户委派凭据（v0.27）：只有 MCP 服务器配置 `credential-header` 时才启用按用户凭据，并且必须存在宿主 `DelegatedCredentialProvider` Bean，否则启动失败。发现请求（`initialize`/`notifications/initialized`/`tools/list`）只能使用静态 `headers` 作为引导凭据（允许与 `credential-header` 同名，但该静态值只能用于发现）；每次 `tools/call` 前只能按服务端解析的 `ToolInvocationContext` 和平台工具名解析一次凭据，替换配置的 header 并保留其他静态 headers。不得按模型参数查找凭据、不得缓存凭据或跨用户复用；凭据缺失/为空/provider 返回空或抛异常时必须返回固定 `No delegated credential available`，**不发起 MCP 请求**、不回退静态 header 值、不把 provider 异常正文写入结果/日志，凭据不得进入日志、公共事件、错误文案或数据库。provider 必须线程安全；写工具仍必须先经过审批，凭据只在审批通过后的调用中解析；远端仍须资源级授权。不能把该 SPI 描述为完整 OAuth 授权/刷新/撤销流程。
- 共享连接器 token 不是用户授权。provider 作用域只是第一层；对外工具必须依赖上游资源级权限，不能把共享 token 当成每用户身份。
- 会话历史只从同一 session、当前 run 创建前已成功的 run 取用户输入和最终回复，必须经过 `ConversationHistoryPolicy` 的 run/字符预算；不要把 AgentScope Agent 实例或状态跨 run 复用，也不要把失败/取消/并发后续 run 或工具原始结果混进历史。
- 模型用量只记录 provider 报告的数值和调用标识，不得把 prompt、回复、工具参数/结果或原始 SDK 对象写进 `model.usage`。预算在每次用量事件写入后累计；超限用固定 `"Run token budget exceeded"` 错误失败并保留已记录事件，但不要把它当调用前预估或用户授权。
- 数据库结构变更只能追加 `db/migration/V<n>__*.sql` 并在 `JdbcSchemaMigrator` 登记，绝不修改/重排已发布迁移；新迁移同时验证全新库与最近旧 schema 的升级。不要再恢复 `schema.sql` 或 `spring.sql.init` 并行建表，不要绕过迁移锁改 schema 版本。
- 写工具只能经 `WriteToolProvider` 进入 run，任何执行前都必须通过 `ToolApprovalGate` 返回 APPROVED；拒绝/过期/取消/审批不可用都不得调用写工具。不要把审批参数或批准细节写进公共事件；审批查询/决定只对 run owner 或同 tenant/workspace/agent 且带服务端签名 `approver` 角色的主体（角色来自 admin 签发的 token，不能来自请求体/模型参数）。`require-independent-approver=true` 时 owner 即使带 `approver` 也不得自批（403）；无角色或跨作用域统一 404。四眼只表示发起人 ≠ 批准人，不是双人多级审批。
- 角色声明（v0.15 起 `approver` 有审批语义，v0.18 起 `auditor` 有审计语义，其他角色可用于 HTTP 工具 `allowed-roles`）只能由宿主后端的 embed token 签发 API 写入；最多 16 个、按固定字符集校验并去重排序，新 token 用 `v3` payload 携带，旧 v1/v2 token 解析为空角色。不要把角色当作完整连接器级 RBAC，也不要放宽既有资源归属检查。
- 跨 run 待审批队列（v0.16）只对带 `approver` 角色的主体开放，必须按 token 的 tenant/workspace/agent 过滤，只返回其他用户、RUNNING run 的 PENDING 审批（排除自己的 run），limit 默认 50、范围 1–200；队列只读，决定仍走既有 `ApprovalAccessPolicy` 和条件状态迁移，不得向无角色/跨作用域主体返回 arguments。
- 待审批队列过滤与游标分页（v0.22）：`GET /v1/approvals/pending` 仍只对 `approver` 角色开放，作用域只来自 token；`toolName`、`externalUserId`（请求所属用户）过滤和 `cursor` 只收窄同一队列，不得放宽排除自己的 run、只含 RUNNING run 的 PENDING 审批或作用域。limit 仍默认 50、范围 1–200；必须按 `(created_at, approval_id)` 升序与 keyset 条件翻页，不能用 offset。响应体仍是兼容的 `ToolApprovalView[]`（approver 才能看到 arguments），还有更多待办时只把游标放 `X-AgentX-Approval-Next-Cursor` 响应头，末页不得出现；CORS 只额外暴露这个头。非法游标、空或超长过滤值、越界 limit 返回 400。
- 连接器角色门（v0.17）：`allowed-roles` 只能与 run 创建时从签名 token 捕获并持久化到 `agentx_run.roles_json` 的角色快照做交集判断；必须同时通过既有 tenant/workspace/agent/user scope，空 `allowed-roles` 表示不增加限制。角色不得来自请求体、模型参数或 session context；不得因 token 过期在 run 中途改角色；旧 run 空角色必须失败关闭。`RuntimeRequest.roles` 是内部字段，不进入公共响应、事件或日志；V5 迁移只能追加，不要修改旧迁移。
- 连接器工具调用审计（v0.18）`GET /v1/audit/tool-calls` 只对带 `auditor` 角色的主体开放，作用域只来自 token 的 tenant/workspace/agent，只返回持久化 `tool.call.started/completed/failed` 元数据（runId、externalUserId、toolCallId、toolName、eventType、sequence、occurredAt），limit 默认 100、范围 1–500，按时间最新在前；不得返回 arguments、结果、error、模型文本或审批细节，不得绕过角色/作用域，也不得用该接口做导出或越权读取 run/events；v0.21 的导出使用独立 `/v1/audit/tool-calls/export` 路径且仍只限同一视图字段。
- 审计查询过滤与游标分页（v0.20）：`GET /v1/audit/tool-calls` 仍只对 `auditor` 角色开放，tenant/workspace/agent 作用域只来自签名 token；`runId`、`externalUserId`、`toolName`、`eventType`、`from`/`to` 只能在该作用域内进一步收窄，不能越权或改变 owner 范围。`eventType` 只允许三个工具生命周期事件；`from` 含、`to` 不含（按事件持久化的毫秒时间比较）；`limit` 默认 100、范围 1–500；空/超长过滤值、`from > to`、非法时间或非法游标返回 400。响应体仍是旧客户端兼容的 `ToolCallAuditView[]`，下一页游标只放在 `X-AgentX-Audit-Next-Cursor` 响应头（无更多结果时不得出现）；CORS 仅额外暴露该响应头。游标只是上一页最后一条的 `(occurredAt, sequence, runId)` keyset 排序位置，不是授权凭证，不能替代 scope 过滤；必须用 `occurred_at DESC, sequence DESC, run_id DESC` 的稳定全序与 keyset 条件翻页，不能用 offset 或让客户端自选排序。审计视图字段不得增加参数、结果、error、模型文本或额外 PII。
- 审计元数据导出（v0.21）：`GET /v1/audit/tool-calls/export` 只对 `auditor` 角色开放，沿用列表的 token 作用域与全部过滤/游标校验；只能导出列表已有的 7 个元数据字段，绝不输出参数、结果、error、模型文本或审批细节，不得绕过角色/作用域。`format` 只允许 `csv`（默认）或 `jsonl`；`maxRows` 默认 1000、范围 1–5000，`limit` 对导出无效；还有更多行时沿用 `X-AgentX-Audit-Next-Cursor` 响应头与 `cursor` 参数继续，不新增要暴露的响应头。导出响应必须是附件（`Content-Disposition`）、`Cache-Control: no-store`、`X-Content-Type-Options: nosniff`；CSV 必须中和电子表格公式触发值（`=`/`+`/`-`/`@` 及前导 tab/CR/LF）并对逗号、引号、换行做 RFC 4180 转义，JSONL 每行必须是等价的公共视图；不得为导出新增后台任务、文件存储或更宽的数据视图。
- 工具调用审计聚合（v0.28）：`GET /v1/audit/tool-calls/summary` 只对带 `auditor` 角色的主体开放，作用域只来自 token 的 tenant/workspace/agent，并沿用列表的 `runId`/`externalUserId`/`toolName`/`eventType`/`from`/`to` 校验与收窄；`from`/`to` 必填（允许相等表示空窗口），`from` 含、`to` 不含（按持久化毫秒时间），窗口不得超过 31 天，缺失/超限/非法返回 400。只统计三个工具生命周期事件，只返回 `totalEvents`/`startedEvents`/`completedEvents`/`failedEvents` 和按 `totalEvents` 降序、`toolName` 升序的 `tools[]` 计数；工具名缺失或空白归入 `unknown-tool`。不得返回事件行、`runId`/`toolCallId`、参数、结果、错误或模型文本，不新增事件、表、迁移、响应头或分页；必须统计窗口内全部匹配事件，不能截断、抽样或放宽作用域。
- 审批等待释放 worker 槽位（v0.29）：`ToolApprovalWaitListener` 只是审批轮询的观察者，必须恰好一次 start/end 配对（含拒绝、过期、取消、线程中断、异常路径），其异常不得改变审批决定/状态机，不写库、不产生事件、不携带参数或结果；不得用它跳过 `ToolApprovalGate`。`WorkerSlots` 只对当前 worker 已注册的 run 生效，等待开始归还其 permit（每个 permit 只释放一次），等待结束在最后一个等待者归零时重新 acquire 成功后才继续；等待 run 必须保留在心跳/续租集合中且保持 `RUNNING`。`agentx.worker.max-active-runs`（默认 0=2×concurrency，显式值必须 ≥ concurrency）同时限制执行中与等待中的 run 数；已释放 permit 的 run 结束或被取消时不得重复释放。没有持久化挂起/恢复：不得新增 waiting 状态、跨重启自动恢复、重放写工具，或取消审批后重试写操作。
- 运行限流与 token 配额（v0.30）：只能按服务端解析的 tenant/workspace/agent/externalUserId 主体计数，不得信任请求体、模型参数或客户端提供的配额 key；`agentx.limits.run-starts.max`/`window-seconds` 与 `agentx.limits.tokens.max`/`window-hours` 是全局配置，0=关闭，窗口按 Unix epoch 毫秒对齐的固定窗口（不是滑动窗口）。run 起始先校验 message/session 归属，再对已存在同 session `Idempotency-Key` 的重放直接返回已有 run（不消耗额度），随后检查 token 配额（`>= max` 用 429 `Run token quota exceeded` 拒绝），通过后才原子消耗一次 run-start 计数（满则 429 `Run rate limit exceeded`）；拒绝时不得创建 run，也不得在文案中暴露内部计数/配置。配额只通过新表 `agentx_quota_window`（schema V6）的 JDBC 条件 UPDATE/INSERT 跨实例原子累加，不能只放在进程内存或单实例。每次 `model.usage` 事件写入后必须把该调用的 `totalTokens` 加到该 run 所属主体的当前 token 窗口；累计严格大于 max 时当前 run 以固定 `Run token quota exceeded` 失败，但保留已记录的 usage 事件和部分回复（顺序与单 run token budget 相同）。只使用 provider 报告的 token 数，不得把 prompt/参数/结果写进配额表；配额是事后用量控制，不是调用前预估或成本/价格系统。不要新增公共 API/事件字段（429 错误码除外）或放宽既有 scope 检查。
- CORS（v0.19）只允许 `agentx.cors.allowed-origins` 中的 http(s) 精确 origin（scheme+authority），默认空不启用；拒绝 `*`、子域通配符、路径、query、userinfo，启动时校验失败。仅映射 `/v1/**` 的 GET/POST/DELETE/OPTIONS，允许 Authorization、Content-Type、Idempotency-Key、Accept、Last-Event-ID；不得允许 `X-AgentX-Admin-Key` 或 credentials。CORS 不是授权，不能绕过 token/scope/审批检查；改动白名单需重启。v0.20 起响应头只额外暴露 `X-AgentX-Audit-Next-Cursor`，v0.22 增加 `X-AgentX-Approval-Next-Cursor`，不得用 `*` 暴露。
- 不要把审批通过当成写操作幂等或补偿；宿主工具仍须实现副作用幂等。取消/租约过期只取消 PENDING，任何已 APPROVED/已开始的写入都按可能发生处理，不可自动重试。
- 取消传播：运行中的 run 靠 `RunService.cancelSignal`（`takeUntilOther` + `cancelCheckInterval`）和 `AgentRuntime.interrupt` 取消上游 Flux 并中断工具线程；不要在 Controller 或 SSE 线程直接调用 runtime，也不要承诺外部已发出的写可回滚。工具包装必须保持可中断（`interruptibleCall` 的 `FutureTask.cancel(true)`），HTTP 连接器必须用可取消的 `sendAsync` 并在 `InterruptedException` 时取消 future。
- HTTP 写连接器幂等：`AgentScopeRuntime` 只在审批 APPROVED 后把 `approvalId` 作为 `ToolInvocation.idempotencyKey` 传给 `WriteTool`；`HttpWriteTool` 的幂等 header 值只能是安全字符集内的平台键或 SHA-256 fallback，不得把模型原始 `callId` 直接写入请求头。
- 按用户委派的连接器凭据只能经 `DelegatedCredentialProvider` 返回，并且只按服务端解析的 `ToolInvocationContext` 查找；不得用模型参数查凭据、不得在凭据缺失/为空/提供方异常时回退到共享 token 或继续联系上游。凭据值不得进入日志、事件、错误文案或持久化；HTTP 工具的 `credential-header` 必须是合法 header 名、不能与静态 `headers`/`idempotency-header` 重名；MCP 允许与静态 `headers` 同名，但该静态值只用于启动发现、`tools/call` 必须替换为委派凭据。provider 必须线程安全，平台不缓存凭据。写工具仍在审批通过后的 `invoke` 中解析凭据，provider 不能替代上游资源级授权。
- embed token 签名密钥轮换：新 token 必须由唯一 active key 签发并带 key id；`verification-keys` 只用于验证。未知 key id 直接拒绝，不得回退尝试整个 key ring；只有无 key id 的历史 `v1` token 才可尝试环内所有 key。key id 唯一、secret 至少 32 UTF-8 字节，secret 不得出现在 `toString`、日志或异常中；删除旧验证 key 即撤销旧 token，不做自动重跑或 token 撤销列表。
- 审批公开事件：只有 `approval.requested`（PENDING 创建）和 `approval.decided`（PENDING 实际迁出到 APPROVED/REJECTED/EXPIRED/CANCELLED，含 run 终结导致的 CANCELLED）可写公共事件，`data` 只允许 `approvalId`、`toolCallId`、`toolName`、`status` 四个字段，绝不写参数或 `decidedBy`。所有审批事件与状态迁移同事务写入，且 JDBC 审批存储必须先锁 `agentx_run` 行再更新审批行（保持 run → approval 加锁顺序，防死锁并串行化事件序号）。
- 参数保留期：脱敏只能作用于非 PENDING/非 APPROVED 的终态审批（`REJECTED/CANCELLED/EXPIRED/EXECUTED/FAILED`），只把 `arguments_json` 清空为 `{}`、保留审计行；不得自动删除或修改 PENDING/APPROVED 参数。

## 验证

```powershell
mvn test
mvn -pl agentx-core -am test
```

当前测试通过直接启动 Spring 应用和 JDK HttpClient 做端到端验证；这是为了避开本机 JUnit 6 launcher 缓存缺失，不改变生产代码。新增测试应优先覆盖多租户越权、状态迁移和失败恢复，而不仅是正常回复。

PostgreSQL 实库验收测试（`PostgresJdbcAcceptanceTest` / `PostgresServerApiAcceptanceTest`）默认在缺少 `AGENTX_PG_TEST_URL` 时跳过；提交涉及 JDBC、迁移或并发改动的代码前应运行 `./scripts/verify-postgres.ps1`（脚本默认启动一次性 Docker PostgreSQL 16 并在结束后清理；也可用 `-JdbcUrl` 指向已有实例）。若本机默认 `localRepository` 在仓库外不可写，可传 `-MavenRepoLocal <绝对路径>`。
