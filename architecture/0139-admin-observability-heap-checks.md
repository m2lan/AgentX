# ADR 0139：admin 观测脚本补 heap 与响应头验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0129](0129-admin-observability-acceptance-script.md)、[ADR 0138](0138-prometheus-jvm-heap.md)

## 背景

v0.129 的真实 JAR 验收脚本只检查 app_info/uptime/start timestamp；v0.138 新增 heap 指标后，需要真服务脚本同步覆盖 gauge 与响应头。

## 决策

- `scripts/verify-admin-observability.ps1` 抓取 Prometheus 响应时保存响应对象：断言 Content-Type 以 `text/plain` 开头、`Cache-Control` 含 `no-store`；正则断言 `agentx_jvm_heap_used_bytes` 是非负整数、`agentx_jvm_heap_max_bytes` 是正数（`[1-9]\d*`）。
- 输出增加 `prometheusJvmHeap=true` 与 `prometheusCacheControl=no-store`，仍只打印安全摘要，finally 停止服务和删除临时 SQLite；脚本不计 Maven 测试数，不改服务端/API/DB。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.138.0-SNAPSHOT.jar`：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.138.0-SNAPSHOT`、`databaseReachable=True`、`prometheusAppInfo=true`、`prometheusUptimeSeconds=1`、`prometheusJvmHeap=true`、`prometheusCacheControl=no-store`，日志 `target/admin-observability-acceptance-v0139.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.138 生产代码，端口 55491），Node 仍 **23**。
