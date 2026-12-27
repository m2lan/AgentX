# ADR 0166：Node 第二宿主 SDK 验收重跑

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0049](0049-embed-sdk-node-host-acceptance.md)、[ADR 0165](0165-postgres-backup-restore-revalidation.md)

## 背景

v0.148/v0.154/v0.157/v0.161 扩展了 SDK 的可选查询参数（run status、events after、session title、approval status）。虽 Node 单元和真实浏览器 smoke 已覆盖，仍需在第二技术栈 Node 宿主验收中确认当前打包服务与 SDK 端到端仍通过。

## 决策

- 使用 `mvn -DskipTests package` 生成的 `agentx-server-0.165.0-SNAPSHOT.jar` 运行 `scripts/verify-embed-sdk-acceptance.ps1`：脚本临时启动真实 Echo 服务与 SQLite，Node 宿主使用 admin API 签发短时 embed token 后仅用 `AgentXEmbedClient` 完成 createSession→startRun→streamRun(SSE)→waitForRun→listEvents；finally 停止服务/清理临时 DB。无生产代码改动。

## 验证

- `./scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.165.0-SNAPSHOT.jar`：`session=sess_52cca5e8f1ee4aed8cb5a9ec87ebb2c8`、`run=run_76bb4511601849b5aec76436302e07e0`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`，日志 `target/embed-sdk-acceptance-v0166.log`。
- 无 Java 测试变化：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node **23/23**。
