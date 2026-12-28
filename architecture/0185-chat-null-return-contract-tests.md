# ADR 0185：Web Component null 返回契约测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0179](0179-chat-cancel-return-run-view.md)、[ADR 0177](0177-chat-send-message-return-run-view.md)

## 背景

v0.177/v0.179 将 `sendMessage`/`cancel` 返回值文档为 `RunView | null`，当时测试只覆盖成功返回值；本增量补齐 null 返回路径的契约测试，无生产改动。

## 决策

- `agentx-chat.test.mjs` 的 429 错误流程从表单 submit 改为 `const pending = element.sendMessage('hello')`，与 `agentx-error` 事件 Promise 并行等待，断言 `error` 详情原样且 `result === null`；其余测试继续覆盖表单 submit。
- Escape 取消测试在成功返回 RunView 并再次调用之后设 `element._sending=false`，断言 `await element.cancel() === null`（无活动发送早退）。
- 仅测试/文档，无生产/API/DB 改动。

## 验证

- Node 仍 **23/23**（`target/node-v0185-*.log`）；tsc strict NodeNext exit 0。
- 无 Java 改动：Maven 沿用 v0.183 **326/322/4 skipped**；Docker Desktop 引擎仍不可用，PG 沿用最后成功 v0.175 **326/326**（端口 55505）。
