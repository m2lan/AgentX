# ADR 0034：OAuth client-credentials 连接器凭据

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0015](0015-delegated-connector-credentials.md)、[ADR 0029](0029-mcp-delegated-credentials.md)、[ADR 0033](0033-connector-access-policy.md)

## 背景

v0.13/v0.27 的 `DelegatedCredentialProvider` 只让宿主按已认证 run 上下文解析凭据；平台自己不取得、缓存、刷新或撤销 OAuth token。大部分连接器的上游令牌服务支持 OAuth 2.0 client-credentials，可在没有用户授权码流程的前提下由管理员显式配置一个连接器身份（client id/secret + scopes），由平台代为取得 token、在到期前刷新并在管理员要求时调用撤销端点。这条路径仍然是**共享连接器身份**，不把共享 token 当成每用户授权。

## 决策

### 1. 显式、默认关闭的 client 配置

```yaml
agentx:
  oauth:
    enabled: true
    clients:
      - name: crm
        token-uri: https://crm.example.com/oauth/token
        revocation-uri: https://crm.example.com/oauth/revoke   # 可选
        client-id: ${CRM_CLIENT_ID}
        client-secret: ${CRM_CLIENT_SECRET}
        scopes: [crm.read, crm.write]
        allowed-tools: [lookup_customer, create_note]  # 必填、精确工具名
        expiry-skew-seconds: 30
        request-timeout-ms: 5000
```

- `OAuthClientsProperties` 由 `OAuthClientsProperties` + `OAuthConfiguration` 绑定；`OAuthConfiguration` 只在 `agentx.oauth.enabled=true` 时注册 `OAuthTokenService`，因此没有启用 OAuth 的环境不会多出一个 `DelegatedCredentialProvider` Bean，也不会改变连接器原有的“credential-header 无 provider 时启动失败”行为。
- `OAuthClientConfig` 在构造/`toClients()` 时校验并启动失败：client name 唯一且符合 `[A-Za-z][A-Za-z0-9._-]{0,63}`，`allowed-tools` 非空且不跨 client 重复，token/revocation URI 为绝对 http(s)、无 userinfo/query/fragment，client id/secret 非空且有上限，scope 无空白/引号/反斜杠，skew 0..3600s、timeout 100..60000ms。`client-secret` 不出现在配置对象的 `toString`、日志、异常或响应。
- `allowed-tools` 是 token 作用域的显式映射：同一 client 的多个工具共享一个 token，未列出的工具永远不会从该 client 得到凭据。OAuth token 仍要通过既有连接器 `credential-header` 才会发送；MCP 的启动发现继续用静态 header 引导，只有 `tools/call` 替换为当次解析出的 `DelegatedCredential`。

### 2. 取得、缓存与刷新

`OAuthTokenService implements DelegatedCredentialProvider`（server 模块）：

- `credentialFor(context, toolName)` 只按精确工具名选 client；无 context 或不在 `allowed-tools` 直接返回 `Optional.empty()`，不发起网络请求。
- 取得 token：POST 到固定 `token-uri`，`Content-Type: application/x-www-form-urlencoded`，表单 `grant_type=client_credentials` 与可选 `scope=<空格合并>`，`Authorization: Basic base64(formEncode(client-id):formEncode(client-secret))`（OAuth 2.0 client auth 编码），请求带 `request-timeout-ms`、不跟随重定向。
- 响应必须是 2xx、JSON object、`access_token` 非空白文本（无空白）、`token_type` 忽略大小写等于 `Bearer`、`expires_in` 为正整数（也接受数字字符串），且字符长度不超过 64KiB。任何 HTTP 非 2xx/超时/网络错误/畸形 JSON/字段非法/超限都返回 empty（连接器按既有固定 `No delegated credential available` 安全失败，不联系工具上游）；错误路径只记录 client 名和异常类名，不记录响应 body、token、client secret、Authorization header 或 URL query。
- 内存缓存：每个 client 一个 `CachedToken {accessToken, DelegatedCredential, expiresAt, refreshAt}`；`refreshAt = expiresAt - expirySkew`。`refreshAt` 之前直接复用；到达后同步向 token endpoint 重新取得。刷新失败但旧 token 仍 `now < expiresAt` 时继续使用旧 token 直到过期；过期后失败清空。缓存只存在进程内存，不持久化、不进入公共事件/日志/错误，跨实例不共享（每个实例独立取得/刷新）。
- 并发调用按 client 的 monitor 串行化取 token，避免同时刷新；`DelegatedCredential.toString` 和 `CachedToken.toString` 都脱敏。服务没有后台刷新线程或定时任务：刷新是调用前检查触发的。

