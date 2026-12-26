# ADR 0092：聊天组件 Escape 键盘取消

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-agentx-chat-component.md)、[ADR 0078](0078-chat-accessibility-semantics.md)

## 背景

`<agentx-chat>` 已有 Stop 按钮和 `cancel()`，但键盘用户需要 tab 到按钮才能取消发送中的 run。v0.92 在消息 textarea 增加 Escape 快捷操作，沿用既有取消路径。

## 决策

- 消息 textarea 增加 `aria-keyshortcuts="Escape"`；keydown 在 `Escape && this._sending` 时 `preventDefault()` 并调用既有 `cancel()`，进而使用 `AgentXEmbedClient.cancelRun(runId)`。非 sending 时忽略 Escape；Enter 发送与 Shift+Enter 换行不变。
- 不新服务端路由/字段/表/迁移/事件；不绕过后端授权、取消传播、SSE 或状态规则，不改变成功/失败路径。

## 验证

- `agentx-chat.test.mjs` 新增用例：断言 aria-keyshortcuts，并模拟发送中 Escape，确认取消 runId、事件 preventDefault 与状态文案 `Cancelling…`；原有 Enter/发送/可访问性测试保持通过。
- Node 总 19（SDK11/chat6/iframe2）全过；Maven 未改：**310 run / 306 pass / 4 skipped**；PostgreSQL 16 **310/310**。
