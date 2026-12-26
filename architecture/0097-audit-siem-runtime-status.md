# ADR 0097：SIEM 调度运行态只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0065](0065-siem-cursor-status-replay.md)、[ADR 0090](0090-mcp-refresh-status.md)

## 背景

现有 `GET /v1/admin/audit/siem` 展示 DB 游标/租约，但看不到调度器最近 tick 是否成功、投递多少行或失败类型。v0.97 增加内存运行态只读视图，不把内存状态描述为持久投递历史。

## 决策

- `AuditSiemScheduler` 增加 volatile 运行态字段与 `runtimeStatus()`（`AuditSiemRuntimeStatus`）：`lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastRows,lastLeaseSkipped`。`runOnce` 开始记录 attempt；未取得 DB 租约时置 `lastLeaseSkipped=true`；成功（含空页）记录 success/lastRows 并清 lastError；异常记录 failure/lastError（异常类名）后重抛/由既有 `runSafely` 记安全日志。未占用租约没有投递/失败。
- admin-key-only `GET /v1/admin/audit/siem/runtime`（不开放 CORS）返回 `AuditSiemRuntimeStatusView{scheduleEnabled,schedulerPresent,lastAttemptAt,lastSuccessAt,lastFailureAt,lastError,lastRows,lastLeaseSkipped}`；调度器不存在时 `schedulerPresent=false`、其余空/0。只读内存态，不执行 tick、不调用 webhook、不返回 webhook URL/bearer/审计行；无新表/迁移/事件，不改变 v0.45/v0.53/v0.65 投递/租约/游标/重放语义。

## 验证

- `AuditSiemSchedulerTest` 增加成功/失败/租约跳过后的 runtime 状态断言；`AuditSiemRuntimeControllerTest` 增加管理员鉴权及 scheduler 不存在时的空视图。
- 默认 **313 run / 309 pass / 4 skipped**；Docker PostgreSQL 16 **313/313**（`-HostPort 55473`，容器已清理）。
