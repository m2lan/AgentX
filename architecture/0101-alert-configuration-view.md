# ADR 0101：告警配置只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0067](0067-alert-webhook-delivery.md)、[ADR 0069](0069-alert-webhook-schedule.md)、[ADR 0091](0091-admin-limits-configuration.md)

## 背景

阈值与告警 webhook 的启用/调度配置只在配置文件里，管理员无法通过 API 确认当前部署值。v0.101 增加安全配置快照；不暴露 webhook URL/bearer token 或告警数据。

## 决策

- admin-key-only `GET /v1/admin/metrics/alerts/config`（不开放 CORS）读取 `AlertThresholdsProperties` 与 `AlertWebhookProperties`，返回 `AlertConfigurationView`：三个 nullable 阈值（null 关闭）、`webhookEnabled`、`webhookUrlConfigured`（仅布尔）、`webhookRequestTimeoutMs`、`webhookScheduleEnabled`、`webhookScheduleIntervalMs`。不调用 `toSettings()/scheduleInterval()`（不触发校验副作用），不触发评估/投递，不返回 URL/token/告警 payload，不改配置或阈值；无新表/迁移/事件；无/错 admin key 401。

## 验证

- `AlertConfigurationControllerTest`：阈值 null/数值、webhook enabled/urlConfigured/timeout/schedule 字段正确；未启用时对应布尔 false；无/错 admin key 401。
- 默认 **315 run / 311 pass / 4 skipped**；Docker PostgreSQL 16 **315/315**（`-HostPort 55475`，容器已清理）。
