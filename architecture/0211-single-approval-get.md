# ADR 0211：单个审批详情 GET 与 SDK getApproval

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0015](0015-approval-access.md)、[ADR 0186](0186-run-approvals-limit.md)

## 背景

run approvals list 已支持过滤与 cursor，但 host 知道 `approvalId`（来自 SSE `approval.requested`）时只能列出整个 run 才能找到单条。v0.211 增加按 ID 读取单个 `ToolApprovalView`。

## 决策

- `ToolApprovalService.get(Principal,runId,approvalId)` 先 `requireViewableRun`（run owner 或同 tenant/workspace/agent 的 approver；未知/越权 run 404），再 `approvals.findById` 且 `runId` 必须匹配，否则统一 `404 not_found`。非 RUNNING run 的 PENDING 归一化仍在 `requireViewableRun`/读取路径中保持一致（由既有 Service 逻辑执行）；返回 ToolApproval 由 Controller `view(...)` 映射成 `ToolApprovalView`（参数保留/approval count/required 同 list）。
- `ApprovalController` 新增 `@GetMapping("/runs/{runId}/approvals/{approvalId}")`；无新响应头/字段；routes 与 `/votes`、`/approve`、`/reject` 不冲突。
- SDK `getApproval(runId,approvalId)` 只调用该公开路径并返回 `ToolApprovalView`；`.d.mts`/README 同步。不新增表/迁移/事件，不改变 list/cursor 语义。
- 测试：`ToolApprovalApiTest` 验证 owner GET 单条（approvalId/status/amount）、bob 越权 404、未知 approval 404；SDK mock 验证 getApproval 路径、Authorization 与返回视图。

## 验证

- 默认 Maven **328 run / 324 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0211.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0211-*.log`）。
- 真实 PostgreSQL 16 实库：`verify-postgres.ps1 -HostPort 55519` 全量 **328 run / 328 pass / 0 skipped**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0211.log`。
