# 0302 · 控制台多账号、角色、持久化会话与管理操作审计（AX-018）

2026-12-29 · 状态：已实现 · 关联 [下一轮计划](../docs/NEXT_ITERATION.md)

## 结论

控制台会话从单实例内存映射迁移为 JDBC 持久会话（V16），支持部署配置的多管理员与角色；保留旧 `agentx.console.admin.*` 单管理员配置作为 `platform_admin` 迁移路径。登录与登出、Agent 创建/草稿更新/发布/版本恢复、策略变更（AX-019）及核销都写入只追加的管理操作审计，审计不包含密码、Cookie、CSRF、API Key、提示词、工具参数或请求正文。

审批人仍然是独立 Cookie、独立会话类型、独立凭据；管理员身份不会自动获得审批或核销权限。

## 会话持久化

`agentx_console_session`（V16）字段：

`session_id`（Cookie 随机令牌的 `sha256:<hex>` 摘要）、`kind=ADMIN|APPROVER`、`username`、`tenant_id`、`workspace_id`、`agent_id`、`external_user_id`、`roles`、`csrf_token`、`created_at`、`expires_at`。

- `agentx-core` 的 `ConsoleSessionStore` 端口提供 `create/findById/delete/deleteExpired/countActive`；`JdbcConsoleSessionStore` 为持久实现，内存实现只用于非 Spring/测试嵌入。
- 数据库只保存 Cookie 随机值的 SHA-256 摘要（`sha256:<hex>`），只读备份泄露不能直接复现有效会话 Cookie。
- 多实例共享同一数据库：A 实例签发的 Cookie 可在 B 实例验证；注销删除共享行后，两端重放旧 Cookie 均返回 401。
- `ConsoleSessionService` 不再持有管理员/审批人会话映射，只保留登录失败窗口计数（进程内）。
- Cookie 仍为 HttpOnly、SameSite=Strict、Path=/console、HTTPS/强制时 Secure；写请求继续校验 CSRF 与同源 Origin。密码只来自部署配置，表中不存密码。
- `ConsoleAuthProvider` 是认证扩展点；本轮提供 `LocalConsoleAuthProvider`，未来 OIDC/SSO 只需产出同样的 `ConsoleIdentity`。

## 管理员与角色

配置模型：

```yaml
agentx:
  console:
    admin:                          # 旧单管理员兼容路径，缺省角色=platform_admin
      username: pilot-admin
      password: ...
      tenant-id: tenant-local
      workspace-id: workspace-local
    admins:                         # 若配置 admins 列表则使用列表而不再使用 admin
      - username: admin-a
        password: ...
        tenant-id: tenant-a
        workspace-id: workspace-a
        roles: [platform_admin]
      - username: workspace-a
        password: ...
        tenant-id: tenant-a
        workspace-id: workspace-a
        roles: [workspace_admin]
      - username: auditor-a
        password: ...
        tenant-id: tenant-a
        workspace-id: workspace-a
        roles: [auditor]
```

可配置角色：`platform_admin`、`workspace_admin`、`auditor`、`approver`。用户名、口令（≥12 字符）、作用域与角色在启用时校验；`approver` 在管理员配置中只表示该管理员主体具备“审批人”标记，**不会**把管理员 Cookie 变成审批 Cookie，也不能签发审批 token。真正的审批/核销仍必须走独立审批人登录。

服务端能力矩阵（同时始终叠加 tenant/workspace 作用域过滤）：

| 能力 | platform_admin | workspace_admin | auditor | approver |
| --- | --- | --- | --- | --- |
| 工作台/Agent/工具目录/版本读取 | 是 | 是 | 是 | 是 |
| Agent 创建、草稿、发布、恢复草稿、调试 token、归档/恢复 | 是 | 是 | 否 | 否 |
| 连接器访问策略发布/回滚 | 是 | 否 | 否 | 否 |
| 操作日志读取 | 是 | 是 | 是 | 否 |
| 审批队列、审批决定、执行核销 | 否（独立审批人 Cookie） | 否 | 否 | 管理员 Cookie 否；审批人 Cookie 是 |

前端按当前会话 `roles` 隐藏无权限入口/按钮（新建 Agent、保存、发布、调试、恢复版本、操作日志导航）；隐藏只是 UX，服务端 Controller 对写操作调用 `requireAgentWrite`/`requirePolicyWrite`，越权返回 403。跨 tenant/workspace 的 Agent 更新/发布等仍以 404 隐藏存在性。

## 管理操作审计

V16 `agentx_console_admin_audit`：`audit_id`、`username`、`tenant_id`、`workspace_id`、`roles`、`action`、`target_type`、`target_id`、`result`、`occurred_at`。

- `AdminAuditStore`/`AdminAuditService` 只接受固定动作与标识符；当前动作：`login`、`logout`、`agent.create`、`agent.update_draft`、`agent.publish`、`agent.restore_version`、`agent.archive`、`agent.restore`、`policy.change`、`execution.resolve`（后两项由 AX-019 接入）。
- `GET /console/api/audit?limit=&cursor=` 只读，按认证会话 tenant/workspace 过滤，`(occurredAt DESC, auditId DESC)` keyset 分页，无 offset。
- 前端新增只读“操作日志”页面；角色筛选按上表，管理员/审计员可见。读取操作本身不写审计，避免自激。
- 测试断言审计可记录 create/update/publish/restore/logout/登录，且不出现提示词正文、模板口令、CSRF、Cookie 值或 admin key。

## 测试证据

- `ConsoleMultiInstanceSessionTest`：两个独立 Spring context/连接池共享 H2，A 登录、B 验证、B 注销后 A/B 旧 Cookie 均 401。
- `ConsoleRbacAuditTest`：
  - workspace_admin 创建/保存/发布本作用域 Agent；跨租户/工作区读取/更新/发布返回 404；
  - auditor 读取成功、所有写操作 403，包括 debug-token；
  - approver 管理员可读，但创建 Agent 403，且持有管理员 Cookie 访问审批台账仍 401；
  - create/update/publish/restore/logout 写入审计并通过 keyset 分页读取；审计不含提示词、密码、CSRF、Cookie 值、admin key；越界/未知资源不泄露。
- `OperationLogView.test.ts`、`AppNav.test.ts`、`AgentsView.test.ts`、`AgentDetailView.test.ts`：只读操作日志、角色导航隐藏、审计员隐藏新建/保存/发布/调试入口。
- `SchemaMigrationTest`：全新库与 V15→V16 升级；PostgreSQL 表存在性断言。
- `verify-console-acceptance.ps1` 的 E2E 追加操作日志页面断言（`admin-audit-log`）。

## 边界与后续

- 本轮不实现 OIDC/SSO、管理员在线增删改 API 或跨工作区切换 UI；管理员仍由部署配置提供。
- 登录失败限流计数器仍在单实例内存；多实例共享限流是后续生产化工作。会话本身已持久化并可跨实例验证/注销。
- 管理员配置中 `approver` 仅作为主体角色标记保留，不改变 Cookie 隔离；如部署要求管理员兼审批，仍须配置独立审批人身份。
