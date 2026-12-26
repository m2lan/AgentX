# ADR 0110：SIEM 调度配置只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0053](0053-siem-automatic-schedule.md)、[ADR 0065](0065-siem-status-replay.md)、[ADR 0102](0102-mcp-schedule-configuration-view.md)

## 背景

SIEM 状态/运行态接口显示 enabled/cursor/lease 与最近 tick，管理员仍无法确认调度的 interval/max-rows/timeout 及 scope 是否已配置。v0.110 增加只读配置视图，scope ID/URL/token 仅以布尔表示。

## 决策

- admin-key-only `GET /v1/admin/audit/siem/schedule`（不开放 CORS）从 Environment 读取 enabled、schedule.enabled、interval-ms（默认 60000）、max-rows（默认 1000）、request-timeout-ms（默认 5000）与各 URL/scope 是否存在，并通过 ObjectProvider<AuditSiemScheduler> 返回 schedulerPresent，形成 `AuditSiemScheduleView`。不返回 webhook URL/token 或 tenant/workspace/agent ID，不触发投递/修改调度；无表/迁移/事件，无/错 admin key 401。

## 验证

- `AuditSiemRuntimeControllerTest` 增加显式属性/缺省值与 401 断言。
- 默认 **321 run / 317 pass / 4 skipped**；Docker PostgreSQL 16 **321/321**（`-HostPort 55481`，容器已清理）。
