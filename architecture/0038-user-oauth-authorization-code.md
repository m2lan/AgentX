# ADR 0038：按用户 OAuth 授权码连接

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0015](0015-delegated-connector-credentials.md)、[ADR 0034](0034-oauth-client-credentials-connector-credentials.md)

## 背景

v0.32 的 `agentx.oauth.clients[]` 是**连接器级共享身份**的 OAuth 2.0 client-credentials：它让同一 client 下的 `allowed-tools` 共享一个 Bearer token，不能代表具体用户。按用户场景需要把每个已认证用户自己的上游 OAuth 账号连接到平台，安全保存 access/refresh token 并在过期前刷新。v0.38 实现 host-mediated 的 authorization-code + PKCE 流程，不把共享 token 当用户授权，也不把 token 暴露到公共响应、事件或日志。

## 决策

### 1. 配置与启用

```yaml
agentx:
  oauth:
    authorization-code:
      enabled: true
      encryption-key: ${AGENTX_OAUTH_ENCRYPTION_KEY}   # >= 32 UTF-8 bytes
      providers:
        - name: crm-user
          authorization-uri: https://crm.example.com/oauth/authorize
          token-uri: https://crm.example.com/oauth/token
          revocation-uri: https://crm.example.com/oauth/revoke
          client-id: ${CRM_OAUTH_CLIENT_ID}
          client-secret: ${CRM_OAUTH_CLIENT_SECRET}
          redirect-uri: https://host.example.com/oauth/callback
          scopes: [crm.read]
          allowed-tools: [lookup_customer]
          expiry-skew-seconds: 30
          request-timeout-ms: 5000
```

- `OAuthAuthorizationCodeConfiguration` 由 `agentx.oauth.authorization-code.enabled=true` 条件启用，`OAuthAuthorizationCodeProperties` 绑定该前缀，`toProviders()` 构造不可变 `OAuthAuthorizationCodeProviderConfig` 并登记为 `OAuthUserAuthorizationService` 的 provider 列表。
- 缺少/小于 32 个 UTF-8 字节的 `encryption-key` 启动失败（`OAuthTokenCipher`）；没有 provider、provider 名重复、`allowed-tools` 跨 provider 重复、URI 非绝对 http(s) 或含 userinfo/query/fragment、redirect-uri 非绝对 http(s) 或含 userinfo/fragment、空白 scope、非法工具名、负数/过大的 skew/timeout 均启动失败。`client-secret` 不进入各配置对象的 `toString`、日志、异常。
- 该配置与 `agentx.oauth.clients[]` 独立，但 v0.39 起两者的 `allowed-tools` 不得重叠：`OAuthAuthorizationCodeConfiguration` 在构建用户 provider 时若发现 `OAuthClientsProperties` 中也声明了同一工具，启动立即失败（不得依赖 provider 顺序）。`OAuthUserAuthorizationService` 仍实现 `Ordered` 返回 -100，作为合法的 Spring 组合顺序提示。

### 2. Host-mediated authorization-code + PKCE

平台不托管浏览器回调页，也不在公共 API 接受任意 redirect URI：

