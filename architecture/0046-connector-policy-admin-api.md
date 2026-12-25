# ADR 0046：连接器访问策略只读快照与模拟 API

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0033](0033-connector-access-policy.md)

## 背景

v0.31 的连接器访问策略是启动时配置、只收窄的规则引擎。运维人员看不到当前生效规则，也无法在改配置前回答“某个 scope 是否会被收窄”。本增量只增加**管理员只读可见性与策略模拟**，不增加编辑、热加载或少量的复核入口。

## 决策

- 新增 `ConnectorAccessPolicyAdminController`（路径 `/v1/connectors/access-policy`），两个端点都必须带 `X-AgentX-Admin-Key` 并通过现有 `AdminKeyVerifier`；与 embed token 路径和 CORS 隔离，浏览器 CORS 不暴露 admin header。
- `GET /v1/connectors/access-policy`：仅当注入的 `ConnectorAccessPolicy` 是 `RuleBasedConnectorAccessPolicy`（平台默认）时返回 `ConnectorAccessPolicyView`：`defaultEffect` 与配置顺序的 `rules[]`；每条规则 `tool`（null=任意）、`access`（`any`/`read`/`write`）、`effect`（`allow`/`deny`）、`tenants`/`workspaces`/`agents`/`users`/`roles`（排序后的数组；空=不限制）。自定义实现不可快照时固定 `500 internal_error`，不尝试猜测。
- `POST /v1/connectors/access-policy/simulate`：`ConnectorAccessPolicySimulationRequest` 提供假设的 tool/access/scope/roles，服务端构造 `ConnectorToolAccess`（runId/sessionId 固定为 `policy-simulation`），只调用当前 `ConnectorAccessPolicy.decide` 并返回 `{allowed}`。字段非空≤128、access 只能 read/write、roles 可空；非法返回 400。
- 模拟输入来自 admin request body，**仅用于模拟**，绝不当成真实授权/scope/角色来源，也不改变运行状态。模拟不检查连接器 allowlist、token 作用域、角色门、写审批、策略以外的约束或上游资源级授权；响应不返回规则/原因/敏感信息。快照与策略真实执行读取同一个 `ConnectorAccessPolicy` bean。
- 不新增持久化、迁移、事件、规则编辑/热加载/删除 API、角色管理、策略模板或审计事件；不改变 v0.31 的 deny 优先、AND/OR、收窄与固定拒绝文案。`ConnectorAccessRule` 集合字段为空表示 any，与快照空数组意义一致。

## 测试

- `ConnectorAccessPolicyAdminControllerTest`：无/错误 admin key 返回 401；快照默认 deny、两条规则字段/排序集合/`tool:null`/`access`/`effect`；模拟 read 在 tenant-a+sales 返回 true，错租户/错角色/write/错工具返回 false；非法 access 400、无 key 401。
- 默认 `mvn test`：**275 个测试，271 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**275 个测试，275 通过 / 0 failures / 0 errors / 0 skipped**（`-HostPort 55443`，一次性容器已清理）。
