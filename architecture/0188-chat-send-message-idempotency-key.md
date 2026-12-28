# ADR 0188：Web Component sendMessage 可选幂等键

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0177](0177-chat-send-message-return-run-view.md)、[ADR 0050](../architecture/0050-embed-web-component.md)

## 背景

服务端 `POST /v1/sessions/{sessionId}/runs` 已支持 `Idempotency-Key` 并对同 session 的同键重放返回已有 run；但 `<agentx-chat>.sendMessage` 总是让 SDK 生成默认键，宿主无法在传输失败后安全重试同一消息。v0.188 增加可选幂等键。

## 决策

- `AgentXChatElement.sendMessage(text, options = {})`（对 `options ?? {}` 解构）允许 `{idempotencyKey?}`，并调用 `client.startRun(sessionId,message,{idempotencyKey})`；`undefined` 时沿用 SDK `defaultIdempotencyKey()` 行为，非空字符串由服务端按既有 1–160 安全字符校验（非法仍由 API 400 拒绝，客户端不校验/不截断）。错误/取消/重复发送早退返回 null 与事件/DOM 行为不变；新增只影响 startRun 的请求头，不改服务端授权/幂等/配额/事件语义。
- `agentx-chat.d.mts` 更新 `sendMessage(text?: string, options?: { idempotencyKey?: string }): Promise<RunView | null>`；embed README 同步。注意幂等范围是同一 session；若组件自己创建 session 后重试，宿主应先固定 session 才能复用。
- 测试：`agentx-chat.test.mjs` 首次直接 sendMessage 传入 `{idempotencyKey:'chat-idem-1'}`，断言路径 `/v1/sessions/sess_chat/runs` 的请求头 `Idempotency-Key==='chat-idem-1'`，仍验证返回值/事件/DOM；其余 sendMessage 不传 options 继续覆盖默认行为。

## 验证

- Node 仍 **23/23**、tsc strict NodeNext exit 0（`target/node-v0188-*.log`）；无 Java 改动：Maven 沿用 v0.186 **326/322/4 skipped**；Docker Desktop 引擎仍不可用，PG 沿用最后成功 v0.175 **326/326**（端口 55505）。（v0.187 真实浏览器 smoke 已通过默认 sendMessage 路径；本轮仅可选 header 透传的 Node 单测。）
