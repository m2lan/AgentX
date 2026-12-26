# ADR 0094：嵌入签名密钥环只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0008](0008-embed-tokens.md)

## 背景

嵌入 token 支持 active key + 旧 verification key 的静态轮换，但管理员无法通过 API 确认当前实例实际加载的 key id。v0.94 添加只读 key id 列表，帮助确认轮换配置是否生效（仍不做热加载/自动轮换）。

## 决策

- `EmbedTokenService` 添加 `activeKeyId()` 与 `verificationKeyIds()`（仅活跃 key id 与额外验证 key ids，按配置顺序且不含 active）；均为公开 token 元数据，不访问/返回 secret bytes，不改变签发/验证/key ring 校验语义。
- admin-key-only `GET /v1/admin/embed-keys`（不开放 CORS）返回 `EmbedSigningKeysView{activeKeyId, verificationKeyIds}`；只读当前内存 key ring，不签发/验证/轮换/重载/撤销、不返回 secret/token/admin key；无/错 admin key 401；无新表/迁移/事件。

## 验证

- `EmbedSigningKeysControllerTest`：使用合成签名字节构造 active `k2` + verification `k1`，断言只返回两个 key id、无 secret，以及无/错 admin key 401。
- 默认 **311 run / 307 pass / 4 skipped**；Docker PostgreSQL 16 **311/311**（`-HostPort 55471`，容器已清理）。
