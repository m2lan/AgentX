# ADR 0105：OAuth client/provider 配置只读目录

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0032](0032-oauth-client-credentials.md)、[ADR 0038](0038-user-oauth-authorization-code.md)、[ADR 0102](0102-mcp-schedule-configuration-view.md)

## 背景

共享 OAuth client-credentials 与按用户 OAuth provider 的配置只在启动配置中；管理员缺少只读目录确认当前启用模式、工具 allowlist 与 scopes。v0.105 增加安全目录，不透露凭据或 URI 原文。

## 决策

- admin-key-only `GET /v1/admin/oauth/configuration`（不开放 CORS）读取 `agentx.oauth.enabled`/`agentx.oauth.authorization-code.enabled` 与可选 `OAuthClientsProperties`/`OAuthAuthorizationCodeProperties`，返回 `OAuthConfigurationView{sharedClientsEnabled,sharedClients[],userAuthorizationEnabled,userProviders[]}`，各自按 name 排序。
- 共享 client 仅返回 name/allowedTools/scopes/tokenUriConfigured/revocationUriConfigured/expirySkewSeconds/requestTimeoutMs；用户 provider 另返回 authorizationUriConfigured/tokenUriConfigured/revocationUriConfigured/redirectUriConfigured。绝不返回 clientId/clientSecret/bearer token/URI 原文；不触发 OAuth、不调用 `toClients()/toProviders()`、不修改配置/缓存；无表单/迁移/事件；无/错 admin key 401。

## 验证

- `OAuthConfigurationControllerTest` 覆盖共享 client 与用户 provider 的安全字段、布尔配置、默认关闭空列表、401；不出现 secret 字段。
- 默认 **317 run / 313 pass / 4 skipped**；Docker PostgreSQL 16 **317/317**（`-HostPort 55477`，容器已清理）。
