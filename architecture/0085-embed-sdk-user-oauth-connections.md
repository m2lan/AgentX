# ADR 0085：嵌入 SDK 用户 OAuth 连接辅助

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0038](0038-oauth-user-authorization-code.md)、[ADR 0048](0048-embed-browser-sdk.md)

## 背景

v0.38 提供 host-mediated 用户 OAuth 授权码连接 API，但 SDK 还没有对应 helper。v0.85 添加四个薄封装，保留宿主回调后传 state/code 的流程，不把 OAuth token 暴露给浏览器。

## 决策

- `AgentXEmbedClient` 新增：
  - `listUserConnections()` → `GET /v1/oauth/user-connections`（连接状态 `OAuthUserConnectionView[]`）
  - `startUserAuthorization(provider)` → `POST .../{provider}/authorize`（`OAuthAuthorizationStartView`：authorizationUrl/state/expiresAt）
  - `completeUserAuthorization(provider, {state, code})` → `POST .../{provider}/complete`（正文 `{state,code}` 原样发送）
  - `revokeUserConnection(provider)` → `POST .../{provider}/revoke`
- provider 全部 `encodeURIComponent`；仅使用 caller embed token；`.d.ts` 同步 `OAuthUserConnectionView`/`OAuthAuthorizationStartView` 与方法。不新增/修改服务端路由、表、迁移、PKCE/state 消费/主体/scope 授权逻辑，不返回 token 明文，不自动完成授权或重试。

## 验证

- `agentx-embed.test.mjs` 新用例 mock 四个端点，断言 GET/POST 路径、Bearer、complete body `{state:'state-1',code:'code-1'}`、完整响应字段；Node 总 16（SDK9/chat5/iframe2）全过。
- Maven 未改：默认 **306 run / 302 pass / 4 skipped**；PostgreSQL 16 **306/306**。
