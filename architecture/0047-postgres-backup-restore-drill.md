# ADR 0047：PostgreSQL 备份/恢复演练

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0010](0010-versioned-schema-migrations.md)

## 背景

PostgreSQL 16 的建库、V1–V8 迁移、并发和 HTTP 链路已经实测，但 README 仍把备份/恢复演练列为缺失项。用一次性 Docker 容器增加一个可重复的 `pg_dump` → `pg_restore` 验证，证明备份文件能恢复迁移后的 schema 与数据；这不是生产备份方案，也不提供回滚迁移。

## 决策

- 新增 `scripts/verify-postgres-backup-restore.ps1`：
  1. 校验 Docker；先删除同名一次性容器，再以 `verify-postgres.ps1 -KeepContainer` 在 `agentx-pg-backup`（默认 HostPort 55450）运行全量 PostgreSQL 实库验收，留下真实迁移/测试数据。
  2. `docker exec ... pg_dump -U agentx -d agentx_test -Fc -f /tmp/agentx_backup.dump`。
  3. 在同一容器创建全新数据库 `agentx_restore`，`pg_restore -U agentx -d agentx_restore --no-owner --exit-on-error`。
  4. 通过 `psql -At` 比较源/恢复库的 `agentx_schema_version.version` 与全部 10 个 AgentX 表（schema_version、session、run、run_event、run_idempotency、tool_approval、quota_window、cost_window、oauth_authorization_state、oauth_user_connection）的行数；任一不同立即失败。
  5. 打印恢复后的 schema 版本和表计数，成功输出 `POSTGRES BACKUP/RESTORE DRILL PASSED`；默认在 finally 删除容器，`-KeepContainer` 保留以便排查，并恢复 `MAVEN_ARGS`。
- 支持 `-MavenRepoLocal`、`-MavenSettings`（设为 `MAVEN_ARGS` 供嵌套 `verify-postgres.ps1` 使用）、`-ContainerName`、`-HostPort`、`-Image`；不修改 Maven 测试或生产代码，不增加 JUnit 计数。
- 安全边界：只操作脚本自己的临时容器名；不连接、不删除外部数据库/容器；仅本地容器内 socket（trust）执行 pg_dump/pg_restore，不写密码；无应用代码改动。

## 非目标与限制

- 不是 rollout/rollback 演练：迁移只有正向步骤；没有 down migration、checksum、时间点恢复（PITR）、跨主机恢复、备份保留策略或后台定时备份。
- 不验证恢复后应用进程再启动或长时间高并发 soak；只比较迁移版本和表行数。
- 恢复用的 `agentx_restore` 在容器清理时消失；不是可交付的备份文件。

## 验证

2026-12-25 在 Docker PostgreSQL 16 实跑成功：全量 **275 tests / 0 failures / 0 errors / 0 skipped** 后完成 `pg_dump -Fc`、`pg_restore`，schema 版本 8，恢复后 `agentx_session=1`、`agentx_run=1`、`agentx_run_event=7`、`agentx_run_idempotency=1`，全部 10 表行数一致；一次性容器已清理。默认 `mvn test` 仍为 **275 个测试，271 通过 / 0 failures / 0 errors / 4 skipped**。
