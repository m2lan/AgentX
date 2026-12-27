# ADR 0136：`<agentx-chat>.renameSession`

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0050](0050-web-component.md)、[ADR 0135](0135-embed-sdk-rename-session.md)

## 背景

v0.134/v0.135 已提供拥有者重命名 HTTP API 与 SDK 方法；嵌入式组件也需要暴露获取当前会话名字段的方式，而不复制 host API 或读取私有状态。

## 决策

- `AgentXChatElement.renameSession(title)` 使用 `_sessionId`（若为空则回退 trim 后的 `session-id` 属性）；没有活动会话时 reject `Error('No active session')`。有会话时调用 `this._ensureClient().renameSession(sessionId,title)`，成功返回 `SessionView` 并把 `_sessionId` 设为返回的 sessionId（或保留原 ID）。不 trim/不修改标题，不改变任何权限/API 约束，不发送 `agentx-error` 事件（调用方 promise reject 即可处理）。
- `agentx-chat.d.mts` 导入 `SessionView` 并声明 `renameSession(title: string): Promise<SessionView>`；`agentx-chat.test.mjs` 首个测试在 submit 前验证无活动会话 reject，完成后验证以 `sess_chat` POST rename、Bearer、`{title:'  New title  '}` 原样转发并返回 trim 后的 `SessionView`；Node 仍 **23**（chat 7）。

## 验证

- 全部 Node 测试 23/23：SDK 10、chat 7、iframe-config 4、iframe-host 2，日志 `target/node-v0136-*.log`。
- 临时 TypeScript strict NodeNext `check.ts` 重新编译通过（exit 0）。
- 无服务端/API/DB 改动；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.134 生产代码，端口 55490）适用。
