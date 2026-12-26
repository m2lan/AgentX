# ADR 0127：Prometheus 应用启动时间与 uptime 指标

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0123](0123-prometheus-app-info.md)

## 背景

v0.123 输出 `agentx_app_info` 版本，但 Grafana 仍需知道实例启动时间与运行时长。v0.127 在 Prometheus 文本中增加两个 gauge。

## 决策

- `AdminMetricsController` 在构造时捕获 `Clock.instant()` 作为 `startedAt`（包内四参数构造器供确定性测试）；`prometheus` 调用 `RuntimeMetricsPrometheus.render(snapshot, now, version, startedAt)`。原有三参数 render 保持只输出 app_info 以兼容；四参数重载在 `agentx_app_info` 后增加：
  - `agentx_app_started_timestamp_seconds`：`BigDecimal.valueOf(startedAt.toEpochMilli(), 3).toPlainString()`（Unix 秒带毫秒）；
  - `agentx_app_uptime_seconds`：`max(0, Duration.between(startedAt, generatedAt).getSeconds())`。
- 仍 admin key、无 CORS、no-store；不新增数据库查询/表/迁移/事件，不改 `/v1/admin/info` 或 `/v1/admin/health`。`AdminMetricsControllerTest` scrape 测试使用 `startedAt=NOW-90s` 断言两指标；AdminMetricsController 公共三参构造器显式 `@Autowired`。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0127b.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55487`，一次性容器已清理，日志 `target/postgres-acceptance-v0127.log`。Node 仍 **23** 测试；无 schema/迁移变更。
