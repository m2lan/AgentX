# ADR 0141：admin 观测脚本补线程/类加载验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0139](0139-admin-observability-heap-checks.md)、[ADR 0140](0140-prometheus-jvm-threads-classes.md)

## 背景

v0.140 新增 JVM 线程与类加载 gauge；v0.129/v0.139 的真实 JAR 验收脚本尚未覆盖。v0.141 将三个 gauge 加入同一安全摘要验收。

## 决策

- `scripts/verify-admin-observability.ps1` 增加正则断言：`agentx_jvm_threads_live`、`agentx_jvm_threads_peak`、`agentx_jvm_classes_loaded` 必须是正整数（`[1-9]\d*`）；仍保留原有 heap/Content-Type/no-store 检查。
- 输出增加 `prometheusJvmThreads=true`、`prometheusJvmClasses=true`，只打印安全摘要；finally 仍停止服务并删除临时 SQLite。脚本不计 Maven 测试，不改服务端/API/DB。

## 验证

- `./scripts/verify-admin-observability.ps1 -ServerJar agentx-server\target\agentx-server-0.140.0-SNAPSHOT.jar`：`ADMIN OBSERVABILITY ACCEPTANCE PASSED`、`version=0.140.0-SNAPSHOT`、`databaseReachable=True`、`prometheusAppInfo=true`、`prometheusUptimeSeconds=1`、`prometheusJvmHeap=true`、`prometheusJvmThreads=true`、`prometheusJvmClasses=true`、`prometheusCacheControl=no-store`，日志 `target/admin-observability-acceptance-v0141.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.140 生产代码，端口 55492），Node 仍 **23**。