1. 宿主后端用 embed bearer token 调用 `POST /v1/oauth/user-connections/{provider}/authorize`（无请求体）。平台按 token 的 tenant/workspace/agent/externalUserId 生成 10 分钟 TTL 的一次性 state、随机 PKCE verifier（64 bytes → 86 字符 base64url）及 S256 challenge；state + verifier + provider + redirect-uri 存 `agentx_oauth_authorization_state`，只返回 `OAuthAuthorizationStartView {provider, authorizationUrl, state, expiresAt}`。authorization URL 由固定 authorization-uri 加上 `response_type=code`、`client_id`、`redirect_uri`、`scope`、`state`、`code_challenge`、`code_challenge_method=S256` 构成；verifier 从不返回。
2. 宿主自己的 redirect 处理页从 provider 收到 `code`/`state` 后，带着**同一个** embed bearer token 调用 `POST .../{provider}/complete`，请求体 `OAuthAuthorizationCompleteRequest {state, code}`（协议字段 state/code，必须非空）。平台先查 state：provider、四个主体字段、redirect-uri 全部相等且尚未过期；不匹配或过期返回安全 `400 invalid_request`，越权尝试不会消费合法用户的 state。匹配后**先删除 state**（单次使用），再用固定 token-uri、Basic client auth（client-id/secret 按 RFC 6749 form-encode 后 base64）、精确 redirect-uri、state 中的 verifier 交换 token。
3. token endpoint 必须返回 2xx JSON object，`access_token` 非空白无空白字符、`token_type=Bearer`、正整数 `expires_in`（数字或数字字符串）、非空 `refresh_token`（否则失败）。响应不得超过 64KiB，读取使用 `sendAsync` + `ofInputStream` 有界流并在 `request-timeout-ms` 内完成；失败/超时/畸形/缺字段只返回固定 `400 OAuth authorization could not be completed`，不记录上游 body/token/secret/code/verifier。state 已消费，失败需重新 authorize。
4. `complete` 成功保存连接并返回无 token 的 `OAuthUserConnectionView {provider, connected:true, expiresAt, updatedAt}`。`GET /v1/oauth/user-connections` 只列出当前 token 作用域的连接状态；`POST .../{provider}/revoke` 使用当前 refresh token 调固定 revocation-uri（Basic、`token_type_hint=refresh_token`），仅 2xx 删除本地连接；无连接是幂等空操作，未知 provider 404，上游失败固定 `500 OAuth token revocation failed` 且保留记录。四种 endpoint 都只接受 embed bearer token；没有 admin/master-key 绕过。

### 3. 加密存储与刷新

- V8 迁移（`JdbcSchemaMigrator.CURRENT_VERSION=8`）追加 `agentx_oauth_authorization_state` 与 `agentx_oauth_user_connection` 两表；连接主键为 `(provider, tenant_id, workspace_id, agent_id, external_user_id)`。state 按 10 分钟过期并索引 expires_at，authorize 时清理过期 state；成功 `complete` 删除；用户 disconnect 删除连接。
- token 字段（access/refresh）只以 `OAuthTokenCipher` 的 AES-256-GCM 密文存储：key = SHA-256(encryption-key UTF-8)，每次加密随机 12 字节 nonce，base64url(nonce || ciphertext+tag)；解密失败抛固定异常（service 按空凭据处理）。明文 token/加密 secret 不写入日志、公共事件、错误或响应；两个模型/客户端事件不含 token。密钥更换会使旧密文不可解密，用户必须重新连接。
- `OAuthUserAuthorizationService implements DelegatedCredentialProvider`：`credentialFor(ToolInvocationContext, toolName)` 只按 provider 的精确 `allowed-tools` 选择 client，scope 只取 context 的 tenant/workspace/agent/externalUserId；未连接/解密失败/刷新失败返回 `Optional.empty()`（连接器固定 `No delegated credential available` 失败，不联系上游）。
- 若 `now < accessExpiresAt - expiry-skew`，解密 access token 返回 `DelegatedCredential("Bearer " + token)`；否则在进程内固定 64 条带锁（按 provider+scope hash 选一条；v0.39 起不再按用户组合无限增长锁对象）中解密 refresh token，用 `grant_type=refresh_token` 向固定 token-uri 交换；解析规则与 authorize-code 相同，新 access 必填，省略 refresh_token 时保留旧的，提供则替换保存；保存新的 `accessExpiresAt/updatedAt` 与密文。进程内锁不覆盖多实例并发刷新/refresh_token rotation 的 last-write-wins 竞争（无分布式 CAS）；需要单实例或上游容忍。没有后台刷新线程，刷新发生在工具调用前。

### 4. 边界与实现

