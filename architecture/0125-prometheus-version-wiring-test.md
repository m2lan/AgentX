# ADR 0125：Prometheus 版本指标接线测试

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0123](0123-prometheus-app-info.md)

## 背景

v0.123 的渲染测试直接传入版本，尚不能证明 `AdminMetricsController` 确实把 `ApplicationBuildInfo.version()` 传给渲染器。v0.125 在控制器测试中补充端到端接线断言。

## 决策

- 在 `AdminMetricsControllerTest.prometheusScrapeUsesTheSameAdminKeyAndRendersPointInTimeGauges` 中增加断言：响应体包含 `agentx_app_info{version="<ApplicationBuildInfo.version()>"} 1\n`。不改生产代码、API、配置、数据库或其它测试语义。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0125.log`。生产代码与 v0.124 相同，PostgreSQL 16 的 **326/326**（`-HostPort 55486`，`target/postgres-acceptance-v0124.log`）仍适用；Node 23 测试不变。
