# ADR 0201：嵌入体验边界与近期增量同步

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0188](0188-chat-send-message-idempotency-key.md)、[ADR 0196](0196-session-list-updated-before.md)

## 背景

v0.177–v0.200 陆续增加 Web Component 返回值/getter/幂等键，以及 events/approvals/votes 的 limit 与 run/session 严格时间上界。README 的“当前边界”对嵌入体验仍只描述到 v0.119 附近，容易让读者以为这些能力不存在；同时必须继续明确没有完整 UI 产品/审批面板/跨浏览器矩阵/CSP 验收。

## 决策

- 只更新 `README.md` 的“当前边界”中嵌入体验条目和当前状态/里程碑 bullet：补充 v0.177/0.179 `sendMessage`/`cancel` resolve `RunView`、v0.180/0.198 只读 `sessionId`/`runId`/`isSending`、v0.188 可选 `idempotencyKey`；SDK v0.183/0.186/0.190 events/run approvals/votes `limit`，v0.195/0.196 run `createdBefore`/session `updatedBefore` 上界；浏览器 smoke 覆盖这些路径但不改变 scope/授权；继续声明无完整 UI 皮肤、审批面板、跨浏览器矩阵、严格 iframe sandbox/CSP 或完整可访问性验收。无代码改动、无 API/DB 变化。

## 验证

- 文档走查对照 `architecture/API.md`、embed-sdk README 与 ADR 0177/0179/0180/0183/0186/0188/0190/0195/0196/0198/0199，无代码变更；沿用 v0.196 Maven **326/322/4 skipped**、Node/tsc **23/23**/0、PostgreSQL 16 v0.196 **326/326**（端口 55511）、v0.199 浏览器 `chatIsSendingState=true`。
