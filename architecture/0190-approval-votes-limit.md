# ADR 0190：审批投票历史可选 limit

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0064](0064-approval-vote-history.md)、[ADR 0186](0186-run-approvals-limit.md)

## 背景

`GET /v1/runs/{runId}/approvals/{approvalId}/votes` 返回全部 quorum 投票记录；v0.190 与 run 审批列表的限页方式保持一致，增加可选 `limit` 上限，不新增游标/字段。

## 决策

- `ToolApprovalService.votes(actor,runId,approvalId)` 保留委托新增四参 `(..., Integer requestedLimit)`。先保持 `requireViewableRun` 与原 run/approval 归属校验（404 不变），再验证 limit（整数 1–200，否则 400 `invalid_request`）；读取 `approvals.votes(approvalId)` 后按既有 `(decidedAt, approverExternalUserId)` 升序返回前 N 条（`subList`），不改变票信息/理由/事件/审批权限，不新增分页游标/响应头/字段。
- `ApprovalController.votes` 新增可选 `limit`；SDK `listApprovalVotes(runId,approvalId,{limit})` 仅在非 undefined/null 时附加 query，`.d.mts` 同步 options。
- 测试：`ToolApprovalServiceTest` quorum 两条投票后验证 `votes(...,1)` 仅首票 alice，limit 0/201 为 INVALID_REQUEST；SDK 测试 `listApprovalVotes('run_1','apr_1',{limit:1})` 的 query 为 `?limit=1`。无 schema/迁移/新事件。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0190.log`）。
- Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0190-*.log`）。Docker Desktop 引擎仍不可用（本轮 `docker version` npipe 失败），PG 未重跑；最后成功 PG 仍为 v0.175 **326/326**（端口 55505）。
