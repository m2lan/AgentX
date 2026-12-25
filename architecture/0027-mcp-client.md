# ADR 0027：受控 MCP 客户端（Streamable HTTP）

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0006](0006-read-only-tools.md)、[ADR 0007](0007-http-read-only-connector.md)、[ADR 0011](0011-write-tool-approvals.md)、[ADR 0013](0013-http-write-connectors-and-idempotency.md)、[ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)、[ADR 0026](0026-openapi-write-import.md)

## 背景

v0.23/v0.24 已覆盖本地 OpenAPI 文档的只读与写操作受控导入，但平台仍不能调用外部 MCP（Model Context Protocol）服务器。MCP 的 `tools/list` 会返回带 `annotations.readOnlyHint` 的任意工具，若直接信任这些提示或把全部工具注册给模型，就绕过了平台“写操作必须审批”的边界；若让模型选择 server、URL 或 header，也会把连接器配置变成可被提示注入操控的入口。

本决策增加一个最小但可运营的 Streamable HTTP MCP 客户端：服务器、凭据、允许工具和只读分类都由管理员显式配置，结果映射到既有的 `ReadOnlyTool` / `WriteTool` 端口，不引入第二套授权或执行通道。

## 决策

### 1. 独立配置与显式工具白名单

在 `agentx.connectors.mcp` 下配置服务器；`enabled=true` 时至少需要一个 `servers` 条目：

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
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

- `url` 必须是具体的绝对 http(s) URL，拒绝 userinfo、query、fragment；请求不跟随重定向。静态 `headers` 的 header 名和值按单行规则校验，禁止覆盖 `Content-Type`、`Accept`、`Mcp-Session-Id`、`MCP-Protocol-Version` 等传输使用的头。
- `allowed-tools` 必填且非空，每个名字必须符合平台 `ToolDescriptor` 的名字规则（`^[a-zA-Z][a-zA-Z0-9_-]{0,63}$`），且必须真实出现在服务器的 `tools/list` 中，否则启动失败。未列出的工具（即便带 `readOnlyHint: true`）完全不注册。
- `read-only-tools` 必须是 `allowed-tools` 的子集。**只有**它明确列出的工具才注册为 `ReadOnlyTool`；其余 `allowed-tools` 一律注册为 `WriteTool`。服务器返回的 `annotations.readOnlyHint`、`title`、`description` 等不能改变分类。
- `allowed-tenants` 必填；`allowed-workspaces`/`agents`/`users`/`roles` 为空不额外限制，非空则继续收窄。工具名与手写 `tools`/`write-tools`、只读/写 OpenAPI 导入和其他 MCP 服务器不区分大小写唯一，重名启动失败；MCP 配置在连接前还会与 HTTP 连接器已配置的名字比较。
- 连接和发现是启动时动作：`enabled=true` 时创建 `McpConnector` bean 即连接并读取清单；服务器不可达、协议错误、缺少允许工具、重名或响应超限都会阻止启动。没有模型可触发的动态刷新。

### 2. Streamable HTTP 协议子集

- 客户端向唯一配置的 endpoint POST JSON-RPC 2.0 消息，使用 `Content-Type: application/json` 和 `Accept: application/json, text/event-stream`，不跟随重定向。
- 启动时发送 `initialize`：`protocolVersion` 为 `2025-06-18`，`capabilities` 为空对象（客户端不开启 sampling/roots/elicitation），`clientInfo` 为 `agentx-platform` / `0.25.0`。接受服务器返回的 `2025-06-18` 或 `2025-03-26`（Streamable HTTP 版本）；其它版本启动失败。
- 保存 `initialize` 响应头中的 `Mcp-Session-Id`（限制可见 ASCII、最长 256 字符）并在后续请求发送；之后发送 `notifications/initialized`。`initialize` 之后的请求都带 `MCP-Protocol-Version`。
- `tools/list` 支持 `nextCursor` 分页：最多 100 页，cursor 最长 1024 字符、重复 cursor 失败。每个 `tools` 条目必须有非空 name、对象型 `inputSchema` 和合法形状；重复 name 失败。只对白名单工具检查 `inputSchema.type == object` 及平台 tool-name 规则；inputSchema 作为模型可见 JSON Schema 原样传递，参数最终由 MCP 服务器校验。
- `tools/call` 的参数是 `{name, arguments}`；MCP 结果由 `content` 的 `type: text` 块按换行拼接，无文本块时回退 `structuredContent` 的 JSON 序列化。`isError: true`、JSON-RPC `error`、非 2xx、协议/解析/网络/超时错误都映射为固定的安全失败文案（`MCP tool call failed` 或 `Tool request was interrupted`），不回传服务器 error message、响应正文、参数或结果。图片/音频/资源块不转成模型可见内容，若最终没有 text/structuredContent 则失败。
- 响应既可是 `application/json`，也可是 `text/event-stream`。SSE 按事件解析 `data:`（多行拼接），只接受 id 匹配当前请求的 JSON-RPC 响应；同流中的通知被忽略。JSON-RPC 通知（无 id）只检查 HTTP 2xx，不解析响应体。响应字节上限由 `max-response-bytes` 控制（范围 1–200000），请求/连接有独立超时。
- 客户端只在启动读取一次工具快照；不处理 `notifications/tools/list_changed`、进度通知或服务器发起的请求。

