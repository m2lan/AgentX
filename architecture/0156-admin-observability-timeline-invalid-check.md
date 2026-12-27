# ADR 0156：admin 观测脚本补时间线非法桶验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0145](0145-admin-audit-timeline.md)、[ADR 0147](0147-admin-observability-timeline-check.md)

## 背景

v0.151/0147 的真实 JAR 脚本只验证合法 `bucket=hour` 空桶响应；v0.156 补一个实际 HTTP 的 400 校验，覆盖时间线参数拒绝路径。

## 决策

- `scripts/verify-admin-observability.ps1` 在合法 timeline 断言后，以相同 admin header 与时间窗请求 `timeline?bucket=minute`；捕获 HTTP 状态并断言 400，输出 `adminAuditTimelineInvalidRejected=true`。
- 仍只输出安全摘要、finally 清理；不计 Maven 测试，无 Java/Node/生产代码改动。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.155.0-SNAPSHOT.jar`：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version=0.155.0-SNAPSHOT、`adminAuditTimelineInvalidRejected=true`，日志 `target/admin-observability-acceptance-v0156.log`。
- Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55497）适用，Node 仍 **23**。
