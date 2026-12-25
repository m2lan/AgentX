# ADR 0050：`<agentx-chat>` Web Component

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0048](0048-embed-sdk.md)、[ADR 0021](0021-cors-allowlist.md)

## 背景

v0.48 的 SDK 让宿主自己构建 UI；v0.49 证明了 Node 宿主。v0.50 增加一个可选的、零运行时依赖的 `<agentx-chat>` Web Component，让宿主只需提供短时 embed token 即可获得最小聊天界面。它不是完整产品 UI，也不替代宿主审批面板/iframe 场景。

## 决策

- `embed-sdk/agentx-chat.mjs` 导出 `AgentXChatElement`、`AGENTX_CHAT_TAG` 与 `registerAgentXChat`；在浏览器环境自动 `customElements.define('agentx-chat', ...)`，重复注册返回 false。
- Shadow DOM 静态模板包括标题/New 按钮、`role=log aria-live=polite` 消息区、textarea、Send/Stop、状态行。动态用户/模型/错误文本只用 `textContent`，不把模型文本写入 `innerHTML`；只有模块内静态模板使用 innerHTML。样式使用组件 shadow CSS，不加载外部资源。
- 属性 `base-url`（必填 http(s)）、`token`（必填短时 embed token）、`title`、`placeholder`、`session-title`；`base-url`/`token` 变化会丢弃旧 SDK client 并 abort 当前流。构造函数不执行网络，首条消息才创建 session/run。
- 方法：`sendMessage(text?)`（无 session 时先 `createSession`，然后 `startRun` + `streamRun`，完成时 `waitForRun` 取最终 reply；防止并发重复发送）、`cancel()`（调 `cancelRun`，然后等终态 SSE；不强行声称已回滚外部写入）、`newSession()`（abort 当前流、清空消息和 session）。
- 事件（`CustomEvent`，composed/bubbles）：`agentx-event` 每个公开 RunEvent；`agentx-run-started`（runId/sessionId）；`agentx-run-complete`（最终 RunView）；`agentx-run-terminal`（失败/取消终态 event）；`agentx-approval-requested`（仅转发公共事件 `data`，没有参数）；`agentx-error`（安全 message/status/code）。`agentx-approval-requested` 不自动批准也不展示审批按钮；宿主必须用有权主体的 token 从既有审批 API 读取 arguments 并决定。
- 自动处理 `message.delta` 文本追加、`approval.requested` 状态提示、`run.completed/failed/cancelled` 终态。SSE 提前 break 时 SDK 取消 reader 连接；不自动重连。Stream 结束但无终态时显示错误。
- 测试用 `jsdom`（devDependency，仅测试；运行时无第三方依赖）模拟 Shadow DOM 与 fetch：2 个测试验证 session/run/SSE 气泡、公共事件、Bearer 不出现在 DOM，以及 429 的 `agentx-error` 安全气泡。不是实际浏览器/CORS/可访问性/视觉验收。

## 非目标

- 没有 iframe、审批面板、富文本/Markdown 渲染、附件、语音、主题/UI 皮肤或自动重连。
- 不在组件内保存 token 到 localStorage，不提供 admin key 输入，不发现/使用其他人的 session。
- 不能替代真实浏览器跨域验收、真实模型/外部 MCP/业务系统验收。

## 验证

- `node embed-sdk/test/agentx-embed.test.mjs`：4/4 通过。
- `node embed-sdk/test/agentx-chat.test.mjs`：2/2 通过（jsdom 27.4.0，Node 22.17.1）。
- 默认 `mvn test` 仍为 **275 个测试，271 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 为 275/275 通过（本轮只改客户端，不改服务端）。
