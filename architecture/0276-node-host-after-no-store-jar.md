# ADR 0276：no-store 当前 JAR Node 第二宿主复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0270](0270-server-api-no-store.md)、[ADR 0268](0268-sdk-fetch-cache-redirect-hardening.md)、[ADR 0275](0275-current-tree-package.md)

## 背景与决策

v0.275 已用当前 v0.274 树重新 package 生成包含 API no-store interceptor 的 0.274.0 JAR。本轮用该 JAR 与当前 v0.274 SDK/Node 第二宿主验收脚本（Node v22.13.1 置于 PATH）验证 `createSession→startRun→streamRun(SSE)→waitForRun→listEvents` 全链路；SSE 与普通请求同时受服务端 no-store 与新 SDK fetch 选项影响。

## 验证

- `verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.274.0-SNAPSHOT.jar` exit 0，日志 `target/node-host-v0276.log`：`run=run_935140e0282b47e69c0785b54cd5703f`、`terminal=run.completed`、events `{"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`。
- 本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；Maven 沿用 v0.275 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**；浏览器沿用 v0.271 no-store 双浏览器日志。这是 Node 第二技术栈无头 API 验收，不是真实外部 MCP/业务系统验收。
