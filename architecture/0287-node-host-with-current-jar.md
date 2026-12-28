# ADR 0287：0.285 JAR Node 第二宿主复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0286](0286-current-tree-package.md)、[ADR 0284](0284-node-host-with-current-jar.md)

## 背景与决策

v0.286 用当前 v0.285 树重新 package 生成包含 API no-store interceptor 的 0.285.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。

## 验证

- `verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.285.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0287.log`：`run=run_101a46582979416e8778d6f2abd9635c`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。
- 本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.286 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.285 当前 0.282 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
