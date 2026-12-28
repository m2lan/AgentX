# ADR 0192：PostgreSQL 备份/恢复演练在当前树重验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0165](0165-postgres-backup-restore-drill-rerun.md)、[ADR 0191](0191-postgresql-acceptance-restored.md)

## 背景

Docker/WSL 已恢复，v0.191 重新通过 PostgreSQL 16 全量验收。v0.192 在同一当前代码树（v0.191，版本 bump 前实际 POM 0.191.0-SNAPSHOT）重新执行 v0.47/v0.165 的备份恢复演练，确认 schema 与所有 AgentX 表数据可恢复。

## 决策

- 运行 `./scripts/verify-postgres-backup-restore.ps1 -HostPort 55509 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：脚本启动一次性 `postgres:16-alpine` 容器 `agentx-pg-backup`，先 `verify-postgres.ps1 -KeepContainer` 跑全量实库 Maven，再 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore`，比较 schema version 与 13 张表逐表行数；finally 恢复 `MAVEN_ARGS` 并 `docker rm -f` 清理。
- 不修改生产/测试代码、迁移、assertion；这是恢复演练，不提供 down migration/PITR/生产定时备份。

## 验证

- 实库全量 **326 run / 326 pass / 0 failures / 0 errors / 0 skipped**（89+53+38+15+14+117）。
- `pg_dump completed` → `pg_restore completed`；`schema version after restore=12`；13 表计数一致：schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、tool_approval=0、quota_window=0、cost_window=0、oauth_authorization_state=0、oauth_user_connection=0、audit_siem_cursor=0、tool_approval_vote=0、schema_migration_history=12；输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`；`docker ps -a --filter name=agentx-pg-backup` 无残留；日志 `target/postgres-backup-restore-v0192.log`。
- 无代码改动，默认 Maven 仍 v0.190 **326/322/4 skipped**，Node/tsc **23/23**、tsc 0；v0.191 PG 实库验收 326/326 亦保持有效。
