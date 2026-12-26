# ADR 0107：OAuth shared token 缓存只读状态

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0032](0032-oauth-client-credentials.md)、[ADR 0105](0105-oauth-configuration-catalog.md)

## 背景

共享 OAuth client-credentials token 仅按进程内存缓存；管理员无法确认某 client 当前是否缓存了 token、到期/刷新时间。v0.107 增加只读元数据视图，方便排查缓存/撤销行为，不暴露 token。

## 决策

- `OAuthTokenService.runtimeStatus()` 在每个 `ClientState` 锁内快照 `{clientName,cached,expiresAt,refreshAt}`（无 cache 时时间为 null），按 name 排序；只返回元数据，绝不包含 access token/credential/client secret。
- admin-key-only `GET /v1/admin/oauth/token-cache`（不开放 CORS）读取 `agentx.oauth.enabled` 与可选 `OAuthTokenService`，返回 `OAuthTokenCacheView{enabled,clientCount,cachedClientCount,clients:[{name,cached,expiresAt,refreshAt}]}`；disabled 时空列表/0。只读，不触发获取/刷新/撤销，不修改缓存；无表/迁移/事件，无/错 admin key 401。

## 验证

- `OAuthTokenServiceTest` 增加首次获取后 cached/expiresAt/refreshAt 断言及 revoke 后 cached=false；`OAuthTokenCacheControllerTest` 覆盖禁用空显示、未缓存 client 元数据与 401。
- 默认 **318 run / 314 pass / 4 skipped**；Docker PostgreSQL 16 **318/318**（`-HostPort 55478`，容器已清理）。
