# ADR 0123：Prometheus 应用版本信息指标

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0054](0054-prometheus-metrics-scrape.md)、[ADR 0121](0121-admin-application-info.md)

## 背景

v0.121 的 admin `/v1/admin/info` 已可读取 JAR manifest 版本，但 Prometheus 无法直接知道实例版本。v0.123 在既有 Prometheus 文本输出中增加 `agentx_app_info`。

## 决策

- 抽出包内 `ApplicationBuildInfo.version()`：读取 `Package.getImplementationVersion()`，null/空白固定 `unknown`；`AdminApplicationInfoController` 与 `AdminMetricsController` 共用，避免版本来源分叉。
- `RuntimeMetricsPrometheus.render(snapshot, generatedAt, applicationVersion)` 增加 `# HELP/# TYPE agentx_app_info gauge` 和 `agentx_app_info{version="..."} 1`，复用既有 `escapeLabelValue`；旧两参重载保留并默认 `unknown`。输出位置在 `agentx_oauth_state_rows` 后、生成时间戳前；无新 DB 查询、表、迁移、事件或 API 权限变化（仍 admin key、无 CORS、no-store）。
- `RuntimeMetricsPrometheusTest` 验证 `0.123.0-SNAPSHOT` 样本输出；`AdminMetricsController` 传入 manifest version。

## 验证

- 默认 `mvn test`：**325 run / 321 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0123.log`。
- Docker PostgreSQL 16 全量：**325/325**，`-HostPort 55485`，一次性容器已清理，日志 `target/postgres-acceptance-v0123.log`。Node 仍 **23** 测试；无 schema/迁移变更。
