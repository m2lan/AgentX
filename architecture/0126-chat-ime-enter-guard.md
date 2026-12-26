# ADR 0126：`<agentx-chat>` 输入法组合态 Enter 保护

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-web-component.md)、[ADR 0092](0092-chat-escape-cancel.md)

## 背景

中文输入法用 Enter 确认候选词时，浏览器会先派发 `isComposing=true`（部分环境 `keyCode=229`）的 keydown；原处理直接 `preventDefault()` 并发送消息，会误发未完成输入。v0.126 在组件 keydown 处理最前跳过组合态事件。

## 决策

- `embed-sdk/agentx-chat.mjs` 的消息 textarea keydown listener 开头：
  `if (event.isComposing || event.keyCode === 229) return;`
  组合态不触发 Enter 发送、Escape 取消或 `preventDefault()`；组合结束后原有 Enter 发送、Shift+Enter 换行、Escape 取消（v0.92）和 accessibility 语义不变。不修改服务端/API/DB/审批/取消协议。
- `agentx-chat.test.mjs` 新增第 7 个测试：用 jsdom 的 `KeyboardEvent({isComposing:true})` 断言不发送、不 preventDefault，随后普通 Enter 仍发送并 preventDefault。Node 总 **23**（SDK 10 + chat 7 + iframe-config 4 + iframe-host 2）。

## 验证

- `node embed-sdk/test/agentx-chat.test.mjs`：7/7 通过，日志 `target/node-chat-v0126.log`；其余 Node 测试未改（总 24）。
- 无服务端/API/DB 变更；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.124 生产代码）适用。
