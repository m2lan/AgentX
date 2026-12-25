# ADR 0049：嵌入 SDK 第二宿主无头验收

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0048](0048-embed-sdk.md)

## 背景

v0.48 的嵌入 SDK 只有针对模拟 HTTP 的 Node 内置测试。为证明它可以由不同于 Java/Spring 的第二技术栈宿主实际使用，新增一个**真实 Echo 服务 + Node 22 宿主**的无头验收脚本。它不是浏览器 UI 验收，也不能替代真实模型/外部 MCP/业务系统验收。

## 决策

- `embed-sdk/acceptance/node-host.mjs`：读取 `AGENTX_BASE_URL`、`AGENTX_ACCEPTANCE_ADMIN_KEY`、可选 `AGENTX_ACCEPTANCE_MESSAGE`/`AGENTX_EXPECTED_REPLY`。它用 admin key 调 `POST /v1/embed-tokens` 换取 120 秒的 embed token（不打印/不落盘），之后只使用 `AgentXEmbedClient`：`createSession → startRun → streamRun(SSE) → waitForRun → listEvents`；要求收到 `run.started`、`message.delta`、`run.completed`，要求最终 `succeeded` 且回复匹配预期 echo，并要求 SSE 最后 `sequence` 出现在 `listEvents`。成功最后输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`，不输出 admin/embed token。
- `scripts/verify-embed-sdk-acceptance.ps1`：参数 `-ServerJar`（省略时取 `agentx-server/target` 最新 `*-SNAPSHOT.jar`）、`-Message`、`-ExpectedReply`；在随机 loopback 端口用临时 SQLite、临时 signing secret/admin key、Echo runtime 启动真实 Spring Boot 服务并等 `/healthz`；运行 Node 宿主脚本；finally 停止 Java 并删除临时 DB/SHM/WAL。临时密钥只存在于进程环境，不写入日志或仓库。
- `AgentXEmbedClient.streamRun` 在消费者提前 `break`（例如收到 terminal event）时通过 `reader.cancel()` 关闭底层连接，避免 Node 宿主持有未关闭的 HTTP 流；不自动重连、不伪造事件。
- 不修改服务端业务代码、鉴权、事件或数据库；不新增 Maven 测试，Node SDK 4 个单元测试保持不变。

## 非目标

- 不是浏览器测试：没有 iframe/Web Component、CORS 浏览器预检验证或视觉/可访问性验收。
- 不连接真实模型、外部 MCP 或业务系统；不验证外部网络/真实业务资源授权。

## 验证

2026-12-25 使用 `agentx-server-0.48.0-SNAPSHOT.jar` 实跑成功：`session=sess_9918baec3e664057b31edcdb99a7fe23`、`run=run_a03d8c558eb846eaaaf9809f2afaac80`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`reply=AgentX echo: hello embed sdk`、`EMBED SDK NODE HOST ACCEPTANCE PASSED`；临时服务已停止、DB 已清理。Node 内置测试 4/4 通过；默认 Maven `275/271 pass/4 skipped`，Docker PostgreSQL 16 `275/275` 通过。
