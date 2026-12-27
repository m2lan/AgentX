# ADR 0147：admin 观测脚本补时间线验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0142](0142-admin-observability-audit-checks.md)、[ADR 0145](0145-admin-audit-timeline.md)

## 背景

v0.145 新增 admin 时间线接口，v0.146 补了服务测试；v0.147 在真实 JAR 临时服务上的空数据库验收中加入该 endpoint 的 HTTP 响应检查。

## 决策

- `scripts/verify-admin-observability.ps1` 在既有 list/summary/export 检查后请求 `GET /v1/admin/audit/tool-calls/timeline?bucket=hour&from=...&to=...`（同一当前 UTC `[-1h,+1h)` 窗口），断言 `bucket=hour`、`from`/`to` 非空且 `buckets` 为空数组；输出 `adminAuditTimeline=true`。
- 仍只安全摘要、finally 停止服务并删除临时 SQLite；脚本不计 Maven 测试，无 Java/Node/生产代码改动。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.146.0-SNAPSHOT.jar`：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.146.0-SNAPSHOT`、`adminAuditTimeline=true`，日志 `target/admin-observability-acceptance-v0147.log`。
- Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.145 生产代码，端口 55494），Node 仍 **23**。
