# ADR 0189：真实浏览器聊天幂等键重放验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0188](0188-chat-send-message-idempotency-key.md)、[ADR 0177](0177-chat-send-message-return-run-view.md)

## 背景

v0.188 的 Node 单测验证 `sendMessage` 把可选 `idempotencyKey` 透传到请求头；v0.189 在真实 headless 浏览器中验证组件发送成功，并直接通过 SDK 用同 session/message/key 重放 `startRun` 返回同一 runId，证明服务端既有幂等路径与新增组件参数连通。

## 决策

- `embed-sdk/acceptance/browser-host.html` 定义固定测试键 `browser-chat-idempotency-v0189`，调用 `chat.sendMessage(message,{idempotencyKey:chatIdempotencyKey})`；聊天完成且 reply 匹配后，用 `client.startRun(chatRun.sessionId,message,{idempotencyKey:chatIdempotencyKey})` 重放，断言 `replayedChatRun.runId===chatRun.runId`；报告新增 `chatIdempotencyReplayed=true`。测试键不是密钥/凭据，只用于幂等键，同 session 范围；不新增服务端语义/字段/事件，临时服务/SQLite/loopback/profile finally 清理。

## 验证

- 0.188 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`chatIdempotencyReplayed=true`、`chatSendReturnedRun=true`、`chatIdentityGetters=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`lastSequence=7`、`theme=#111827`，日志 `target/browser-acceptance-v0189.log`（脚本未保留 run ID 行）。
- 无 Java 改动：Maven 沿用 v0.186 **326/322/4 skipped**；Node/tsc 沿用 v0.188 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。
