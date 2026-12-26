# ADR 0103：iframe fragment 支持 session-id 续接

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0052](0052-iframe-embed-page.md)、[ADR 0075](0075-chat-session-id-resume.md)

## 背景

`<agentx-chat session-id>` 已可续接已有会话，但 iframe 静态页只从 fragment 读取 `base-url`/`token`/`title`，宿主无法通过 iframe 指定已有会话。v0.103 把可选 `session-id` 透传到组件。

## 决策

- `parseFrameConfig(hash)` 读取 trim 后的可选 `session-id`；非空时≤160 字符（同 SessionCursor 上限），超长抛安全 `AgentXFrameConfigError`（不回显 token），返回对象只在该值非空时含 `sessionId`。`agentx-frame.html` 在 clear fragment 后渲染组件时设置 `session-id` 属性；组件 v0.75 既有逻辑在首条消息直接 `startRun(sessionId, message)`，不调用 `createSession`。空白 `session-id` 视为未设置，不新增服务端/表/迁移；服务端继续校验 owned session。
- 更新 `browser-host.html` iframe fragment 带 SDK 创建的 `session.sessionId`，断言 iframe chat 的 session-id 属性及 `frameRun.sessionId` 都与该会话一致。

## 验证

- `iframe-config.test.mjs` 增至 3 个：可选 session-id 解析、缺省无字段、161 字符拒绝；Node 总 20（SDK11/chat6/iframe3）通过。
- 用当前 `agentx-server-0.102.0-SNAPSHOT.jar` 跑双浏览器包装脚本（Edge+Chrome）均 `BROWSER MATRIX OK` / `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`：Edge SDK `run_2791811733ca4cd3a44eafa3ac21e5ce`/chat `run_c9eb885e6cb04fcab87e7bce6f1371af`/iframe `run_9a819e649e784b6eaab884244d7b12b7`；Chrome SDK `run_f8de71d259b3435c9dfe6b45f1d542da`/chat `run_4a1af064dcb0448482d87c26cf7f1d73`/iframe `run_2a25d5738a52478388d63f6798190d68`。日志 `target/browser-acceptance-v0103-matrix.log`。Maven 未改：**316 run / 312 pass / 4 skipped**；PostgreSQL 16 **316/316**。
