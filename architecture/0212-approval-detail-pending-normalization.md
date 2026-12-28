# ADR 0212：审批详情 GET 的 PENDING 归一化修复

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0211](0211-single-approval-get.md)、[ADR 0161](../architecture/0161-run-approvals-status-filter.md)

## 背景

v0.211 的 `ToolApprovalService.get(Principal,runId,approvalId)` 只执行了 `requireViewableRun` 和 approval 归属查找，没有像 list 一样把非 RUNNING run 的 PENDING 审批先归一化为 CANCELLED。因此 list 先调用会显示 cancelled，但直接 GET 单条可能仍返回过期的 pending，与 v0.211 文档不一致。v0.212 修复此行为。

## 决策

- 从 `ToolApprovalService.list(...)` 中抽取私有 `normalizePendingForNonRunning(AgentRun run)`：仅当 run 状态不是 RUNNING 时，对 `approvals.findByRun(run.runId())` 中每个 PENDING 调用 `approvals.cancel(id, clock.instant())`；RUNNING run 不改变。
- `list(...)` 和 `get(Principal,runId,approvalId)` 都先取得 run（后者通过 `requireViewableRun`），调用该归一化 helper，再读取 approvals；`get` 再按 approvalId 与 runId 归属过滤，未知/越权仍 404。不改 `decide`/投票/quorum/审批事件/参数保留规则，不新增 schema/迁移/事件/路由。
- 测试：`ToolApprovalApiTest` 在 cancel run 之后、调用 list 归一化之前先 GET `/apr_api_2` 单条，断言 200 且 status=cancelled、非 pending；既有 list/脱敏断言继续通过。

## 验证

- 默认 Maven **328 run / 324 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0212.log`）；无 SDK 改动，Node/tsc 沿用 v0.207 **23/23**/0。
- 真实 PostgreSQL 16 实库首次 `-HostPort 55520` 因既有 `PersistenceRestartTest` 的 Windows 临时 SQLite `agentx-queue.db` 清理占用失败（非本次断言），日志 `target/postgres-acceptance-v0212.log`；同代码重跑 `-HostPort 55521` 全量 **328/328**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0212-rerun.log`。
