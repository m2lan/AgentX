# ADR 0131：`<agentx-chat>` 流式自动滚动

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-web-component.md)、[ADR 0079](0079-browser-accessibility-semantics-acceptance.md)

## 背景

原组件只在 `_append` 新气泡时滚动；`message.delta` 持续追加到已有 assistant 气泡时，长回复的新内容可能落在可视区外。v0.131 在每个 delta 追加后及最终回复替换后滚动消息区底部。

## 决策

- 在 `message.delta` 将 `event.text` 追加到 `assistant.textContent` 后执行 `this._messages.scrollTop = this._messages.scrollHeight`；`run.completed` 后用 `finalRun.reply` 替换文本时也执行一次；不改变事件顺序、文本安全渲染、状态/错误/取消语义或服务端 API。
- `agentx-chat.test.mjs` 首个测试用可配置 `scrollHeight`/`scrollTop` 的 `.messages` 元素，在每个 `agentx-event` 时把 scrollTop 重置为 0，最终断言 scrollTop=500；Node 仍 **23**（SDK10/chat7/iframe-config4/iframe-host2）。

## 验证

- `node embed-sdk/test/agentx-chat.test.mjs`：7/7 通过，日志 `target/node-chat-v0131.log`。
- 无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.127 生产代码）适用。
