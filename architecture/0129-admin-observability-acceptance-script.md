# ADR 0129：admin 观测真服务验收脚本

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0121](0121-admin-application-info.md)、[ADR 0124](0124-admin-aggregate-health.md)、[ADR 0127](0127-prometheus-uptime.md)

## 背景

v0.121–v0.127 的 admin 观测端点仅有单元/控制器测试。v0.129 增加可重复的真实 JAR 验收脚本，验证打包 manifest 版本、数据库可达、Prometheus app 信息和 uptime。

## 决策

- 新增 `scripts/verify-admin-observability.ps1 -ServerJar <jar>`：从 JAR `META-INF/MANIFEST.MF` 读取 `Implementation-Version`；随机选 loopback 端口并用临时 SQLite、随机 admin key/signing secret 启动真实 JAR（设置 `AGENTX_RUNTIME=echo` 等测试环境变量），轮询 `/v1/admin/health`，断言：
  - `/v1/admin/health` 返回 `databaseReachable=true`；
  - `/v1/admin/info` 的 `version` 等于 JAR manifest 版本，`uptimeSeconds>=0` 且有 startedAt/checkedAt；
  - `/v1/admin/metrics/prometheus` 含 `agentx_app_info{version="<manifest>"} 1`、非负 `agentx_app_uptime_seconds` 与 `agentx_app_started_timestamp_seconds`；
  - 不带 admin key 请求 `/v1/admin/health` 得到 401。
- 输出固定安全摘要（`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version、databaseReachable、prometheusAppInfo、prometheusUptimeSeconds），不打印 admin key、签名 secret 或 DB 路径；finally 停止 java 进程并删除临时 SQLite（含 -shm/-wal）；日志写 `target/admin-observability-acceptance.{out,err}.log`。脚本不是 JUnit，不计入 Maven 计数。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.128.0-SNAPSHOT.jar`：输出 `ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.128.0-SNAPSHOT`、`databaseReachable=True`、`prometheusAppInfo=true`、`prometheusUptimeSeconds=1`，日志 `target/admin-observability-acceptance-v0129.log`（使用 0.128 JAR 构建、生产代码与 v0.128 相同）。
- Java/测试未改：Maven **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.127 生产代码），Node **23** 沿用；无 schema/迁移变更。
