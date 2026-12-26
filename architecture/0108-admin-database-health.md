# ADR 0108：admin 数据库健康检查

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0051](0051-admin-metrics.md)、[ADR 0107](0107-oauth-token-cache-status.md)

## 背景

现有 admin 指标快照在查询失败时才会暴露数据库问题，没有低成本只读连通性探测。v0.108 增加 admin-key 健康检查，供运维在保持 admin 鉴权的前提下验证数据库可达。

## 决策

- admin-key-only `GET /v1/admin/health/database`（不开放 CORS）从注入 DataSource 取得连接并执行 `SELECT 1`（`ResultSet.next() && getInt(1)==1`），成功 200、任何 JDBC/Runtime 失败 503，返回 `DatabaseHealthView{reachable,checkedAt}`（Clock）；失败不返回驱动/异常/连接串/凭据。只读，无写操作/新表/迁移/事件；不替代进程健康检查、Prometheus 指标或 SLA 监控。

## 验证

- `AdminDatabaseHealthControllerTest`：H2 正常连接 200、down DataSource 503 + reachable=false、固定 Clock 的 checkedAt、无/错 admin key 401。
- 默认 **319 run / 315 pass / 4 skipped**；Docker PostgreSQL 16 **319/319**（`-HostPort 55479`，容器已清理）。
