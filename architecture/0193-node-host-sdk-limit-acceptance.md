# ADR 0193：Node 第二宿主 SDK limit 查询验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0186](0186-run-approvals-limit.md)、[ADR 0183](0183-run-events-limit.md)、[ADR 0181](0181-node-host-sdk-acceptance-rerun-after-chat-changes.md)

## 背景

v0.183/0.186 增加了 events/run approvals 的 optional limit，SDK 类型与 Node 单测已覆盖，真实浏览器也进行了空/边界检查。v0.193 扩展 Node 第二技术栈宿主验收，确认 Node 宿主在真实 Echo run 上通过 SDK 查询 limit 正常工作。

## 决策

- `embed-sdk/acceptance/node-host.mjs` 在既有 SSE→waitForRun→listEvents 完成态核查后，调用 `client.listEvents(started.runId,{limit:1})` 断言为 1 条（只验数量，不再额外绑定 type）；调用 `client.listApprovals(started.runId,{limit:1})` 断言仍为空数组；成功日志新增 `listLimits=true`。不修改服务端或 SDK 实现，不改临时服务/SQLite/loopback/finally 清理，不打印 token/secret。

## 验证

- 以当前 v0.192 JAR（`agentx-server-0.192.0-SNAPSHOT.jar`）运行 `./scripts/verify-embed-sdk-acceptance.ps1`：`session=sess_95156fba58f2426b95388d6d3061597a`、`run=run_ef4f11ee25fb4a928736c6ba8fbd20fe`、`terminal=run.completed`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`，日志 `target/embed-sdk-acceptance-v0193.log`。
- 无 Java/生产改动：Maven 沿用 v0.190 **326/322/4 skipped**；Node/tsc 沿用 v0.190 **23/23**、tsc 0；PostgreSQL 16 最近实库验收 v0.191 **326/326**（端口 55508）及 v0.192 备份恢复演练均通过。
