# ADR 0016：embed token 签名密钥轮换

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0001](0001-foundation.md)（embed token 与服务端主体）

> v0.15 更新：新签发 token 改为 `v3.<keyId>.<payload>.<signature>`，payload 追加角色字段，见 [ADR 0017](0017-independent-approver-role-and-four-eyes.md)。`v2` token 仍按本文规则验证；key ring 与轮换流程不变。

## 背景

`EmbedTokenService` 原先只有一个 `signing-secret`，token 格式是 `v1.<payload>.<signature>`。更换 secret 会让所有尚未过期的 token（最长 TTL 3600 秒）立即失效；不换又无法在轮换后拒绝旧密钥签发的 token。上一版凭据委派解决了“凭据按用户取”，这一版补齐同一安全面里的签名密钥轮换。

## 决策

### 1. 命名密钥与验证 key ring

新增 `SigningKey`（`keyId` 与 `secret`）：

- `keyId` 仅允许 `[A-Za-z0-9_-]`、以字母或数字开头、最多 32 个字符；它是公开的 token 元数据，可以进入 token。
- `secret` 至少 32 UTF-8 字节；`SigningKey.toString()` 只输出 id，不输出 secret。
- 一个 `EmbedTokenService` 持有唯一 active key 和验证 key ring；active key 用于签发，`verification-keys` 只用于验证已有 token，永远不会用来签发。key id 在 active 与验证 key 之间必须唯一，重复即构造失败。
- 保留 `EmbedTokenService(String signingSecret, Clock clock)` 构造器：等价于 active id `k1` 加空验证环，便于宿主旧代码升级。

### 2. 新 token 带 key id，旧 token 仍可验证

- 新签发 token：`v2.<keyId>.<payload>.<signature>`，签名覆盖 `v2.<keyId>.<payload>`；payload 字段与原先完全一致（tenant、workspace、user、agent、scope、issuedEpoch、expiresEpoch），仍然对客户端不透明。
- 验证 `v2` token：先按 token 中的 `keyId` 在已配置的 key ring 中查找。未知 id 直接 `401 invalid/expired embed token`；**不会**用未知 id 去尝试整个 ring。验签与原有 payload/时间/主体校验不变。
- 兼容 `v1.<payload>.<signature>`：它没有 key id，验证时依次尝试 active 与所有 verification key。最大 TTL 一小时，所以升级和一次轮换期间的在途 token 不会掉线；把旧密钥从 key ring 删除后，这些旧 token 立即失效。新 token 一律不再发 `v1`。
- token 长度上限、base64url、严格字段数、`embed` scope、ID 字符集、过期时间与 `iat` 未来 60 秒容错的校验保持不变。token 仍是 HMAC-SHA256 无状态校验，没有撤销列表或存储。

### 3. 配置与轮换流程

`agentx.security` 绑定到 `SecurityProperties`（`PlatformConfiguration` 通过 `@EnableConfigurationProperties` 注册）：

```yaml
agentx:
  security:
    signing-secret: ${AGENTX_SIGNING_SECRET}
    signing-key-id: ${AGENTX_SIGNING_KEY_ID:k2}
    verification-keys:
      - id: k1
        secret: ${AGENTX_OLD_SIGNING_SECRET}
```

轮换步骤（需要重启或重新加载配置；配置仅在启动时读取）：

1. 把 `signing-secret` 设为新的随机 secret，`signing-key-id` 设为新的唯一 id（例如 `k2`）。新启动的实例只签发 `v2.k2.*`。
2. 把旧 secret 连同旧 id 放进 `verification-keys`，直到所有旧 token 超过最长 TTL（3600 秒）或已被认为失效；期间旧 v2 token 和旧 v1 token 都能通过验证。
3. 从 `verification-keys` 删除旧密钥并重启；旧的 `v1`/旧 key id token 立即无法验证。**不需要**改数据库 schema。

不设置 `signing-key-id` 时默认 `k1`，兼容现有只配置 `AGENTX_SIGNING_SECRET` 的部署。`verification-keys` 没有默认项；不配置时验证环只有 active key。

## 边界与非目标

- 这是启动时静态 key ring，不是 KMS/HSM：不支持自动轮换、密钥托管、JWKS、按 token 撤销、热加载或密钥版本审计。轮换由宿主运维完成。
- 删除 verification key 会撤销由该密钥签发的所有仍有效 token，因此应等最大 TTL 后操作，或接受这次主动撤销。
- 仍没有 token 撤销列表、refresh token、设备绑定或来源校验；密钥泄漏后只能轮换 secret 并尽快移除旧验证 key（旧 v1 token 会尝试环内所有密钥，环越大验证成本越高；不支持任意长的 key ring）。
- 管理员密钥 `X-AgentX-Admin-Key` 仍是引导凭据，不在这个轮换机制内。

## 验证

- `EmbedTokenServiceTest`（6 个既有 + 4 个新增，共 10 个）：旧 key 签发的 token 在轮换后仍验证通过、active 新 key 签发 `v2.k1.*`、移除旧验证 key 后旧 token 被拒绝、旧 `v1` 无 key id token 在任意环内 key 上兼容、未知 key id 被拒绝、重复 key id / 非法 key id / 短 secret 拒绝、`SigningKey.toString()` 不泄漏 secret。
- `EmbedTokenRotationConfigurationTest`（2 个）：`agentx.security` 正确绑定 active id 与 `verification-keys[0]`，`PlatformConfiguration.embedTokenService` 使用新 key ring 验证旧 token 并在移除旧 key 后拒绝它；只配置旧 secret 时默认 `k1` 且新 token 签发正常。
