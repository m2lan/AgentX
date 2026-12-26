# ADR 0100：告警 webhook 调度运行态只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0067](0067-alert-webhook-delivery.md)、[ADR 0069](0069-alert-webhook-schedule.md)、[ADR 0097](0097-audit-siem-runtime-status.md)

## 背景

告警 webhook 有手动投递与可选定时间隔，但管理员看不到调度器最近 tick 是否成功、投递了几条告警。v0.100 增加内存运行态只读视图，延续 SIEM/MCP 状态模式，不把内存态称为持久历史。

## 决策

- `AlertWebhookScheduler` 增加 Clock 注入（保留 2 参兼容构造器）与 volatile `runtimeStatus()`（`AlertWebhookRuntimeStatus`）：tick 开始记 `lastAttemptAt`；`delivery.deliver()` 成功记 `lastSuccessAt/lastDelivered/lastAlerts` 并清 `lastError`；异常记 `lastFailureAt/lastError`（异常类名）后既有的安全日志保留。成功含 `AlertDeliveryView{delivered:false,alerts:0}`（无 firing 告警）。
- admin-key-only `GET /v1/admin/metrics/alerts/runtime`（不开放 CORS）返回 `AlertWebhookRuntimeStatusView{webhookEnabled,scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastDelivered,lastAlerts}`；调度器不存在时 present=false/其余 null/false/0。只读内存态，不触发 deliver、不调用 webhook、不返回 URL/token/告警 payload；无新表/迁移/事件，不改变手动/定时投递、阈值评估或可能重复的语义。

## 验证

- `AlertWebhookDeliveryServiceTest.schedulerTickSwallowsDeliveryFailureAndCanRetryOnTheNextTick` 增加失败/成功后的 runtime 状态断言。
- `AlertWebhookRuntimeControllerTest` 验证管理员鉴权与 scheduler 不存在时的空视图。
- 默认 **314 run / 310 pass / 4 skipped**；Docker PostgreSQL 16 **314/314**（`-HostPort 55474`，容器已清理）。
