# ADR 0111：OAuth 用户连接聚合摘要

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0038](0038-user-oauth-authorization-code.md)、[ADR 0107](0107-oauth-token-cache-status.md)

## 背景

用户只能查看自己的 OAuth 连接；管理员没有只含计数的全局视图了解每 provider 连接规模。v0.111 增加聚合摘要，不暴露用户身份、token 或连接明细。

## 决策

- `OAuthUserConnectionStore.countByProvider()`（JDBC 实现 `GROUP BY provider ORDER BY provider`）返回 `OAuthProviderConnectionCount{provider,connections}`，只聚合计数。
- admin-key-only `GET /v1/admin/oauth/user-connections/summary`（不开放 CORS）读取 `agentx.oauth.authorization-code.enabled` 与可选 store，返回 `OAuthUserConnectionSummaryView{enabled,totalConnections,providers:[{provider,connections}]}`；disabled 时 total 0/空数组，按 provider 排序。只读，不返回 principal/externalUserId/token/ciphertext/连接明细，不触发 OAuth/修改连接；无表/迁移/事件；无/错 admin key 401。

## 验证

- `JdbcOAuthUserConnectionSummaryTest` 验证 H2 聚合（billing 1/crm 2）与排序；`OAuthUserConnectionSummaryControllerTest` 验证 enabled 映射、disabled 空、401。
- 默认 **323 run / 319 pass / 4 skipped**；Docker PostgreSQL 16 **323/323**（`-HostPort 55482`，容器已清理）。
