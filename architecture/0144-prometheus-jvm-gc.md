# ADR 0144：Prometheus JVM GC 指标

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0140](0140-prometheus-jvm-threads-classes.md)

## 背景

已有 JVM heap/线程/类加载 gauge，但缺少垃圾回收次数与耗时。v0.144 在同一应用信息分支增加两个 counter。

## 决策

- `RuntimeMetricsPrometheus.render(..., Instant startedAt)` 的 startedAt 非空分支遍历 `ManagementFactory.getGarbageCollectorMXBeans()`，将每个 bean 的 `getCollectionCount()` / `getCollectionTime()` 的负值视为 0 后求和：
  - `agentx_jvm_gc_collections_total`：累计回收次数，整数 counter；
  - `agentx_jvm_gc_collection_seconds_total`：累计回收耗时，`BigDecimal.valueOf(totalMillis,3)` 的 3 位小数秒 counter。
- 三参 render 仍不输出这些 JVM 指标；仍 admin key/no-store/无 CORS，无新 DB 查询/表/迁移/事件。`AdminMetricsControllerTest` 增加两个带 HELP/TYPE 的 counter 行匹配与值格式断言（collection count 非负整数、seconds 为 3 位小数）。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0144.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55493`，一次性容器已清理，日志 `target/postgres-acceptance-v0144.log`。Node 仍 **23** 测试；无 schema/迁移变更。
