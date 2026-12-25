# 验收运行手册与当前状态（v0.33）

- 日期：2026-12-25
- 范围：真实 AgentScope 模型、真实 MCP 服务器、真实业务系统连接器的在线验收；以及可重复的本地自动化基线。
- 结论：**本地自动化与回环 HTTP smoke 已跑通；真实外部验收未完成，阻塞原因见下表。** 本文件记录如何解除阻塞并复跑，不把 Echo 或回环 fake 描述为真实模型/真实业务系统。

## 当前状态

| 验收项 | 状态 | 证据/阻塞 |
|---|---|---|
| 全量本地测试 | 通过 | `mvn test`：246 run / 242 pass / 0 fail / 0 error / 4 skipped；4 skipped 是 PostgreSQL 实库类 |
| PostgreSQL 16 实库验收 | 阻塞 | 本机 Docker 引擎不可用（`docker info` 连接 `dockerDesktopLinuxEngine` 失败）；未冒充通过 |
| Echo 本地 HTTP smoke | 通过 | 启动真实 Spring Boot 服务，`scripts/acceptance-smoke.ps1` 完整走 token→session→run→events |
| 真实 AgentScope 在线模型 | 阻塞 | 当前环境未设置 `DASHSCOPE_API_KEY`；没有发起任何付费模型调用 |
| 真实 MCP 服务器 | 阻塞 | 没有可用的 Streamable HTTP MCP 端点/凭据；仅回环测试服务器已覆盖协议路径 |
| 真实业务系统（HTTP/OpenAPI 连接器） | 阻塞 | 没有可用的业务系统 base URL、凭据和资源权限；仅回环 HTTP 测试服务器已覆盖 |

## 1. 本地自动化基线

```powershell
cd agentx-platform
mvn -s target\local-build-settings.xml test
```

也可以用 `./scripts/verify-postgres.ps1` 在一次性 Docker PostgreSQL 16 中重跑 JDBC/HTTP 实库验收；本机当前没有 Docker 引擎，所以本次未执行。不要通过修改断言、跳过新迁移或改回内存存储来“消除” skipped。

## 2. Echo HTTP smoke（已验证）

1. 启动一个真实的 Spring Boot 服务：

```powershell
$env:AGENTX_SIGNING_SECRET = "<至少 32 字节的随机值>"
$env:AGENTX_ADMIN_KEY = "<至少 24 字符的随机值>"
mvn -pl agentx-server -am package -DskipTests
java -jar agentx-server\target\agentx-server-0.34.0-SNAPSHOT.jar
```

2. 在另一个终端执行 smoke（管理密钥只走环境变量/参数，不写进脚本或日志）：

```powershell
$env:AGENTX_ACCEPTANCE_ADMIN_KEY = $env:AGENTX_ADMIN_KEY
./scripts/acceptance-smoke.ps1 -BaseUrl http://127.0.0.1:8080 `
  -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY -Message "acceptance smoke"
```

脚本通过公共 HTTP API 签发 embed token、创建会话、启动一次 run、轮询终态并打印事件类型计数；不打印 token、管理密钥、工具参数或工具结果。Echo 运行时应得到 `status=succeeded`，事件包含 `run.queued`、`run.started`、`message.delta`、`run.completed`。

## 3. 真实 AgentScope 模型在线验收（当前阻塞）

前置：由服务所有者提供的 `DASHSCOPE_API_KEY`（会产生真实费用；本仓库/本环境没有）。**不要**把密钥写入配置文件、命令历史或提交。

```powershell
$env:AGENTX_RUNTIME = "agentscope"
$env:DASHSCOPE_API_KEY = "<provider key>"
$env:AGENTX_AGENTSCOPE_MODEL = "qwen-plus"
$env:AGENTX_AGENTSCOPE_SYSTEM_PROMPT = "You are a helpful enterprise assistant. Be concise and accurate."
$env:AGENTX_AGENTSCOPE_MAX_ITERS = "4"
# 按 2 节方式启动服务后：
./scripts/acceptance-smoke.ps1 -BaseUrl http://127.0.0.1:8080 `
  -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY `
  -Message "Reply with exactly: agentx-ok" -ExpectedReply "agentx-ok" -TimeoutSeconds 180
```

