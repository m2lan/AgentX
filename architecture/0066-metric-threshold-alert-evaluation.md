# ADR 0066：指标阈值告警评估

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0051](0051-runtime-metrics-snapshot.md)、[ADR 0054](0054-prometheus-metrics-endpoint.md)

## 背景

运维指标快照和 Prometheus 拉取已有，但平台没有把聚合计数与阈值比较的显式结果。v0.66 增加 admin-only 拉取式阈值评估，仍不引入时序库或推送告警。

## 决策

- 新配置 `agentx.alerts.failed-runs-threshold`、`failed-tool-events-threshold`、`pending-approvals-threshold`（`AlertThresholdsProperties`）；null/省略关闭该规则，非负整数有效，负数启动失败，0 表示大于 0 即触发。规则按 `value > threshold` 比较（等于不触发）。
- `RuntimeAlertEvaluator` 每次由 `RuntimeMetricsStore.snapshot()` 取新快照，分别读 `runsByStatus["failed"]`、`toolEventsByType["tool.call.failed"]`、`approvalsByStatus["pending"]`；返回 `RuntimeAlertView(generatedAt, alerts[])`，每项 `RuntimeAlertRuleView(name,value,threshold)`，按 failed-runs、failed-tool-events、pending-approvals 顺序。
- `GET /v1/admin/metrics/alerts` 仅 `X-AgentX-Admin-Key`（不开放 CORS），返回200。无用户身份、事件行、参数、历史、通知结果；它是请求时点评估，不存告警历史、不主动 webhook/邮件、不是供应商账单。
- 无 schema 迁移、无新事件、不改变已有 `/metrics` 和 `/metrics/prometheus` 语义。`RuntimeAlertConfiguration` 启用 properties/evaluator bean。

## 验证

- `RuntimeAlertEvaluatorTest`：2 条超阈规则进入结果、等于阈值不触发、admin-only、负数启动失败。
- 默认 `mvn test`：**296 run / 292 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **296/296**（`-HostPort 55455`）。
