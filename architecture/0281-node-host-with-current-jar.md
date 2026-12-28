# ADR 0281：0.279 JAR Node 第二宿主复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0280](0280-current-tree-package.md)、[ADR 0276](0276-node-host-after-no-store-jar.md)

## 背景与决策

v0.280 用当前 v0.279 树重新 package 生成包含 API no-store interceptor 的 0.279.0 JAR。本轮用该 JAR 与当前 SDK/Node 第二宿主验收脚本（Playwright Node v22.13.1 置于 PATH）确认 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路。

## 验证

- `verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.279.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0281.log`：`run=run_d931309c50434bb182aef0eb42981c59`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。
- 本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.280 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
