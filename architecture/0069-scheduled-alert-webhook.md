# ADR 0069：定时告警 webhook 调度

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0067](0067-manual-metric-alert-webhook.md)

## 背景

v0.67 的告警投递只能由 admin 手动触发。v0.69 增加可选单线程固定延迟调度，让运维无需外部钩子即可周期发送当前 `RuntimeAlertView`；仍不是可靠事件队列。

## 决策

- `AlertWebhookProperties` 增加 `Schedule(enabled=false, intervalMs=60000)`（`agentx.alerts.webhook.schedule.*`）；`scheduleInterval()` 校验 1000..86400000 ms，非法抛 `IllegalArgumentException`。调度只在 `agentx.alerts.webhook.enabled=true` 时由 `AlertWebhookConfiguration` 注册 `AlertWebhookScheduler`（`@Bean(initMethod=start,destroyMethod=close)`，`@ConditionalOnProperty` schedule enabled）；缺 webhook enabled 时 Bean 依赖启动失败。
- `AlertWebhookScheduler` 单 daemon 线程 `ScheduledExecutorService.scheduleWithFixedDelay`，每 tick 调用同一 `AlertWebhookDeliveryService.deliver()`：重新评估、空 alerts 不发 POST、非空同步 POST；异常只记录安全摘要（类名）并让下一 tick 重试，不终止线程；`close` 设置 started=false 并 `shutdownNow`。重复 start 幂等。
- 无去重、无持久队列/历史/重试次数保证：持续告警每 tick 都可能重复，重启后重新开始；手动 `POST /v1/admin/metrics/alerts/deliver` 和调度相互独立。无新增 HTTP 路由/表/迁移/事件，且调度仍只发送 `RuntimeAlertView` 聚合计数。

## 验证

- `AlertWebhookDeliveryServiceTest` 第二测试：503 时 `tick` 不抛，状态改 204 后下一 tick 成功（2 个请求）；间隔<1000 拒绝。
- 默认 `mvn test`：**299 run / 295 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **299/299**（`-HostPort 55458`，一次性容器已清理）。
