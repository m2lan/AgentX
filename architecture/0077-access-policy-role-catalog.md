# ADR 0077：访问策略规则的角色目录校验

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0072](0072-connector-role-catalog-validation.md)、[ADR 0033](0033-connector-access-policy.md)

## 背景

v0.72 的角色目录校验覆盖了连接器静态 `allowed-roles`，但 `agentx.connectors.access-policy.rules[].roles` 还可能写目录外角色。v0.77 扩展同一启动校验，避免策略规则引用永远不会由签发目录授予的角色。

## 决策

- `ConnectorRoleCatalogValidator` 增加可选 `ConnectorAccessPolicyProperties` 构造参数（旧三参构造器保留，第四参 null 兼容）；`RoleCatalogEnforcementConfiguration` 通过 `ObjectProvider<ConnectorAccessPolicyProperties>` 注入并仅在目录非空时遍历 `rules[].roles`，目录外角色抛 `IllegalArgumentException` 并指出 `agentx.connectors.access-policy.rules[i].roles`。
- 空目录仍完全不限制；不改变 `RuleBasedConnectorAccessPolicy` 的 AND/OR、deny 优先、运行时角色快照，也不校验 scope 值、策略效果或审批路径。无 schema/HTTP/API 变更。

## 验证

- `ConnectorRoleCatalogValidatorTest` 增加 access-policy 规则：`approver` 通过，`ghost-role` 启动失败。
- 默认 `mvn test`：**304 run / 300 pass / 0 failures / 0 errors / 4 skipped**。
- PostgreSQL 16 实库重跑（`-HostPort 55464`，一次性容器已清理）最终 **304/304**；前两次重跑分别遇到已知 Windows `@TempDir` 删除清理错误和 AuditSiemSchedulerTest 偶发回环 HTTP 失败，原样第三次通过，未修改断言/跳过测试。
