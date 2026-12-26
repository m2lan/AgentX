# ADR 0064：审批投票历史查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0055](0055-multi-approver-quorum.md)、[ADR 0060](0060-approval-decision-reason.md)

## 背景

v0.60 把每张 quorum 批准票的 `reason` 写入 `agentx_tool_approval_vote`，但 API 只能看到 `approvalsReceived` 与最终 `decisionReason`，无法读取中间票。v0.64 增加只读投票历史，沿用既有审批可见性。

## 决策

- 新 `GET /v1/runs/{runId}/approvals/{approvalId}/votes`：返回 `ApprovalVoteView[]`，每项 `approverExternalUserId`、`decidedAt`、`reason`（可 null），按 `(decidedAt, approverExternalUserId)` 升序。
- core `ApprovalVote` record；`ToolApprovalStore.votes` 默认返回空 list，JDBC 读取 V10 `agentx_tool_approval_vote` 的 `approver_external_user_id`/`decided_at`/`reason`。`ToolApprovalService.votes(Principal,runId,approvalId)` 先 `requireViewableRun` 再要求 approval 属于该 run；未知/不匹配/越权统一 404。可见性与审批列表一致（run owner 或同 tenant/workspace/agent 且带 `approver` 的 Principal）。
- 只读、无分页、不返回 arguments、不写事件/不改变 vote/quorum/四眼。普通 reject 没有票；JDBC 的 `requiredApprovals=1` 批准在 quorum 路径中也会有一票。票记录不可撤销。
- 无 schema 迁移（读取既有 V10 表，V12 的 reason 列已存在）。无需改 SDK；可按需用普通 fetch。

## 验证

- 在既有 `ToolApprovalServiceTest.quorumNeedsDistinctApprovers...` 中验证：owner 可读 2 张票且 reason 分别 `first review`/`second review`；其他租户 approver 404。
- `mvn test`：**294 run / 290 pass / 0 failures / 0 errors / 4 skipped**；PostgreSQL 16：**294/294**（`-HostPort 55453`）。首次实库验收遇到已知 Windows `PersistenceRestartTest` @TempDir SQLite 文件锁 flake，重跑同方案通过。
