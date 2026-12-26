# ADR 0124：admin 聚合健康端点

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0108](0108-admin-database-health.md)、[ADR 0123](0123-prometheus-app-info.md)

## 背景

运维需要一次 admin-key 请求同时确认数据库可达性和当前构建版本，避免分别调用 `/v1/admin/health/database` 与 `/v1/admin/info`。v0.124 增加聚合只读健康端点，保留原端点。

## 决策

- 新 admin-key-only `GET /v1/admin/health`（不开放 CORS，缺失/错误 key 401）返回 `AdminHealthView{databaseReachable,version,checkedAt}`；可达 200，不可达 503。`AdminDatabaseHealthController.probe(DataSource)` 提取为包内静态方法，供数据库专用端点与聚合端点共用同一只读 `SELECT 1` 探测；失败只返回 `databaseReachable=false`，不暴露驱动、异常、连接串或凭据。`version` 复用 `ApplicationBuildInfo.version()`，`checkedAt` 为 Clock 时刻。
- 不写库/不新增表/迁移/事件；不替代进程存活探测、数据库专用端点或外部 SLA 监控。新 `AdminHealthControllerTest` 用 H2 up/down 数据源覆盖 200/503、字段映射与 401。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（新增 1 个测试），日志 `target/maven-test-v0124.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55486`，一次性容器已清理，日志 `target/postgres-acceptance-v0124.log`。Node 仍 **23** 测试；无 schema/迁移变更。
