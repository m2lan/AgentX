# ADR 0083：嵌入 SDK 审批投票历史

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0064](0064-approval-vote-history.md)、[ADR 0057](0057-embed-sdk-approval-helpers.md)

## 背景

v0.64 服务端已提供审批投票历史查询，但 SDK 审批辅助方法没有对应入口。v0.83 补一个薄封装，让宿主能看到既有 quorum 票的 `approverExternalUserId/decidedAt/reason`，不改变授权与投票语义。

## 决策

- `AgentXEmbedClient.listApprovalVotes(runId, approvalId)` 只调 `GET /v1/runs/{runId}/approvals/{approvalId}/votes`，两段 ID 都用 `encodeURIComponent`，仅传 caller 的 embed token，不解析或缓存 token；返回服务端 `ApprovalVoteView[]`。
- `.d.ts` 导出 `ApprovalVoteView {approverExternalUserId:string; decidedAt:string; reason:string|null}` 与该方法；README 说明沿用 owner 或同 scope approver 可见性。服务端仍做 `ToolApprovalService.votes` 的归属检查，未知/越权 404；客户端不放置 arguments、不自动投票、不改变 quorum/四眼/RUNNING 规则；无服务端/表/迁移/事件变化。

## 验证

- `agentx-embed.test.mjs` 现有审批辅助用例增加 votes 调用并断言 GET 路径、Bearer 与返回字段；Node 14（SDK7/chat5/iframe2）全过。
- Maven 未改：默认 **306 run / 302 pass / 4 skipped**；PostgreSQL 16 **306/306**。
