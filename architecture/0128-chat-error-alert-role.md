# ADR 0128：`<agentx-chat>` 错误气泡 `role="alert"`

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-web-component.md)、[ADR 0079](0079-browser-accessibility-semantics-acceptance.md)

## 背景

错误气泡已使用 `textContent` 与状态 `role=status`，但错误 bubble 没有自身 alert 语义，辅助技术不一定会立即宣布错误内容。v0.128 给 `role=error` 的 bubble 添加 `role="alert"`。

## 决策

- `AgentXChatElement._append(role, text)` 在 `role === 'error'` 时设置 `role="alert"`，其余 bubble 行为不变；仍只用 `textContent`，不将模型/错误文本当 HTML，不改变 `agentx-error` 事件、状态文本、审批或取消语义。
- `agentx-chat.test.mjs` 的 429 安全错误测试断言 `.bubble.error` 的 `role` 为 `alert`；Node 测试数仍 **23**（SDK 10 + chat 7 + iframe-config 4 + iframe-host 2）。

## 验证

- `node embed-sdk/test/agentx-chat.test.mjs`：7/7 通过，日志 `target/node-chat-v0128.log`。
- 无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.127 生产代码）适用。