### 3. 多个 provider 的组合

`DelegatedCredentialProvider.combine(List<...>)` 按顺序尝试 provider：第一个非空结果生效；空结果继续下一个；**provider 抛出的异常原样传播**（绝不被吞掉后尝试下一个 provider），因此用户级 provider 失败不会回退到共享 OAuth token。`CredentialProviderWiring` 在 Spring bean 配置中用 `ObjectProvider.orderedStream()` 把全部 provider 按 Spring 顺序组合，并同时用于 HTTP 只读/写与 MCP 连接器；只有一个 provider 时直接返回它，没有 provider 时仍返回 null 以保持“credential-header 必须配置 provider”的启动校验。该行为不改变 `DelegatedCredential` 的校验或安全失败文案。

### 4. 管理员撤销

- `OAuthAdminController` 仅在 oauth 启用时注册：`POST /v1/oauth/clients/{clientName}/revoke`，必须带 `X-AgentX-Admin-Key`（`AdminKeyVerifier`），不通过 embed token；CORS 请求头白名单不含 admin key，所以这不是浏览器嵌入 API。成功返回 `OAuthRevocationView {client, revoked:true}`。
- `OAuthTokenService.revoke(clientName)`：未知 client → `404`；未配置 `revocation-uri` → `400 invalid_request`。若当前没有缓存 token，幂等返回（不发起网络）；否则 POST 到固定 `revocation-uri`，Basic client auth 与 `token=<formEncode(accessToken)>&token_type_hint=access_token`，不跟随重定向并应用超时；只有 2xx 才清空缓存。上游非 2xx/网络失败 → 固定 `500 internal` 文案 `OAuth token revocation failed`，保留仍缓存的 token（管理员可重试）。不自动撤销、不保存本地撤销列表、不调用 provider 的 token introspection。

## 非目标与限制

- 不是用户 OAuth 授权码流程：没有同意页、redirect/callback、PKCE、refresh token、按用户 token 存储/隔离、scope 到工具的动态映射、scope 变更或静默续期；后续仍需宿主 `DelegatedCredentialProvider` 做按用户短期凭据。
- 共享 client-credentials token 可能访问同一上游身份可见的业务数据；上游必须按资源级授权约束，不能把共享 token 当每用户身份。平台不校验上游业务资源归属。
- 仅在使用该 token 的连接器已经通过 `credential-header` 使用 provider 且工具通过 v0.31 访问策略/既有 allowlist 时才生效；OAuth `allowed-tools` 只决定返回哪个 token，不授予工具可见性。
- 缓存不做磁盘/KMS 加密（根本不落盘），没有过期缓存清理线程、多实例 token 同步、401 自动重试/强制刷新、刷新令牌或客户端证书认证。`expires_in` 必须由 provider 返回；缺失或非正数按失败处理。
- 没有数据库/迁移（schema 仍 6）或新事件字段；只新增管理员撤销路由和 `OAuthRevocationView` 协议记录。没有契约测试对真实云 OAuth 服务器；测试使用 loopback HTTP 服务器。

## 验证

- `OAuthTokenServiceTest`（3 个，loopback `HttpServer`）：client-credentials 请求的 Basic auth/表单、仅 `allowed-tools` 返回、按 client 共享缓存、`expiry-skew` 前后刷新、非白名单工具/null context 不请求；HTTP 400 与畸形/缺字段响应返回 empty 且可恢复；revoke 调用、Basic/表单内容、清空缓存后重取、上游 500 保留缓存并返回 `INTERNAL`、未知 client 404。
- `OAuthClientsPropertiesTest`（2 个）：Spring Binder 绑定 client 与默认值；空 clients、跨 client 重复工具、非法 URI 失败；secret 不在 `toString`。
- `OAuthAdminControllerTest`（1 个）：缺/错 admin key 被拒绝、成功返回 revoke view、未知 client 404。
- `DelegatedCredentialTest` 新增 1 个：`combine` 仅对 empty 继续，provider 异常不被吞并/回退。
- 全量 `mvn test`：**246 个测试，242 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收跳过）；基线 v0.31 为 239。无数据库迁移，schema 版本仍为 6。
