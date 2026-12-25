# ADR 0061：嵌入 SDK 传递审批理由

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0057](0057-embed-approval-helpers.md)、[ADR 0060](0060-approval-decision-reason.md)

## 背景

v0.60 服务端支持审批 `reason`，但 SDK 的 `approve`/`reject` 仍只能发送无请求体的 POST，宿主无法通过 SDK 传理由。v0.61 把 v0.60 的 API 形状原样暴露给宿主。

## 决策

- `approve(runId, approvalId, { reason } = {})` / `reject(...)`：只有 `reason !== undefined` 才发送 `{body:{reason}}`（Content-Type JSON）；不传或 `undefined` 时保持原有无 body 请求，`null` 会发送 `{"reason":null}`。`decideBatch(decisions)` 继续发送 `{decisions}`，每项可含 `reason`。
- `.d.ts`：`ToolApprovalView` 追加 `decisionReason: string | null`；`ApprovalDecisionInput` 追加 `reason?: string`；`approve`/`reject` 第三参类型为 `{ reason?: string }`。
- 客户端不做额外长度/空白校验、不重试、不自动批准、不缓存 token；服务端 v0.60 的 trim、500 字符上限、四眼/scope/quorum/RUNNING/幂等/事件边界全部不变。无新服务端路由/schema/迁移。

## 验证

- `node embed-sdk/test/agentx-embed.test.mjs`：仍 **5 tests / 0 fail**；同一测试扩为带 reason 的 approve/reject、批量 reason、还原无选项 approve 的空 body。
- 全 Node 测试仍 **10**（SDK 5 + chat 3 + iframe 2）；Maven 默认 **294 run / 290 pass / 0 failures / 0 errors / 4 skipped**，PostgreSQL 16 **294/294**（本轮只改客户端）。
