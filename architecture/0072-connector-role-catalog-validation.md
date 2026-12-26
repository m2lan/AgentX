# ADR 0072：连接器角色目录一致性校验

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0058](0058-embed-token-role-catalog.md)、[ADR 0017](0017-independent-approver-role-and-four-eyes.md)

## 背景

v0.58 的角色目录只限制新 embed token 的角色声明，但连接器静态 `allowed-roles` 仍可引用目录外角色名。v0.72 把这层配置一致性纳入启动校验，避免目录与连接器角色门漂移；不改变运行时授权模型。

## 决策

- `ConnectorRoleCatalogValidator` 在 Spring 容器初始化时创建 bean；若 `RoleCatalog.isRestricted()` 为 true，遍历当前已注册的 `HttpConnectorProperties`（`tools`、`write-tools`、`openapi`、`openapi-write` 的 `allowed-roles`）与 `McpConnectorProperties`（`servers[]` 的 `allowed-roles`），经 `RoleCatalog.requireAllowed` 校验；任何目录外角色抛 `IllegalArgumentException` 并指出配置位置，启动失败。空目录时不校验，保持旧配置兼容。
- 依赖通过 `ObjectProvider` 可选注入，连接器未启用时不参与校验。不改变 connector allowlist、scope、角色快照、access policy 或审批路径；任何合法目录角色仍须通过既有运行时配置检查才可调用工具。
- 不校验 access-policy 规则中的角色匹配器，亦不授予角色；目录保持静态重启配置。没有 schema/HTTP 变更。（v0.77 起已扩展为同时校验 access-policy 规则中的 roles，详见 ADR 0077。）

## 验证

- `ConnectorRoleCatalogValidatorTest`：受限目录接受合法的 HTTP 连接器 allowed-role；HTTP/MCP 中目录外角色启动失败；空目录不限制。
- 默认 `mvn test`：**302 run / 298 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **302/302**（`-HostPort 55460`，容器已清理）。
