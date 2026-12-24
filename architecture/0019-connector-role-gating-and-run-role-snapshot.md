# ADR 0019：连接器工具角色门与 run 角色快照

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0007](0007-http-read-only-connector.md)、[ADR 0013](0013-http-write-connectors-and-idempotency.md)、[ADR 0017](0017-independent-approver-role-and-four-eyes.md)

## 背景

v0.15 的 embed token 已经有宿主签发的 `roles`，但只有 `approver` 参与审批授权。HTTP 连接器仍只按 `allowed-tenants/workspaces/agents/users` 过滤，无法表达“同一个 Agent/用户，但只有带财务角色的 run 才能看到该连接器工具”。

工具可见性是在后台 worker 执行 run 时决定的，`RuntimeRequest` 里没有 token roles；worker 也不能回查已经过去/过期的 embed token。本轮把角色作为 run 创建时的一次性快照持久化，并让 HTTP 连接器在既有作用域过滤之上按角色收窄工具集。

## 决策

### 1. run 角色快照（schema V5）

- `AgentRun` 增加不可变 `Set<String> roles`；旧 12 参数构造器保留，默认空角色。`withStatus` 等状态迁移保留角色集合。
- `RunService.start(principal, ...)` 在创建 queued run 时复制 `principal.roles()`。角色来自签名 embed token，只能由宿主后端的管理员签发 API 设置；请求体、模型参数和 session context 都不能提供或修改角色。
- `JdbcRunStore` 在创建时把角色写成 JSON 到新列 `agentx_run.roles_json`，读取 `/排队/启动/历史读取/终态` 的映射都带出该列。迁移 `V5__run_role_snapshot.sql` 为已有库追加：

```sql
ALTER TABLE agentx_run ADD COLUMN roles_json TEXT NOT NULL DEFAULT '[]';
```

- 迁移器登记 V5 并把 `CURRENT_VERSION` 提升为 5；旧 run 的空数组不改变既有行为。没有新表、审批或事件列。
- `RuntimeRequest` 增加 `roles`（旧构造器默认空），`RunService.executeClaimed` 从持久化 run 的快照填给运行时，HTTP provider 在 `toolsFor` 中即可读取。角色的生命周期等于 run 的生命周期：token 在 run 执行中过期不会让角色突然消失；同一 session 的新 run 使用新 token 的角色重新创建快照。
- 角色不进入 `RunView`、SSE、事件 data、错误文案或日志；它只用于服务端过滤。

### 2. `allowed-roles` 是额外的收窄条件

`HttpConnectorProperties.Tool` / `WriteTool` 和对应 config record 增加 `allowed-roles`（`Set<String> allowedRoles`）：

- **必须**同时满足原有 `allowed-tenants`、`allowed-workspaces`、`allowed-agents`、`allowed-users` 过滤；`allowed-roles` 为空表示不增加角色限制，保持 v0.16 行为。
- 非空时，只要 run 的角色快照与 `allowed-roles` 有交集（any-of）才把该工具交给该 run 的 provider；否则模型在该 run 的工具列表里看不到它，不会产生一次“被拒绝”的工具事件。
- 只读和写工具分开执行同样的角色门；写工具仍需 `ToolApprovalGate` 返回 APPROVED。角色门不会新增全局工具、放宽任何 scope，也不替代上游资源级授权。
- `allowed-roles` 只接受非空白值；角色名由签发时的 token 校验负责（`[A-Za-z][A-Za-z0-9_.:-]{0,63}`），配置中写了不存在的角色只会让工具不可见。`HttpConnectorConfiguration` 把 `allowed-roles` 映射进 config，旧 config 构造器保持默认空。

### 3. 行为示例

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

宿主签发 `{"roles":["finance"]}` 的 token 后，该用户创建的新 run 的 `roles` 为 `{"finance"}`，`lookup_invoice` 才会出现在该 run 中；没有 `finance` 或 `auditor` 的 run 看不到它。审批人角色的 token 不能自动看到财务工具，除非其 roles 也确实包含 `finance` 或 `auditor`。

## 边界与非目标

- 不是完整的 RBAC/策略引擎：没有角色管理 API、策略版本、租户可配置角色、资源级角色规则、按工具参数的动态授权或撤销列表。角色的唯一来源仍是管理员签发的短时 token。
- 角色快照不会自动随 token 过期而撤销；run 最长生命周期受 `agentx.run.timeout-ms` 限制。需要立即撤销时仍要取消 run；新 run 会重新读取新 token 的角色。
- 升级后已有的旧 run 的 `roles_json` 为 `[]`，因此它们看不到任何配置了 `allowed-roles` 的工具；这是有意的失败关闭，部署方若需要应创建新 run。
- 仍未实现 OAuth 授权码/刷新/撤销、连接器密钥管理、审计导出或 `approver` 之外的内置角色语义。

## 验证

- `RunServiceTest` 新增 1 个：带角色的 `Principal` 启动 run 时快照写入 `AgentRun.roles`，`RuntimeRequest.roles` 与持久化 run 一致。
- `JdbcPersistenceTest` 新增 1 个：带角色 run 经 `JdbcRunStore.create` / `findById` / `markRunning` 往返保留角色，旧无角色 run 为空。
- `HttpReadOnlyToolTest`、`HttpWriteToolTest` 各新增 1 个：`allowed-roles` 非空时只有角色交集命中才返回工具，空/不相关角色不可见。
- `HttpConnectorConfigurationTest` 新增 1 个：`allowed-roles` 绑定、与 scope 同时生效、无角色/不相关角色不可见。
- `SchemaMigrationTest` 断言新库和旧库升级到 schema v5 并拥有 `roles_json` 列；SQLite v0.3 原地升级测试也执行 V5。**PostgreSQL 实库验收未重跑**（Docker 引擎不可用），有环境时应运行 `./scripts/verify-postgres.ps1`。
- 全量：**151 个测试，147 通过 / 0 失败 / 4 skipped**。
