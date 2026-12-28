# ADR 0198：Web Component isSending 只读 getter

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0180](0180-chat-identity-getters.md)、[ADR 0050](../architecture/0050-embed-web-component.md)

## 背景

宿主可能需要在自身 UI 中反映 `<agentx-chat>` 当前是否正在发送/取消处理，而不读取内部字段或 ARIA 状态。v0.198 暴露只读 `isSending` getter。

## 决策

- `AgentXChatElement` 增加 `get isSending() { return this._sending; }`，返回内部发送态布尔值；不提供 setter，不暴露 token/client，不改变 `sendMessage`/`cancel`/事件/DOM/`aria-busy` 行为。
- `agentx-chat.d.mts` 添加 `readonly isSending: boolean;`；embed README 同步。
- 测试：`agentx-chat.test.mjs` 在首次 `const pending=element.sendMessage(...)` 后立即断言 `element.isSending===true`，在 `Promise.all([completed,pending])` 后断言 `false`；其余既有测试继续覆盖错误/取消/会话续接。

## 验证

- Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0198-*.log`）；无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持；v0.197 浏览器验收保持通过。
