# ADR 0054：Prometheus 指标抓取端点

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0051](0051-admin-metrics-snapshot.md)

## 背景

v0.51 提供 admin-key JSON 运维快照，但 Prometheus 只能抓取 text exposition。v0.54 增加同快照的文本渲染端点，让部署方的 Prometheus 服务端通过定期 scrape 形成时间序列；平台本身仍不保存历史指标。

## 决策

- 在 `AdminMetricsController` 增加 `GET /v1/admin/metrics/prometheus`，要求与 JSON 快照相同的 `X-AgentX-Admin-Key`；不是 embed token，也不开放浏览器 CORS。
- 每次 scrape 调用同一个 `RuntimeMetricsStore.snapshot()`（不缓存、不新增存储），`RuntimeMetricsPrometheus.render(snapshot, Instant.now(clock))` 输出 `text/plain; version=0.0.4; charset=utf-8`，并带 `Cache-Control: no-store`。
- 指标名称（均为当前快照的 gauge/counter-style 值，不是历史 rate）：
  - `agentx_runs{status}`、`agentx_tool_events{event_type}`、`agentx_approvals{status}`；
  - `agentx_sessions`、`agentx_run_starts_used_total`、`agentx_tokens_used_total`、`agentx_cost_used_total{currency}`；
  - `agentx_quota_window_rows`、`agentx_oauth_connections`、`agentx_oauth_state_rows`；
  - `agentx_metrics_generated_timestamp_seconds`。
- 每个 family 带固定的 `# HELP`/`# TYPE`；labels 值必须转义反斜杠、双引号、换行，keys 以 `TreeMap` 排序保证输出稳定；`agentx_cost_used_total` 用 `BigDecimal.toPlainString()` 保留精度；时间戳用毫秒精度转秒。
- 只输出聚合计数/求和；不含用户 ID、事件行、工具参数/结果、模型文本、token、webhook 配置/秘密。快照口径、授权、过滤、数据库 schema 与 v0.51 完全不变；无新表/迁移。
- 不新增 Prometheus 依赖、服务端存储、rate 计算、告警规则或主动推送；由外部 Prometheus 服务端负责 scrape 与时间序列存储。没有真实 Prometheus 服务端抓取验收。

## 验证

- `RuntimeMetricsPrometheusTest`（1）：HELP/TYPE、样本值、keys 排序、标签值转义（引号/反斜杠/换行）、成本精度、生成时间戳。
- `AdminMetricsControllerTest`（2）：原 JSON 快照 + Prometheus 无/错误 admin key 的 401 行为、内容类型、样本与 `generatedAt`。
- 默认 `mvn test`：**285 run / 281 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**285/285 通过**（`-HostPort 55446`，一次性容器已清理）。无数据库迁移，schema 仍为 **9**。
