# ADR 0138：Prometheus JVM heap 指标

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0127](0127-prometheus-uptime.md)

## 背景

v0.127 的 Prometheus 仅暴露应用版本/启动时间/uptime 与数据库聚合快照，缺少最基本的 JVM 堆使用信号。v0.138 增加两个即时 gauge。

## 决策

- `RuntimeMetricsPrometheus.render(..., Instant startedAt)` 在 startedAt 非空的应用信息分支中，读取当前进程 `Runtime`：`agentx_jvm_heap_used_bytes = max(0,totalMemory()-freeMemory)`，`agentx_jvm_heap_max_bytes = max(0,maxMemory)`。均为非负整数字节 gauge；三参 `render` 保持不输出这两个指标（兼容原快照渲染测试）。
- 仍复用 `GET /v1/admin/metrics/prometheus` admin key/no-store/-CORS 与 no store；无新 DB 查询/表/迁移/事件。`AdminMetricsControllerTest` 增加堆指标行存在与 max>0 的正则断言。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0138.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55491`，一次性容器已清理，日志 `target/postgres-acceptance-v0138.log`。Node 仍 **23** 测试；无 schema/迁移变更。
