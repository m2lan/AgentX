# ADR 0264：当前树 PostgreSQL 备份/恢复演练

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0047](0047-postgresql-backup-restore.md)、[ADR 0263](0263-current-tree-postgresql-revalidation.md)

## 背景与决策

v0.263 已在当前树完成 PostgreSQL 16 实库全量验收；本轮再运行真实 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore` 的一次性容器恢复演练，确认 13 张 AgentX 表的数据与 schema 版本可恢复。命令：
```powershell
.\scripts\verify-postgres-backup-restore.ps1 -HostPort 55528 -MavenRepoLocal 'target\build-m2' -MavenSettings 'target\local-build-settings.xml'
```
结果为 exit 0，日志 `target/postgres-backup-restore-v0264.log`：全量实库测试 **329 run / 0 failures / 0 errors / 0 skipped**，`PostgreSQL acceptance passed`，`pg_dump completed.`、`pg_restore completed.`，`schema version after restore=12`，13 个 AgentX 表行数一致（schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、其余审批/配额/成本/OAuth/SIEM/vote=0、migration_history=12），输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`；一次性 `agentx-pg-backup`（及 `agentx-pg-verify`）容器已清理，`docker ps` 无残留。

## 验证

- 这是恢复演练，不是 down migration、PITR、生产定时备份、回滚验证或零停机验收；不修改旧迁移/生产代码/测试计数。
- 本轮不改代码/测试；Node SDK 沿用 v0.262 **25/25**/tsc 0；默认 SQLite Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；浏览器沿用 v0.260 当前树新 JAR 双浏览器日志。