- `agentx-core` 新增 `core.oauth` 的记录与 `OAuthUserConnectionStore` 端口；`agentx-persistence-jdbc.JdbcOAuthUserConnectionStore` 以事务外条件 UPDATE/INSERT 实现 state/connection 存储（不依赖特定方言 upsert/JSON/行锁）；`agentx-server` 的 `OAuthUserAuthorizationService`、`OAuthTokenCipher`、`OAuthAuthorizationCodeProviderConfig` 与 `OAuthUserConnectionController` 完成协议/加密/凭证解析；公共协议只新增 `OAuthAuthorizationStartView`、`OAuthAuthorizationCompleteRequest`、`OAuthUserConnectionView`。
- 没有修改 v0.32 client-credentials 的 `/v1/oauth/clients/{name}/revoke` 或 admin key 语义。没有新增公共事件类型/字段、run 状态、`RunView` 字段或审计视图。新表只有 OAuth state/connection；所有连接状态仍按主体作用域隔离，其他用户 404/400 安全拒绝。
- 四眼审批、写工具审批门禁、connector allowlists、v0.31 访问策略、v0.30/36 配额/限流全部仍是独立必须层；按用户 token 只替换凭据来源，不放宽工具可见性或资源归属检查。资源级授权仍由上游系统负责。

## 非目标与限制

- 不提供平台托管的重定向/回调页、同意 UI、设备码、OIDC ID token 校验、scope 到工具的权限映射或 prompt/consent；宿主需提供注册 redirect-uri 的回调处理页并用同一 embed token 调用 complete。
- 不支持隐式授权、client credentials 的用户级复用、JWT access token 校验、refresh_token 以外的刷新凭证、后台自动刷新、分布式 refresh 锁/cookie 会话；多实例 rotation 竞争会 last-write-wins。
- 没有按用户 token 的撤销列表、管理员强制断开所有用户、连接过期提醒、审计事件、假名化、KMS/HSM 或 encryption-key 轮换/重新加密；没有 provider/scope 的管理 API 或热更新。
- 没有用真实外部 OAuth provider 做在线验收（缺端点和凭据）；本地用 loopback fake OAuth 服务器验证了完整流程。PostgreSQL 实库验收仍受 Docker 不可用阻塞（4 个 skipped）。

## 验证

- `OAuthUserAuthorizationServiceTest`（2 个，H2 + loopback OAuth server）：authorize 生成的 URL/state/PKCE challenge 与服务器保存的 verifier 匹配、错误主体不能消费 state、correct complete 的 code/verifier/redirect/Basic 请求、state 单次使用；密文不等于明文并可解密；按 `allowed-tools`/用户作用域解析 token、未连接/其他用户/未知工具不请求 provider；56 秒后（60s 生命周期、5s skew）用 refresh_token 刷新并更新密文；revoke 用 refresh token 调用并删除连接；过期 state、缺加密 key/错误密钥长度失败。
- `OAuthAuthorizationCodeWiringTest`（2 个）：Spring Boot + H2 验证启用配置创建 `OAuthUserAuthorizationService`（也是 `DelegatedCredentialProvider`）和两张 V8 表；另验证同一工具同时被共享 client-credentials 与按用户 provider 声明时 `rejectSharedToolOverlap` 抛 `IllegalArgumentException`，不同工具则不抛。
- `OAuthUserConnectionApiTest`（1 个，真实 Spring HTTP + H2 + loopback OAuth server）：未带 bearer 的 authorize 返回 401；alice 的 authorize/complete 成功、bob 用 alice 的 state 返回 400；complete/list 响应不含 token；bob 的列表为空；state 重放 400；未知 provider 404；服务按用户解析出正确 access token、未知工具为空；revoke 后列表/凭据为空。
- `SchemaMigrationTest` 扩展：全新库与 schema 5→8 升级包含 `agentx_oauth_authorization_state`/`agentx_oauth_user_connection`，CURRENT_VERSION=8。
- 全量 `mvn test`：**262 个测试，258 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收跳过）。
