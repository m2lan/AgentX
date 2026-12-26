# AgentX Platform 版本记录

这里归档 v0.12–v0.119 已完成的里程碑。当前功能概览见 [README](README.md)，接口语义见 [API](architecture/API.md)，详细设计与边界见 [architecture](architecture/)。

## 运行与治理基础（v0.12–v0.22）

- **v0.12**：PostgreSQL 16 实库验收；取消传播与工具/HTTP 中断；HTTP 写连接器和幂等请求头；审批 `requested`/`decided` 公共事件与参数保留期脱敏。
- **v0.13**：按用户委派连接器凭据 SPI；凭据缺失或提供方异常时安全失败，不回退共享 token。
- **v0.14**：embed token 签名密钥轮换，使用 key id；旧密钥只用于验证，兼容旧的无 key id token。
- **v0.15**：宿主签发 `approver` 角色，支持可选四眼审批；run owner 不可自批。
- **v0.16**：`approver` 的跨 run 待审批队列，按作用域过滤并排除自己的 run。
- **v0.17**：run 角色快照，以及 HTTP 连接器的 `allowed-roles` 角色门。
- **v0.18**：`auditor` 的工具调用审计接口，只返回生命周期元数据。
- **v0.19**：浏览器 CORS 精确 origin 白名单，不开放管理员密钥请求头。
- **v0.20**：审计查询过滤与 keyset 游标分页。
- **v0.21**：审计元数据 CSV/JSONL 有界导出，并中和 CSV 公式注入。
- **v0.22**：待审批队列过滤与 keyset 游标分页。

## 连接器、凭据与模型（v0.23–v0.41）

- **v0.23**：OpenAPI 3.0/3.1 只读 GET 操作的显式 allowlist 受控导入。
- **v0.24**：独立的 OpenAPI 写操作受控导入，沿用审批、角色快照、凭据委派和幂等边界。
- **v0.25**：受控 Streamable HTTP MCP 客户端，支持启动握手、分页 `tools/list`、JSON/SSE 响应和显式读写分类。
- **v0.26**：`POST /v1/approvals/batch-decide` 批量决定，1–50 项、逐项处理且非原子。
- **v0.27**：MCP 按用户委派凭据，使用 `credential-header` 和 `DelegatedCredentialProvider`。
- **v0.28**：工具调用审计聚合，时间窗最长 31 天，只返回计数。
- **v0.29**：等待审批的 run 释放 worker 执行槽位，结束后重新取得 permit；没有跨重启的持久化挂起。
- **v0.30**：按服务端主体的固定窗口 run-start 限流和 token 配额，跨实例持久计数。
- **v0.31**：连接器访问策略，只收窄工具可见性；deny 优先，列出和调用前都检查。
- **v0.32**：OAuth 2.0 client-credentials 连接器凭据，连接器级共享身份，支持缓存、刷新和管理员撤销。
- **v0.33**：公共 HTTP 验收脚本 `scripts/acceptance-smoke.ps1` 与验收运行手册。
- **v0.34**：基于管理员价格表的 `model.cost` 模型成本估算。
- **v0.35**：用官方 MCP TypeScript SDK 的本地回环对端完成 McpConnector 协议验收。
- **v0.36**：按主体、币种和固定窗口累计的成本配额。
- **v0.37**：OAuth client-credentials token 响应改为 64 KiB 有界流式读取。
- **v0.38**：按用户 OAuth 2.0 授权码 + PKCE(S256) 连接，加密存储 token，支持刷新与撤销。
- **v0.39**：两种 OAuth 模式的 `allowed-tools` 互斥；用户刷新锁改为固定 64 条带锁。
- **v0.40**：真实 AgentScope `qwen-plus` 在线模型 smoke 通过。
- **v0.41**：真实 `qwen-plus` 经 AgentScope 调用官方 MCP SDK 本地只读工具通过；本地回环对端，不是外部 MCP 验收。

## 交付、可观测性与数据库（v0.42–v0.56）