通过标准：run `succeeded`、回复非空（或精确匹配预期）、事件中有真实 `message.delta` 和（如 provider 报告）`model.usage`；检查错误时只记录 `run.error` 的固定安全文案，不把模型原始事件写日志。失败时保留 runId 与事件序列，不要用 Echo 结果替代。

若模型调用工具：在请求配置中启用一个只读工具，提示模型调用它，并在脚本加 `-RequireToolEvents`；出现 `tool.call.started` / `completed`（或 `failed`）才表示工具链路真的经过模型。写工具还必须等待审批，`acceptance-smoke.ps1` 不自动批准。

## 4. 真实 MCP 服务器验收（当前阻塞）

前置：一个受控的 Streamable HTTP MCP 端点（无 userinfo/query/fragment）、管理员允许的工具清单和必要的静态 bootstrap `headers`/`credential-header` + 宿主 `DelegatedCredentialProvider`。

1. 参照 README「接入 MCP 服务器（v0.25）」配置 `agentx.connectors.mcp.enabled=true` 与 `servers[]`；`allowed-tools` 必须与真实服务器 `tools/list` 一致，`read-only-tools` 必须是子集。
2. 启动服务后，请求一个会驱动模型使用该工具的 prompt，运行：
   ```powershell
   ./scripts/acceptance-smoke.ps1 -AdminKey $env:AGENTX_ACCEPTANCE_ADMIN_KEY `
     -Message "<要求模型调用已允许 MCP 工具的提示>" -RequireToolEvents -TimeoutSeconds 180
   ```
3. 通过标准：启动握手/`tools/list` 成功（否则服务 fail-fast）、run 成功、存在工具生命周期事件；若工具是写分类，审批通过后才出现 `executed`，拒绝不得调用上游。任何 `isError`/JSON-RPC/协议错误只返回固定安全失败，不应显示上游正文。

当前没有真实端点/凭据，未执行；回环 `McpTestServer` 只证明协议实现路径，不能替代这一节。

## 5. 真实业务系统连接器验收（当前阻塞）

前置：真实 ERP/CRM 的只读 GET（HTTP 或 OpenAPI 只读导入）和独立写工具（`write-tools`/OpenAPI 写导入或 MCP 写）；最小权限的测试租户/用户凭据；确认上游已做资源级授权且写操作支持幂等键。

1. 先仅配置一个只读工具，运行 read smoke 并加 `-RequireToolEvents`；检查模型返回内容来自真实上游而非 Echo。
2. 再配置一个写工具与审批；发起会触发写工具的 prompt，通过 `GET /v1/runs/{runId}/approvals` 找到 PENDING 并显式批准/拒绝。通过标准：未批准前上游没有副作用；批准后上游收到约定字段与 `approvalId` 派生的幂等 header；拒绝/取消不调用；重复审批相同决定幂等、相反决定 409。
3. 记录上游业务单号/审计证据时不要复制真实客户数据到仓库或验收日志；只保留安全的结果摘要和 runId。

当前没有真实业务端点、凭据和可授权的测试资源，未执行。

## 解除阻塞后需要补的记录

- 使用的服务版本/提交、环境（区域、模型、MCP/业务系统版本）、日期、执行人。
- 每节的 runId、终态、事件类型摘要、审批/幂等结果、通过的脚本命令与退出码。
- 失败时的安全错误文案与定位信息，不包含密钥、token、请求参数、工具结果或业务敏感数据。
- 验收通过前不要更新 README 的“已在线验收”表述，也不要把本文件的阻塞项改写成通过。
