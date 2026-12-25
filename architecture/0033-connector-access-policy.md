# ADR 0033：连接器访问策略

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0006](0006-read-only-tools.md)、[ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)、[ADR 0025](0025-openapi-readonly-import.md)、[ADR 0027](0027-mcp-client.md)

## 背景

HTTP 只读/写、OpenAPI 导入和 MCP 连接器各自在 `toolsFor(RuntimeRequest)` 中按显式 `allowed-tenants` / `allowed-workspaces` / `allowed-agents` / `allowed-users` / `allowed-roles` 过滤，run 的角色又来自创建时的签名 token 快照。这已经保证“工具只对配置声明的范围可见”，但它是工具配置的一部分，不能在多个连接器之间集中表达“这个工具对所有访客都禁用，仅财务在 tenant-a 可用”“只允许 `read` 不允许 `write`”等管理策略；并且工具一旦交给 AgentScope，运行时并不知道调用方角色，无法在真正执行前再校验一次。

## 决策

### 1. 只收窄的规则模型

`agentx-core` 新增 `policy` 包：

- `ConnectorAccessPolicy` / `ConnectorAccessDecision`：宿主可实现的决策端口，`ALLOW`/`DENY`；提供 `allowAll()`。拒绝时给模型的固定文案是 `ConnectorAccessPolicy.DENIED_MESSAGE = "Tool access denied by policy"`。
- `ConnectorToolAccess`：一次检查的不可变输入，包含 `toolName`、`ToolAccessKind`（`READ`/`WRITE`）、tenant/workspace/agent/externalUserId、`roles`、`runId`、`sessionId`。可由 `RuntimeRequest` 或 `ToolInvocationContext` 构造成；所有值来自服务端，`roles` 来自 run 的签名 token 快照。
- `ConnectorAccessRule`：可选的精确 `toolName`（null = 任意）、可选 `access`（null = 任意）、`effect`、以及 tenant/workspace/agent/user/role 五个可选集合。维度之间 AND，集合内 OR；空集合 = 不限制；role 集合与调用的 roles 取非空交集。`toolName` 为空白、集合含空白/超长项、`effect` 为 null 会在构造时抛错。
- `RuleBasedConnectorAccessPolicy`：`defaultDecision` + 规则列表。评估时先看 deny：**任何命中的 DENY 都返回 DENY**；没有命中 DENY 时，命中 ALLOW 会允许（也可把 default-deny 打开成白名单）；否则返回 `defaultDecision`。规则顺序不影响结果，缺省（`allow`、无规则）保持 v0.30 的行为。

该策略**永远在连接器自己的 allowlist/scope/role 过滤之后**运行。因此 `ALLOW` 不能把连接器未授权的工具变可见；它只可能进一步收窄已经授权的结果。`default-effect: deny` 也只会把集合缩到配置的 allow 规则，不会绕过原有 `allowed-tenants` 等约束。

### 2. 两次检查与角色快照

- 包装器 `PolicyEnforcedReadOnlyToolProvider` / `PolicyEnforcedWriteToolProvider` 在 `toolsFor(RuntimeRequest)` 时过滤掉 `DENY` 的工具，只把 `ALLOW` 的工具（包一层调用前复检）交给运行时；模型因此看不到被策略拒绝的工具。
- 每次 `invoke(ToolInvocation)` 时再用同一个策略检查一次；输入由服务端生成的 `ToolInvocationContext` 构造，`toolName` 取已经验证的 `ToolDescriptor.name()`，`access` 取 wrapper 类型（READ/WRITE）。被拒绝时返回 `ToolResult.failure("Tool access denied by policy")`，**不调用 delegate**，不把命中的规则、内部计数或配置写进结果/日志。`WriteTool` 的审批门禁仍在外部，策略通过也不能跳过审批。
- 为了让执行前检查拿到同一份角色快照，`ToolInvocationContext` 增加末尾 `roles` 字段（不可变集合）。旧六参构造器仍存在并等价于空集合：用于角色条件的规则在旧上下文上会失败关闭。`AgentScopeRuntime` 创建 context 时传入 `RuntimeRequest.roles()`（即 `agentx_run.roles_json` 的快照，不来自模型参数/请求体）。此字段是内部结构，不进入公共 HTTP 响应或事件。
- `PolicyEnforcedReadOnlyToolProvider.enforce(delegate, policy)` / `PolicyEnforcedWriteToolProvider.enforce(...)` 在 `policy == null` 时原样返回 delegate；Spring 装配始终提供配置策略（默认 allowAll），因此普通部署没有行为变化。

