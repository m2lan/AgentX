# ADR 0096：admin key 验证环计数查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0068](0068-admin-key-rotation-verification.md)、[ADR 0094](0094-embed-signing-key-ring-status.md)

## 背景

管理员可配置额外旧 admin 验证 key 完成轮换，但无法通过 API 确认当前实例加载了多少 key。v0.96 增加只返回计数的只读查询（不暴露 key 值/摘要/id，不改 ACTIVE 语义）。

## 决策

- `AdminKeyVerifier` 添加 `acceptedKeyCount()`（active + 额外旧 key 总数）和 `verificationKeyCount()`（额外旧 key 数，size−1）；基于现有构造验证后的 `expectedDigests`，不返回 digest/key 内容。
- admin-key-only `GET /v1/admin/admin-keys`（不开放 CORS）返回 `AdminKeyRingView{acceptedKeyCount,verificationKeyCount}`；无/错 admin key 401；只读启动时 key ring，不新增/轮换/撤销/重载 key，不改常数时间校验/缺失 401 文案；无新表/迁移/事件。旧验证 key 仍与 active 拥有完整 admin 权限的既有语义不变。

## 验证

- `AdminKeyRingControllerTest`：使用合成的 active + 2 个旧测试 key 断言 3/2 计数和 null/错误 key 401。
- 默认 **312 run / 308 pass / 4 skipped**；Docker PostgreSQL 16 **312/312**（`-HostPort 55472`，容器已清理）。
