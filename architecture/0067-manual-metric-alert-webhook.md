# ADR 0067：手动告警 webhook 投递

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0066](0066-metric-threshold-alert-evaluation.md)

## 背景

v0.66 只能拉取告警评估。v0.67 添加一个显式 admin 触发的手动 webhook 投递，把当前 `RuntimeAlertView` JSON 异步无，仅同步送到管理员配置的接收端；不引入调度器或告警存储。

## 决策

- 配置 `AlertWebhookProperties`（`agentx.alerts.webhook`：`enabled` 默认 false，`url`、`bearer-token`、`request-timeout-ms` 默认 5000）→ `AlertWebhookSettings` 校验：URL 绝对 http(s)、无 userinfo/query/fragment；timeout 100..60000；bearer token 非空白≤4096；toString 不含 token。配置非法仅在启用时启动失败。
- `AlertWebhookConfiguration` 仅在 `agentx.alerts.webhook.enabled=true` 时创建 `AlertWebhookDeliveryService`；`AdminAlertDeliveryController` 同条件注册，只有启用时 `POST /v1/admin/metrics/alerts/deliver` 存在，admin key，不可 CORS。
- 每次调用重新 `RuntimeAlertEvaluator.evaluate(clock)`；空 alerts 返回 `AlertDeliveryView(false,0)` 且不联系外部；非空用 ObjectMapper 序列化同一 `RuntimeAlertView`，`Content-Type: application/json`、`Accept: application/json`、可选 Bearer、`HttpClient` Java HTTP/1.1 不跟重定向、connect/request timeout、discard 响应体；2xx → `(true,N)`，非 2xx/IO/中断 → 固定 `PlatformException.internal("Alert webhook delivery failed")`，不回显上游 body。
- 请求线程同步、无调度/重试/队列/去重/历史/邮件/PagerDuty；调用方重试可能重复；不泄露用户/事件/参数。无 schema/新事件，不改 evaluator 或其它 metrics 语义。

## 验证

- `AlertWebhookDeliveryServiceTest`：本地 HttpServer 收到 `POST`+Bearer+JSON；解析 failed-runs alert 和 generatedAt；无告警不发请求；503 返回固定 500 且不泄露上游 body；非法 URL/缺少 url 拒绝。
- 默认 `mvn test`：**297 run / 293 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **297/297**（`-HostPort 55456`，容器已清理）。
