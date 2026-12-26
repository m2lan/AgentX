# ADR 0091：管理员配额配置只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0043](0043-quota-usage-query.md)、[ADR 0044](0044-quota-overrides.md)

## 背景

配额基础窗口/限额与按主体覆盖仅能通过配置文件核对，管理员无法通过 API 查看当前部署采用了哪些配置。v0.91 增加只读配置快照，帮助运维/排障时不暴露当前用量或调用者身份。

## 决策

- admin-key-only `GET /v1/admin/limits`（不开放 CORS）返回 `AdminLimitsView`：
  - `base.runStarts{max,windowSeconds}`
  - `base.tokens{max,windowHours}`
  - `base.cost{max,windowHours}`
  - `currency`（当前配置的功能币种）
  - 配置顺序的 `overrides[{tenantId,workspaceId,agentId,externalUserId,maxRunStarts,maxTokens,maxCost}]`，null 表示该 scope 维度未约束或该项限额继承基础值。
- 直接读取启动时绑定的 `RunLimitPolicy`、`QuotaLimitOverridesProperties.toOverrides()` 与 `ModelCostEstimator.currency()`，并经 `AdminKeyVerifier` 鉴权。只读配置；不做匹配/优先级计算、不查询或返回当前窗口用量、用户标识/token、审计或计数，不修改/重置配额。无/错 admin key 401；不新增表/迁移/事件/持久状态；无 CORS 放宽。

## 验证

- `AdminLimitsControllerTest`：admin key 调用返回基础窗口/限额/币种/override 字段与 null 继承值；无/错 key 401。
- 默认 **310 run / 306 pass / 4 skipped**；Docker PostgreSQL 16 **310/310**（`-HostPort 55469`，容器已清理）。
