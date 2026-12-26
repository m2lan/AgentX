# ADR 0068：admin key 轮换验证列表

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0016](0016-embed-token-signing-key-rotation.md)

## 背景

平台 admin API 只有单一 `agentx.security.admin-key`；更换 key 需要同时停用旧 key，不能无停机轮换。v0.68 增加可选旧 key 验证列表，不改 admin 授权模型。

## 决策

- 新配置 `agentx.security.admin-verification-keys`（`AGENTX_ADMIN_VERIFICATION_KEYS`，逗号分隔）：可选接受旧 admin key；空白项忽略，每项至少 24 字符，不能与 active 或其它项重复，非法配置启动失败。`agentx.security.admin-key` 仍必需且是当前 key。
- `AdminKeyVerifier` 保存 active+旧 key 的 SHA-256 摘要列表；`requireValid` 对全部摘要做 `MessageDigest.isEqual` 后聚合结果，不提前返回；缺失/不匹配文案仍 `Missing admin credential`/`Invalid admin credential` 401。key 不出现在异常/toString/日志。
- 旧 key 一旦列出，对所有 admin API 拥有与 active 相同的访问权；它不是只读/更小权限 key。轮换顺序：配置新 active + 旧 verification → 重启 → 更新调用方 → 移除旧项 → 重启撤销旧 key。无热更新、KMS、自动轮换、按角色管理员或在线撤销；没有 token 撤销列表。
- 保留单参 `AdminKeyVerifier(String)` 给现有测试/手动构造；Spring 使用 `@Autowired` 的两参 `@Value` 构造器。`application.yml` 提供 env 占位。

## 验证

- 新 `AdminKeyVerifierTest`：active 与旧验证 key 均可访问；未知 key 固定 401；移除旧 key 后旧 key 立即 401；过短/重复配置 `IllegalArgumentException`。
- 默认 `mvn test`：**298 run / 294 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **298/298**（`-HostPort 55457`）。无 schema 变更。
