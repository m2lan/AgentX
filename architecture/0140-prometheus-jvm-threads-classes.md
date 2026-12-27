# ADR 0140：Prometheus JVM 线程与类加载指标

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0138](0138-prometheus-jvm-heap.md)

## 背景

v0.138 的 JVM heap gauge 只覆盖内存；线程与类加载的基线信号可帮助发现线程泄漏和类加载异常。v0.140 在同一应用信息分支增加三个 gauge。

## 决策

- `RuntimeMetricsPrometheus.render(..., Instant startedAt)` 的 startedAt 非空分支通过 `ManagementFactory.getThreadMXBean()` 输出 `agentx_jvm_threads_live`（`getThreadCount`）与 `agentx_jvm_threads_peak`（`getPeakThreadCount`），通过 `ClassLoadingMXBean` 输出 `agentx_jvm_classes_loaded`（`getLoadedClassCount`）；均为正整数 gauge。三参 render 仍不输出这些 JVM 指标。
- 仍 admin key/no-store/无 CORS，无新 DB 查询/表/迁移/事件；`AdminMetricsControllerTest` 增加三个 gauge 均为正整数的正则断言。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0140.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55492`，一次性容器已清理，日志 `target/postgres-acceptance-v0140.log`。Node 仍 **23** 测试；无 schema/迁移变更。
