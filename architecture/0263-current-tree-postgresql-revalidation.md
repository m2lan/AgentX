# ADR 0263：当前树 PostgreSQL 16 实库复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0241](0241-current-tree-postgresql-revalidation.md)、[ADR 0262](0262-sdk-type-declaration-jsdoc-sync.md)

## 背景与决策

v0.241 后当前树有大量嵌入 SDK/文档与 POM 版本推进，但 PostgreSQL profile 仍应在当前 v0.262 树重跑，确认 JDBC 全量验收、迁移/租约/审批等实库测试与 POM 均仍通过。

运行：
```powershell
.\scripts\verify-postgres.ps1 -HostPort 55527 -MavenRepoLocal 'target\build-m2'
```
结果：退出 0，默认与 PostgreSQL profile 合计 **329 run / 0 failures / 0 errors / 0 skipped**；`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55527/agentx_test`，Maven reactor BUILD SUCCESS（0.262.0-SNAPSHOT）。脚本 finally 删除一次性 `agentx-pg-verify` 容器；复查 `docker ps` 无该容器残留。日志 `target/postgres-acceptance-v0263.log`。

## 验证

- 本轮不改代码/测试；Node SDK 沿用 v0.262 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**（4 个 PG profile 跳过在实库运行时全部执行）；浏览器沿用 v0.260 当前树新 JAR 双浏览器日志。该复验是 PostgreSQL 16 一次性容器，不是生产数据库/长时高并发/回滚/零停机验收。
