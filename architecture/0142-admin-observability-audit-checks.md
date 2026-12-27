# ADR 0142：admin 观测脚本补全局审计端点验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0129](0129-admin-observability-acceptance-script.md)、[ADR 0132](0132-admin-audit-list.md)、[ADR 0133](0133-admin-audit-export.md)

## 背景

v0.132/v0.133 的 admin 全局审计端点已有 JUnit/controller 测试，但真实 JAR 验收脚本尚未实际请求它们。v0.142 在全新临时数据库上验证 admin key 才能访问、空数据集响应与安全导出。

## 决策

- `scripts/verify-admin-observability.ps1` 在既有 Prometheus 检查后：
  - 用 admin header 请求 `GET /v1/admin/audit/tool-calls`，断言响应体 trim 后为 `[]`；
  - 以当前时间的 `[−1h,+1h)` ISO-8601 UTC 窗口请求 `GET /v1/admin/audit/tool-calls/summary`，断言 `totalEvents=0`；
  - 请求 `/v1/admin/audit/tool-calls/export?format=csv&from=...&to=...`，断言 Content-Type 以 `text/csv` 开头且内容以安全 CSV 头 `runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt` 开头。
- 输出增加 `adminAuditListed=true`、`adminAuditSummarized=true`、`adminAuditExported=true`，仍只安全摘要/finally 清理；脚本不计 Maven 测试，无 Java/Node/生产代码改动。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.141.0-SNAPSHOT.jar`：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.141.0-SNAPSHOT`、`adminAuditListed=true`、`adminAuditSummarized=true`、`adminAuditExported=true`，日志 `target/admin-observability-acceptance-v0142.log`。
- Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.140 生产代码，端口 55492），Node 仍 **23**。
