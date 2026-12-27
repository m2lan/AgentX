# ADR 0165：PostgreSQL 备份恢复演练再次重验

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0153](0153-postgres-backup-restore-revalidation.md)、[ADR 0161](0161-approval-list-status-filter.md)

## 背景

v0.153 之后新增 session title、events after、approval status 等只读服务/Controller/SDK 增量及文档同步；schema 仍未变。v0.165 在当前生产代码上再次运行既有备份恢复演练作为检查点。

## 决策

- 运行 `scripts/verify-postgres-backup-restore.ps1 -HostPort 55500 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`：当前生产代码 PostgreSQL 16 全量验收后，同容器 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore`，比较 schema 版本与 13 表行数，finally 清理容器并恢复 `MAVEN_ARGS`。
- 仍仅为恢复演练，不是 PITR/生产定时备份/down migration/零停机迁移；不增 JUnit 计数、不改生产代码/迁移。

## 验证

- PostgreSQL 16 验收 **326/326**，`PostgreSQL acceptance passed ...:55500/agentx_test`，`pg_dump completed`、`pg_restore completed`、`schema version after restore=12`、`POSTGRES BACKUP/RESTORE DRILL PASSED`，日志 `target/postgres-backup-restore-v0165.log`。
- 恢复后 13 表行数：schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、tool_approval=0、quota_window=0、cost_window=0、oauth_authorization_state=0、oauth_user_connection=0、audit_siem_cursor=0、tool_approval_vote=0、schema_migration_history=12。
