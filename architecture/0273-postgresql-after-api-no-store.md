# ADR 0273：API no-store 后 PostgreSQL 16 实库复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0270](0270-server-api-no-store.md)、[ADR 0263](0263-current-tree-postgresql-revalidation.md)

## 背景与决策

v0.270 为 `/v1/**` 新增 `WebMvcConfigurer`/interceptor（no-store 响应头），v0.271 已有当前 JAR 双浏览器验收；需在当前 v0.272 树重跑 PostgreSQL 16 实库全量迁移/JDBC/运行验收，确认 Spring 配置/应用上下文在 PG profile 下正常装配，所有 329 测试零跳过通过。

命令：`.\scripts\verify-postgres.ps1 -HostPort 55529 -MavenRepoLocal 'target\build-m2'`。结果 exit 0：**329 run / 0 failures / 0 errors / 0 skipped**，Maven reactor BUILD SUCCESS（0.272.0-SNAPSHOT），`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55529/agentx_test`；脚本 finally 删除一次性 `agentx-pg-verify` 容器，复查 `docker ps` 无该容器。日志 `target/postgres-acceptance-v0273.log`。

## 验证

- 本轮不改代码/测试；Node 沿用 v0.272 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.270 当前树 **329/325/4 skipped**（4 个 PG profile 跳过在实库运行时全部执行）；浏览器沿用 v0.271 当前树 no-store 双浏览器日志。该复验是 PostgreSQL 16 一次性容器，不是生产数据库/长时高并发/回滚/零停机验收。
