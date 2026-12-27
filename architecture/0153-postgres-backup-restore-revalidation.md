# ADR 0153：PostgreSQL 备份恢复演练重验

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0047](0047-postgres-backup-restore-drill.md)、[ADR 0148](0148-session-run-status-filter.md)

## 背景

自 v0.148 后生产代码未变化，但经历多轮测试/文档增量；v0.153 在一次性 PostgreSQL 16 容器上重新执行既有备份恢复脚本作为检查点，确认当前 schema V12、13 张 AgentX 表与行数恢复一致。无新生产代码/迁移。

## 决策

- 运行 `scripts/verify-postgres-backup-restore.ps1 -HostPort 55496 -MavenRepoLocal target\build-m2 -MavenSettings target\local-build-settings.xml`；脚本先执行完整 PostgreSQL 验收，再同容器 `pg_dump -Fc` → 新建 `agentx_restore` → `pg_restore`，比对版本与 13 表行数，finally 清理一次性容器并恢复 `MAVEN_ARGS`。
- 仍只属于恢复演练，不是 PITR/生产定时备份/down migration/零停机迁移；不增 JUnit 计数、不改迁移/生产代码。

## 验证

- 完整 PostgreSQL 16 验收 **326/326**，`PostgreSQL acceptance passed ...:55496/agentx_test`，随后 `pg_dump completed`、`pg_restore completed`、`schema version after restore=12`、`POSTGRES BACKUP/RESTORE DRILL PASSED`，日志 `target/postgres-backup-restore-v0153.log`。
- 恢复后 13 表行数：schema_version=1、session=1、run=1、run_event=7、run_idempotency=1、tool_approval=0、quota_window=0、cost_window=0、oauth_authorization_state=0、oauth_user_connection=0、audit_siem_cursor=0、tool_approval_vote=0、schema_migration_history=12。
