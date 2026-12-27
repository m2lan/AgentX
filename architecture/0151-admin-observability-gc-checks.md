# ADR 0151：admin 观测脚本补 GC 指标验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0144](0144-prometheus-jvm-gc.md)、[ADR 0147](0147-admin-observability-timeline-check.md)

## 背景

v0.144 在 Prometheus 增加两个 JVM GC counter，Maven 单测有格式断言，但 admin 观测脚本尚未检查实际 JAR 抓取的文本。

## 决策

- `scripts/verify-admin-observability.ps1` 在 classes loaded 检查后新增：
  - `(?m)^agentx_jvm_gc_collections_total \d+$`（非负整数）
  - `(?m)^agentx_jvm_gc_collection_seconds_total \d+\.\d{3}$`（三位小数秒）
- 输出 `prometheusJvmGc=true`；仍只安全摘要/finally 清理，无 Java/Node/生产代码变化，不计 Maven 测试。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.150.0-SNAPSHOT.jar`：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、version=0.150.0-SNAPSHOT、`prometheusJvmGc=true`，日志 `target/admin-observability-acceptance-v0151.log`。
- Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.148 生产代码，端口 55495），Node 仍 **23**。
