# 0303 · 连接器访问策略版本化与 Agent 生命周期（AX-019）

2026-12-29 · 状态：已实现 · 关联 [下一轮计划](../docs/NEXT_ITERATION.md)

## 连接器访问策略版本化

### 数据模型（V17）

- `agentx_connector_access_policy`：每个 tenant/workspace 的草稿 `default_effect`、完整定义 JSON、`revision`、`latest_version`、`published_version`、`published_revision`、更新时间/人。
- `agentx_connector_access_policy_version`：不可变快照（version、source_revision、定义 JSON、发布时间/人），以 `(tenant, workspace, version)` 为主键；发布/回滚只追加，不修改历史行。
- 草稿保存用 `revision` 条件 UPDATE；`revision=0` 可创建首版草稿，重复创建返回 409。
- 发布在单事务内条件更新草稿计数器并插入快照；同一 revision 并发发布只有一个成功，其余 409。回滚需要调用方观察到当前 `publishedVersion`，在条件 UPDATE 成功后追加一个包含旧版本定义的新版本号，避免覆盖历史。

### 生效方式

静态 `agentx.connectors.access-policy.*` 仍是启动基线；运行时 `ConnectorAccessPolicy` 为 `LayeredConnectorAccessPolicy`：

1. 静态基线先判定，DENY 直接拒绝；
2. 查询该 tenant/workspace 当前发布的策略版本，存在则再次判定，DENY 拒绝；
3. 两层都允许才返回 ALLOW；查询异常 fail-closed 为 DENY。

因此动态发布/回滚立即生效，但永远只能收窄；不能把静态规则拒绝的调用放宽。策略只作用于已由连接器 allowlist/scope/role 门选出的工具，不替代审批或上游资源授权。
- 控制台 API `/console/api/connector-access-policy` 提供草稿、版本列表、发布、回滚和纯只读模拟；写操作仅 `platform_admin` 并写 `policy.change` 管理审计。`auditor` 可查看和模拟，不能写入。启用非空 `agentx.security.allowed-roles` 时，动态策略草稿保存、发布和模拟均校验规则中的 `roles` 必须属于目录。
- 模拟接收显式草稿或已存版本，按 `(tenant, workspace from session)` 构造候选访问并只调用两层策略判定，不执行工具、不修改任何状态、也不把模拟结果当授权。
- 管理密钥接口 `/v1/connectors/access-policy` 的快照仍展示静态基线，模拟使用当前生效的分层门禁。

## Agent 生命周期

`AgentRecord`/V17 增加 `status`：`ACTIVE`（默认）与 `ARCHIVED`。

- 控制台 `POST /console/api/agents/{agentId}/archive` 和 `/restore` 需要 Agent 写权限（`platform_admin`/`workspace_admin`），条件 UPDATE 写状态并记录 `agent.archive`/`agent.restore` 审计；重复相同状态幂等。
- 新建 Run 时 `PersistentAgentCatalog` 在解析版本前检查状态；归档 Agent 返回 `409 Agent is archived`，不会回退全局配置或任何版本。
- 已归档不物理删除；历史版本、草稿、历史 Run 与审计仍可按原授权读取。Worker 对已经固定的旧 Run 仍按其 pinned 版本执行，不因之后归档而改变。
- 控制台详情展示活跃/已归档状态；归档/恢复有二次确认框。审计员等只读角色看不到归档/恢复和配置写按钮。

## 测试证据

- `JdbcConnectorAccessPolicyStoreTest`：H2 草稿/发布/回滚不可变快照与 active 分层生效；H2 与 SQLite 并发发布仅一个版本成功；冲突返回 409。
- `PostgresJdbcAcceptanceTest`：PostgreSQL 并发策略发布仅一个成功，V17 表存在。
- `LayeredConnectorAccessPolicyTest`：静态 DENY 不被动态 ALLOW 突破；动态只能收窄；查询异常 fail-closed。
- `SchemaMigrationTest`：全新库、V15→V16、V16→V17 升级，policy 表与 agent status 列存在。
- `ConsoleRbacAuditTest`：仅 platform_admin 能保存/发布/回滚策略，auditor 只读；版本列表、模拟、回滚（expectedPublishedVersion）与 `policy.change` 审计；归档后新 Run 409，历史 Run/版本仍 200，恢复后可新建 Run。
- `AccessPolicyView.test.ts`：草稿保存、发布、只读模拟与回滚二次确认；`AgentDetailView.test.ts` 归档/恢复二次确认与状态展示；`AppNav.test.ts` 角色导航。

## 边界与后续

- 不实现策略编辑器的高级可视化组合器；规则以 JSON 数组显式编辑并由服务端校验。
- 不提供物理删除 Agent/版本、策略审计删除或任意回滚绕过并发条件。
- 策略版本快照仅包含规则定义，不包含连接器 allowlist、MCP 快照、审批或上游资源权限。
