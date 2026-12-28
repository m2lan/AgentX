# ADR 0200：chat isSending 错误路径复位测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0198](0198-chat-is-sending-getter.md)、[ADR 0199](0199-browser-chat-is-sending-acceptance.md)

## 背景

v0.199 浏览器验收验证成功发送的 true/false 过渡；v0.200 在 Node 单测中补充异常路径复位断言，确保 `finally` 始终恢复发送态。

## 决策

- `agentx-chat.test.mjs` 的正常流程在完成后断言 `element.isSending===false`；429 错误流程在 `Promise.all([errorEvent,pending])` 后断言 `result===null` 且 `element.isSending===false`。仅测试/文档，无生产/API/DB 改动。

## 验证

- Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0200-*.log`）；无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持；v0.199 真实浏览器 `chatIsSendingState=true` 保持。