### 3. 授权、审批与幂等边界

- 工具和 HTTP 连接器一样经 `ReadOnlyToolProvider` / `WriteToolProvider` 按 run 的 tenant/workspace/agent/user 与角色快照过滤。MCP 服务器返回的任何注解都不是授权。
- 只读工具唯一来源是管理员 `read-only-tools`。其余允许工具通过 `WriteToolProvider` 进入 run，必须先经 `ToolApprovalGate` 返回 APPROVED 才会调用 MCP `tools/call`；拒绝、过期、取消、租约失效不会触达 MCP。没有任何跳过审批的开关。
- 静态 `headers` 是共享连接器身份，不是用户授权；MCP 服务器仍必须按远端业务资源执行授权。v0.25 不接入 `DelegatedCredentialProvider` 或 OAuth，也没有每用户 MCP 凭据缓存/刷新/撤销。凭据值和 header 值不进入日志、事件、错误或持久化。
- MCP 没有标准幂等字段。审批通过后，平台用 MCP 预留扩展字段传 `params._meta["agentx/idempotencyKey"] = approvalId`；服务器可以选择据此去重，但平台不保证上游实现幂等、不自动重试、不提供补偿或 exactly-once。不把模型原始 `callId` 当幂等键。
- 没有新表、迁移、公共 HTTP 路由、事件字段或响应字段；工具审计仍是既有 `tool.call.*` 元数据路径，schema 版本保持 5。

### 4. 分层与实现

- 新增 `agentx-connector-mcp` 模块，只依赖 `agentx-core`、SLF4J、Jackson 和 JDK `HttpClient`，不依赖 Spring/AgentScope。`McpServerConfig` 是不可变配置；`McpClient` 负责 JSON-RPC/Streamable HTTP、会话头、SSE 解析、大小/超时与安全错误映射；`McpToolInfo` 是工具清单值对象；`McpConnector` 负责启动发现、白名单分类、全局名字检查和两个 provider。
- `agentx-server` 新增 `McpConnectorProperties`（`agentx.connectors.mcp` 绑定）与 `McpConnectorConfiguration`：`mcpConnector` bean 在启动时完成发现，另外暴露 `ReadOnlyToolProvider` / `WriteToolProvider` bean，由既有 `AgentScopeRuntimeConfiguration.combineTools/combineWriteTools` 与 HTTP provider 合并。`McpServerConfig`、`McpClient` 和 `McpConnector` 的构造与调用都在连接器模块内完成，HTTP 名字冲突检查在 server 层完成。
- `HttpConnectorProperties` 不需要修改；跨连接器重名检查由 server 的 `McpConnectorConfiguration` 收集手写/导入 HTTP 名称后传入 `McpConnector`。

## 非目标与限制

- 只实现 Streamable HTTP（含 JSON 与 SSE 响应）。不支持 stdio、旧版 HTTP+SSE 独立传输、WebSocket、MCP resources/prompts、sampling/roots/elicitation、progress/cancellation 通知、服务器发起请求或任务（experimental tasks）。
- 没有 OAuth 授权流程、按用户委派 MCP 凭据、凭据刷新或撤销；没有服务器或工具的动态添加/刷新；没有自动重连和 session 失效后的重新握手，调用失败后由运维重启或后续版本处理。
- 不信任 `readOnlyHint` 是刻意设计：管理员必须把真正无副作用的工具写进 `read-only-tools`，否则每次调用都需要审批。上游仍须做资源级授权；共享静态 token 可能暴露跨用户数据。
- 不提供真实 MCP 服务器的在线验收；测试使用进程内 loopback fake server 覆盖协议与失败路径，本机没有可用 MCP 业务服务器/凭据。没有 JDBC 改动，未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）。

## 验证

- 新增 `agentx-connector-mcp` 的 10 个测试：
  - `McpServerConfigTest`（3）：合法配置与 `toString` 不回显 header；拒绝非 http(s)/userinfo/query、保留传输头、CRLF header、非法工具名、非子集的 read-only、缺 tenant、非正超时和越界响应上限。
  - `McpClientTest`（4）：完整初始化/通知/分页 `tools/list`、请求头与 session/protocol 传递、`application/json` 与带通知的 `text/event-stream` 响应；tools/call 参数、text 拼接、structuredContent 回退、`isError`/JSON-RPC 错误/空内容的安全映射与 idempotency `_meta`；不支持的协议版本、HTTP 500 不回传正文、302 不跟随；重复工具名与重复游标失败。
  - `McpConnectorTest`（3）：只暴露白名单工具且忽略服务器 `readOnlyHint`、按 tenant/role 过滤、读/写 provider 分离、调用透传与 toolName 校验；缺失允许工具/非法分类失败；跨 MCP 和保留 HTTP 名称重名失败（且在网络前失败）。
- `agentx-server` 的 `McpConnectorConfigurationTest`（3）：`agentx.connectors.mcp` 绑定后通过 Spring 上下文注册 connector 与两个 provider bean，只暴露允许工具并按 tenant/role 过滤；手写 HTTP 工具名与 MCP 白名单跨连接器重名时在联系 MCP 前失败；空 servers / 缺 tenant 的 server 配置 fail-fast。
- 全量 `mvn test`：**204 个测试，200 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收因未设置 `AGENTX_PG_TEST_URL` 跳过）；无数据库迁移，schema 版本保持 5。