- **v0.42**：Docker PostgreSQL 16 实库全套验收通过。
- **v0.43**：新增 `GET /v1/limits/current`，查询当前认证主体的限流、token 和成本用量。
- **v0.44**：通过 `agentx.limits.overrides[]` 按主体维度覆盖配额上限，窗口不变。
- **v0.45**：可选的手动 SIEM webhook 投递，`auditor` 按既有过滤条件分页发送 JSONL 审计元数据。
- **v0.46**：管理员连接器策略快照与策略模拟接口；只读，模拟不执行工具，也不替代真实授权。
- **v0.47**：PostgreSQL 16 备份/恢复演练：`pg_dump`、`pg_restore` 后比对 schema 版本和全部 AgentX 表行数。
- **v0.48**：无依赖浏览器 embed SDK，支持带 Bearer 的 SSE、`after` 续传、终态轮询和类型声明。
- **v0.49**：Node 22 第二宿主无头验收，仅用 embed SDK 完成会话、run、SSE 和事件查询。
- **v0.50**：`<agentx-chat>` Web Component，含 Shadow DOM 聊天 UI、取消/新会话和公共事件。
- **v0.51**：管理员运维指标快照，仅返回聚合计数和用量数据。
- **v0.52**：iframe 嵌入页从 URL fragment 读取配置并清除 fragment，复用 `<agentx-chat>`。
- **v0.53**：可选 SIEM 自动调度，使用持久 cursor 和租约，至少一次投递，失败保留旧 cursor。
- **v0.54**：管理员 Prometheus 文本抓取端点，实时读取同一运维快照，不内置历史时间序列。
- **v0.55**：多人审批门槛，按不同 `externalUserId` 记录批准票；达到门槛才批准，任一合格审批人拒绝即拒绝。
- **v0.56**：迁移资源 SHA-256 校验历史，使用 V11 表；校验和不匹配拒绝启动，缺失记录自动补齐，不包含 down migration。
- **v0.57**：嵌入 SDK 增加审批辅助方法：列审批、待办队列（`{items,nextCursor}`）、批准、拒绝与批量决定。
- **v0.58**：可选的 embed token 角色目录（`agentx.security.allowed-roles`）限制新签发 token 的角色，并提供 admin-key 只读 `GET /v1/admin/roles`。
- **v0.59**：`<agentx-chat>` 的 light/dark/auto 主题变量与 CSS parts，仍只用 `textContent` 渲染模型内容。
- **v0.60**：审批决定可选 `reason`（单条/批量），V12 存最终审批理由与多审批票理由，`ToolApprovalView.decisionReason` 只读返回。
- **v0.61**：嵌入 SDK 的 `approve`/`reject` 可传入可选 `{reason}`，批量项与 TypeScript 类型同步支持审批理由。
- **v0.62**：真实无头浏览器验收脚本（SDK 与 `<agentx-chat>`，Edge/Chrome）并修复浏览器 `fetch` 的非法 this 绑定。
- **v0.63**：真实无头浏览器加载 `agentx-frame.html` iframe，验证 fragment 清理、title、iframe 内聊天完成事件与回复。
- **v0.64**：新增只读审批投票历史接口，按既有审批可见性返回每票的审批人、时间和理由。
- **v0.65**：新增 admin-key 的 SIEM 游标/租约状态查询和无活跃租约时的手动游标清空重放接口。
- **v0.66**：新增 admin-key 的 `GET /v1/admin/metrics/alerts`，对失败 run、失败工具事件和待审批数量的可选阈值进行拉取式评估。
- **v0.67**：可选告警 webhook：admin-key 手动 `POST /v1/admin/metrics/alerts/deliver` 同步推送当前 `RuntimeAlertView`，无告警不联系外网。
- **v0.68**：admin key 手动轮换验证列表，`agentx.security.admin-verification-keys` 支持旧 key 继续通过 admin 接口鉴权。
- **v0.69**：可选定时告警 webhook 调度，按固定间隔重新评估并投递，失败后下一 tick 重试，无去重/历史。
- **v0.70**：admin-key 的模型成本汇总查询，按 `(modelName,currency)` 聚合有界时间窗内的 `model.cost` 事件，为账单对账提供只读数据。
- **v0.71**：供应商结算 CSV 对账脚本，比较成本汇总与 `modelName,currency,totalCost` 明细并返回对账通过/差异。
- **v0.72**：非空 embed token 角色目录同时校验 HTTP/OpenAPI/MCP 静态连接器 `allowed-roles`，不在目录内启动失败。
- **v0.73**：会话列表分页：按主体精确作用域的 `GET /v1/sessions`，keyset 游标响应头和 CORS exposed 头。
- **v0.74**：嵌入 SDK `listSessions` 辅助方法，封装会话列表与 `nextCursor`，同步类型定义和 Node 测试。
- **v0.75**：`<agentx-chat session-id>` 可选属性从已有会话续接，`newSession()` 清除并回到新建。
- **v0.76**：真实无头浏览器验收加入 `listSessions` 检查，验证返回创建会话与 CORS 暴露游标。
- **v0.77**：非空角色目录同时校验访问策略规则的 `roles`，目录外角色启动失败。
- **v0.78**：`<agentx-chat>` 增加 region/log/actions 语义、`aria-busy` 状态与 focus-visible outline，补 jsdom 断言。
- **v0.79**：真实无头浏览器验收加入 chat 基础可访问性语义与 aria-busy true→false 断言，输出 `a11ySemantics=true`。
- **v0.80**：`GET /v1/sessions/{sessionId}/runs` 会话运行列表，`(createdAt DESC, runId DESC)` keyset 分页与 `X-AgentX-Run-Next-Cursor`。
- **v0.81**：嵌入 SDK `listRuns(sessionId, {limit?,cursor?})`，封装运行列表与 Run cursor，同步类型定义和 Node 测试。
- **v0.82**：真实无头浏览器验收加入 `listRuns` 检查，断言返回刚创建的 run，输出 `runsListed=true`。
- **v0.83**：嵌入 SDK `listApprovalVotes(runId, approvalId)` 封装既有审批投票历史查询，同步类型与测试。
- **v0.84**：嵌入 SDK `getCurrentLimits()` 封装当前主体配额窗口查询，同步类型与 Node 测试。
- **v0.85**：嵌入 SDK 用户 OAuth 连接辅助（list/start/complete/revoke），复用既有公开 user-connections 路由。
- **v0.86**：嵌入 SDK 审计查询辅助 `listAuditToolCalls`/`summarizeAuditToolCalls`，复用 auditor 公开端点与 cursor header。
- **v0.87**：admin-key `POST /v1/admin/connectors/mcp/refresh` 手动重新发现 MCP 工具目录并原子替换快照，失败保留旧快照。
- **v0.88**：可选 MCP 工具目录定时刷新调度（daemon 固定延迟），失败保留旧快照并下一 tick 重试。
- **v0.89**：嵌入 SDK `exportAuditToolCalls` 以文本返回 CSV/JSONL 导出与 next cursor。
- **v0.90**：admin-key `GET /v1/admin/connectors/mcp/status` 只读查询 MCP 刷新状态/计数/最后失败类型。
- **v0.91**：admin-key `GET /v1/admin/limits` 只读查询基础配额窗口/币种与按主体覆盖配置（不含用量/身份）。
- **v0.92**：`<agentx-chat>` 消息输入在发送中支持 Escape 键盘取消并带 `aria-keyshortcuts`。
- **v0.93**：admin-key `GET /v1/admin/connectors/mcp/tools` 只读返回当前 MCP 工具目录的名称/分类（无描述/schema/结果）。
- **v0.94**：admin-key `GET /v1/admin/embed-keys` 只读返回嵌入 token 签名 key ring 的 public key ids（无 secret/token）。
- **v0.95**：嵌入 SDK `deliverAuditToolCalls` 封装既有 auditor SIEM 手动投递端点并解包 next cursor。
- **v0.96**：admin-key `GET /v1/admin/admin-keys` 只读返回 admin key 验证环接受总数与旧验证 key 数（仅计数）。
- **v0.97**：admin-key `GET /v1/admin/audit/siem/runtime` 只读查询 SIEM 调度器最近 tick 的时间/错误类型/行数/租约跳过状态。
- **v0.98**：同一当前服务构建分别用真实无头 Edge 与 Chrome 跑通浏览器 SDK/聊天组件/iframe smoke，记录两组 run ID。
- **v0.99**：新增双浏览器验收包装脚本，自动依次跑 Edge/Chrome、分文件记录日志并校验两次通过。
- **v0.100**：admin-key `GET /v1/admin/metrics/alerts/runtime` 只读查询告警 webhook 调度器最近 tick 的时间/失败类型/投递结果。
- **v0.101**：admin-key `GET /v1/admin/metrics/alerts/config` 只读查询告警阈值与 webhook 调度配置（不含 URL/token）。
- **v0.102**：admin-key `GET /v1/admin/connectors/mcp/schedule` 只读查询 MCP 刷新开关/间隔与 scheduler 是否注册。
- **v0.103**：iframe fragment 新增可选 `session-id`，组件首条消息直接复用该会话且不创建新会话；真实 Edge/Chrome iframe smoke 校验复用。
- **v0.104**：iframe fragment 新增可选 `theme`（`light|dark|auto`），透传到组件同名属性；真实 Edge/Chrome iframe smoke 验证暗色主题。
- **v0.105**：admin-key `GET /v1/admin/oauth/configuration` 只读列出共享 OAuth client 与用户授权 provider 的安全配置字段。
- **v0.106**：真实 Edge/Chrome 浏览器验收新增 CDP Accessibility 树断言，验证组件 region/log/status/textbox/buttons 可访问语义。
- **v0.107**：admin-key `GET /v1/admin/oauth/token-cache` 只读返回共享 OAuth client 的内存 token 缓存元数据（无 token/secret）。
- **v0.108**：admin-key `GET /v1/admin/health/database` 以只读 `SELECT 1` 探测数据库连通性，200/503 + `{reachable,checkedAt}`。
- **v0.109**：admin-key `GET /v1/admin/connectors/http/catalog` 只读列出 HTTP 连接器工具名及 OpenAPI 源 allowlist。
- **v0.110**：admin-key `GET /v1/admin/audit/siem/schedule` 只读查询 SIEM 调度开关/间隔/行数/超时与配置是否齐全。
- **v0.111**：admin-key `GET /v1/admin/oauth/user-connections/summary` 只读返回每 provider 的用户连接聚合计数（无主体/token）。
- **v0.112**：iframe 通过 `ResizeObserver` + `postMessage` 向父页面通知只含整数高度的 resize 消息；真实 Edge/Chrome smoke 验证。
- **v0.113**：新增 `attachAgentXFrame` host helper，复用 fragment 校验、应用 resize 高度并返回 cleanup。
- **v0.114**：真实 Edge/Chrome 浏览器验收改用 host helper，验证 resize 高度应用并忽略 foreign-origin 消息。
- **v0.115**：`attachAgentXFrame` 增加可选 `frameOrigin` 精确 origin 校验，支持跨 origin 托管 iframe 的 resize 消息。
- **v0.116**：为 iframe frame-config/host helper 新增 TypeScript `.d.mts` 声明，用临时 tsc strict 校验。
- **v0.117**：主 embed SDK 声明改名为 `agentx-embed.d.mts`，修复 NodeNext 下 `TS7016` 声明解析。
- **v0.118**：新增 `agentx-chat.d.mts`，为 `<agentx-chat>` 元素/注册函数和全局标签映射提供 TypeScript 类型。
- **v0.119**：为 `<agentx-chat>` 的 run/error 等自定义事件新增类型化 detail 与监听重载。
