# ADR 0181：SDK/组件增量后的 Node 第二宿主验收再跑

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0166](0166-node-host-sdk-acceptance-rerun.md)、[ADR 0180](0180-chat-identity-getters.md)

## 背景

v0.177–v0.180 改了 Web Component 的 sendMessage/cancel 返回值与身份 getter，并且此前加入了 listEvents/streamRun type、SDK 新查询参数。Node 单元与真实浏览器 smoke 覆盖了这些改动，v0.181 再跑既有 Node 第二技术栈宿主验收确认 API 主链路仍然通过。

## 决策

- 运行 `scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.175.0-SNAPSHOT.jar`：0.175 JAR 包含 v0.176 的 ApiExceptionHandler 修复且服务端自那以后未改；脚本临时启动 Echo+SQLite+loopback，Node 宿主仅用 `AgentXEmbedClient` 走 createSession→startRun→streamRun(SSE)→waitForRun→listEvents，finally 清理。无生产/测试改动。

## 验证

- `EMBED SDK NODE HOST ACCEPTANCE PASSED`：`session=sess_7559b5ed36014dad891660c41aba4332`、`run=run_45cf977d70e9432cb4bcc602a50d74d2`、`terminal=run.completed`、events 含 queued/started/4 deltas/completed、`lastSequence=7`、`reply=AgentX Echo: hello embed sdk`，日志 `target/embed-sdk-acceptance-v0181.log`。
- 无 Java 改动：Maven 沿用 v0.176 **326/322/4 skipped**；Node/tsc 沿用 v0.180 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功仍为 v0.175 **326/326**（端口 55505）。
