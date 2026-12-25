# ADR 0029：MCP 按用户委派凭据

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0015](0015-delegated-connector-credentials.md)、[ADR 0027](0027-mcp-client.md)

## 背景

v0.25 的受控 MCP 客户端只用管理员配置的静态 `headers` 联系服务器。静态 header 是共享连接器身份，不是每个用户的身份；对同为 `sales` 角色的不同用户，远端系统无法知道是谁在调用。HTTP 连接器在 v0.13 已有 `DelegatedCredentialProvider` SPI：宿主按服务端解析的 `ToolInvocationContext` 和平台工具名返回当次短时凭据，平台不缓存、不落库，缺失时安全失败且不回退共享 token。MCP 连接器应复用同一端口，同时保留启动时静态 `tools/list` 发现流程。

## 决策

### 1. 配置与启动要求

`agentx.connectors.mcp.servers[]` 增加可选配置 `credential-header`：

```yaml
agentx:
  connectors:
    mcp:
      enabled: true
      servers:
        - name: crm
          url: https://mcp.internal.example.com/mcp
          headers:
            Authorization: "Bearer ${CRM_MCP_BOOTSTRAP_TOKEN}"  # 发现用引导凭据
          credential-header: Authorization                      # 每次 tools/call 替换
          allowed-tools: [lookup_customer, create_note]
          read-only-tools: [lookup_customer]
          allowed-tenants: [tenant-a]
```

- `credential-header` 必须是合法 header 名，不能是 `Content-Type`、`Accept`、`Mcp-Session-Id`、`MCP-Protocol-Version`、`Host` 等保留的传输头，不能为空白。
- 配置了 `credential-header` 的服务器必须有一个宿主提供的 `DelegatedCredentialProvider` Bean；缺失时在发起任何网络请求前启动失败。没有该配置时行为与 v0.25 完全一致，只发送静态 header（共享凭据，仍是管理员责任）。
- 与 HTTP 连接器不同，MCP 的 `credential-header` 可以和静态 `headers` 同名。静态值在启动发现阶段是引导凭据；配置同名同值不会影响 `tools/call` 的行为，因为工具调用会替换该 header。其他静态 header 在发现和调用阶段都发送。

### 2. 启动发现与每次调用的严格分离

- 发现请求（`initialize`、`notifications/initialized`、分页 `tools/list`）没有已认证的用户 run 上下文，因此仍原样使用静态 `headers` 联系配置的 endpoint。v0.27 不做按用户的工具目录：`allowed-tools`/`read-only-tools` 仍是管理员静态白名单。
- 每次 `tools/call` 前，连接器接收的是 `RuntimeRequest` 过滤后的工具对象；工具对象持有由服务端解析的 `ToolInvocationContext`（沿用于该 run 的 `ToolInvocation`）和平台工具名。连接器调用 `DelegatedCredentialProvider.credentialFor(context, toolName)` **一次**；只用该返回值设置 `credential-header`，并跳过静态 `headers` 中同名项。其他静态 header 保留。模型参数（arguments）、模型文本、审批参数都不参与凭据查找。
- 读工具和写工具走同一解析路径；写工具只会在 `ToolApprovalGate` 返回 APPROVED 之后才执行 `McpWriteTool.invoke`，因此凭据不会在审批前解析或发送，审批人/模型仍看不到凭据。`approvalId` 仍作为 `tools/call.params._meta["agentx/idempotencyKey"]` 发送，与本决策独立。
- 每次调用重新查找，不缓存凭据，不跨工具/用户/run 复用。宿主 provider 必须线程安全；它仍以 tenant/workspace/externalUserId/agent/run/session/工具名做自己的授权与查找，平台不把它当成资源级授权。
- 凭据缺失、provider 返回 `Optional.empty()`、provider 抛出异常、返回值不是合法的 header 安全值（复用 `DelegatedCredential` 的非空、长度、可见 ASCII 校验）时，工具返回固定的 `No delegated credential available`，**不发起该次 MCP 请求**，不回退同名静态 header，不记录 provider 异常消息或凭据值；日志最多记录 server 名、工具名与异常类名。
- 低层 `McpClient.callTool` 也执行同样的安全失败：服务器配置了 `credential-header` 时，如果调用未带合法委派凭据，就直接返回 `No delegated credential available`，不会使用静态 header 作为工具调用回退。`initialize`/`tools/list` 仍使用静态 header。

### 3. 边界与实现

- `agentx-connector-mcp`：`McpServerConfig` 新增末尾字段 `credentialHeader`，保留旧的 13 参数兼容构造器；`McpConnector` 增加接收 `DelegatedCredentialProvider` 的构造器，要求配置声明 credential-header 时 provider 非空，并把 provider、工具名与“是否要求凭据”传给读/写工具包装；`McpClient` 增加带凭据的 `callTool` 重载，构建请求时跳过同名静态 header 并写入委派值。
- `agentx-server`：`McpConnectorProperties.Server` 绑定 `credential-header`；`McpConnectorConfiguration.mcpConnector` 注入可选的 `DelegatedCredentialProvider` Bean（与 HTTP 连接器相同），配置层只在 server 配置绑定并传参，不写业务授权逻辑。
- 没有新表、列、迁移、HTTP 路由、公共响应字段或事件；schema 版本仍为 5。凭据解析只在工具 `invoke` 路径发生，不写入事件/数据库/日志。没有实现 OAuth 授权码、刷新、撤销、令牌缓存或密钥管理；宿主仍负责提供短时凭据并让远端按资源授权。

## 非目标与限制

- 不实现 OAuth 授权码/刷新/撤销、MCP 服务器 session 级 token 交换、自动发现 per-user 工具或动态改变 header 名；发现阶段只用静态引导 header，且模型不能选择 URL/header。
- 不缓存、代理或持久化凭据；provider 异常不向调用方泄露细节。若 `credential-header` 配置缺失，仍只有共享静态 header，不能把共享 token 当作每用户身份。
- 没有 JDBC/迁移改动，未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）；没有真实 MCP 服务器在线验收，测试使用 loopback fake server。

## 验证

- 新增 `McpDelegatedCredentialTest`（3 个）：
  - `delegatedCredentialReplacesStaticHeaderForCallsOnly`：发现请求（initialize/initialized/tools/list）发送静态 bootstrap `Authorization`；读工具调用按上下文解析 alice 凭据并替换为 delegated header；写工具调用按 bob 上下文替换，idempotency `_meta` 保持不变；其余静态 header 不被删除；provider 收到正确的 tenant/workspace/user/toolName 上下文。
  - `missingOrFailingCredentialFailsBeforeUpstreamContactWithoutLeaking`：provider 返回空或抛异常时工具均以固定 `No delegated credential available` 失败，请求数不增加、不回退静态值、不泄露异常文本；直接调用 `McpClient.callTool` 同样拒绝使用静态 header。
  - `credentialHeaderRequiresProviderAndValidHeaderName`：没有 provider 时在联系服务器前失败；有 provider 可正常发现；非法/保留/空白 `credential-header` 被配置拒绝。
- `McpConnectorConfigurationTest` 增加 1 个（现 4 个）：绑定 `credential-header`，缺 `DelegatedCredentialProvider` 时失败，提供 provider 后可构建并暴露预期工具。
- 全量 `mvn test`：**210 个测试，206 通过 / 0 failures / 0 errors / 4 skipped**；无数据库迁移，schema 版本保持 5。