### 3. 配置与启动装配

`ConnectorAccessPolicyProperties`（`@ConfigurationProperties(prefix = "agentx.connectors.access-policy")`）：

```yaml
agentx:
  connectors:
    access-policy:
      default-effect: allow     # allow（默认）| deny
      rules:
        - tool: create_refund   # 省略/空白 = 任意；精确匹配描述符名称
          access: write         # read | write | any（默认 any）
          effect: deny          # allow | deny（默认 deny）
          tenants: [tenant-a]
          workspaces: [workspace-1]
          agents: [agent-1]
          users: [alice]
          roles: [finance]
```

- `PlatformConfiguration` 注册 `@EnableConfigurationProperties(ConnectorAccessPolicyProperties.class)`，并用 `ConnectorAccessPolicy` Bean 在启动时调用 `toPolicy()`：非法 `default-effect`/`effect`（须 allow/deny）、非法 `access`（须 any/read/write）、空/超长的 scope 项、null rule 都会 `IllegalArgumentException` 启动失败。配置值不做 trim 以外的宽松解析，不把任意输入当成通配符。
- `AgentScopeRuntimeConfiguration.agentScopeAgentRuntime` 在 `combineTools`/`combineWriteTools` 后套上两个包装器，并把 `ConnectorAccessPolicy` 注入。`agentx.runtime=echo` 不使用工具，行为不变。
- 属性为空时默认策略允许所有已经授权的工具，向后兼容；策略由管理员通过启动配置设置，没有数据库表、迁移（schema 仍为 6）、管理 API、热加载或策略变更事件。新增的策略模型不新增公共 HTTP 字段、路由或事件。
- 规则名称采用描述符的精确名称（平台已对工具名做白名单/大小写唯一性校验）；不像连接器配置那样做大小写归一。策略不取代连接器层的 `allowed-*`/`allowed-roles`，也不新增 per-connector RBAC、OAuth scope 映射或动态策略管理。策略是静态的“只收窄”门，不是完整权限引擎。

## 非目标与限制

- 不实现策略 CRUD API、数据库持久化、版本化/灰度发布、热加载、策略审计事件、条件批准、审批/预算策略或角色目录管理；没有按连接器来源名或业务资源 ID 的规则维度。
- 不新增通配符、正则、优先级顺序、deny 后置等可配置求值语义；规则顺序不影响结果（DENY 优先），空集合表示任意，空规则集按 default 决策。
- 不把工具描述符/参数传给策略：只能按工具名、读写类型和服务端主体上下文判断；不支持基于工具参数或时间的动态条件。
- 策略只在 Spring 的 AgentScope 运行时装配中生效；直接使用 `HttpReadOnlyToolProvider` 等连接器类（不经过包装器）的行为不变，连接器自身 allowlist 仍是它们的约束。宿主可以自行用 core 包装器组合。
- 不改变 `ToolApprovalGate`、审批、审计、配额、资源归属校验；策略拒绝不会创建审批记录（列工具时已过滤）或调用底层工具。
- 未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）；v0.31 没有数据库改动，schema 版本仍为 6。

## 验证

- `RuleBasedConnectorAccessPolicyTest`（3 个）：DENY 优先级/默认决策/默认拒绝白名单；所有维度 AND、空集合任意、角色交集、作用域维度不匹配；非法规则/策略构造失败。
- `PolicyEnforcedToolProviderTest`（3 个）：只读与写 provider 的列工具过滤、描述符保持、invoke 前用带角色 context 复检并拒绝时不调用 delegate；`null` 策略保持委托行为。
- `ConnectorAccessPolicyPropertiesTest`（3 个）：用 Spring Binder 绑定规则并验证各维度、默认空配置保持 allow、非法 effect/access/scope 失败。
- `AgentScopeRuntimeToolTest` 增加 1 个：运行请求的角色快照出现在工具收到的 `ToolInvocationContext.roles()` 中。
- 全量 `mvn test`：**239 个测试，235 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收用例被跳过）；基线 v0.30 为 229 个测试。没有数据库迁移，schema 版本保持 6。
