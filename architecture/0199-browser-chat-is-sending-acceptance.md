# ADR 0199：真实浏览器 chat isSending 状态验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0198](0198-chat-is-sending-getter.md)、[ADR 0189](0189-browser-chat-idempotency-replay-acceptance.md)

## 背景

v0.198 的 Node 单测已验证 `isSending` getter 的 true/false 过渡；v0.199 在真实 headless 浏览器和真实 Echo 服务中通过组件发送聊天，确认发送中与完成后的可观察状态。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 `chat.sendMessage(message,{idempotencyKey})` 后、等待完成前断言 `chat.isSending===true`（紧邻既有 `aria-busy==='true'` 检查）；在 `await chatCompleted` 与 `await sent` 后断言 `chat.isSending===false`；报告新增 `chatIsSendingState=true`。不改服务端/组件实现；临时服务/SQLite/loopback/profile finally 清理。

## 验证

- 0.196 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`chatIsSendingState=true`、`chatIdempotencyReplayed=true`、`chatSendReturnedRun=true`、`chatIdentityGetters=true`、`sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0199.log`（脚本未保留 run ID 行）。
- 无 Java 改动：Maven 沿用 v0.196 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 16 v0.196 **326/326**（端口 55511）保持。
