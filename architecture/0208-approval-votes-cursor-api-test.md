# ADR 0208：审批投票 cursor HTTP 路由验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0207](0207-approval-votes-cursor.md)

## 背景

v0.207 的服务层投票 cursor 分页已由 JDBC `ToolApprovalServiceTest` 验证，SDK mock 已覆盖 header 解析；HTTP 路由层的 `ResponseEntity`/响应头尚未被真实 API 测试覆盖。v0.208 只增强 `ToolApprovalApiTest`。

## 决策

- 在同一 `ToolApprovalApiTest` 运行 run 上（取消前）追加第三审批 `apr_votes_page`（`call_vote`，参数合成 `orderId=o-vote, amount=3`），通过 `ToolApprovalStore.approveWithQuorum` 依次写 `voter-a`（+1s）和 `voter-b`（+2s）两票（第二个达到门槛 2）。待投票路由断言后调用 `approvals.complete("apr_votes_page",true,Instant.now())` 将审批变为终态 EXECUTED，因此既有取消/脱敏检查仍成立。
- 真实 HTTP GET `/v1/runs/{runId}/approvals/apr_votes_page/votes?limit=1` 断言 200、只含 voter-a、响应头 `X-AgentX-Approval-Vote-Next-Cursor` 非空；用该 cursor 再 GET `limit=1&cursor=...` 断言只含 voter-b 且无该头；`cursor=not-a-cursor` 返回 400。
- 既有脱敏断言预期终止审批数从 2 调整为 3（新增 EXECUTED 审批）；公共同意事件不包含任何参数（含 o-vote）仍由既有断言覆盖。仅测试/文档，无生产/API/DB/schema 改动。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0208.log`）；无 Java 生产改动，Node/tsc 沿用 v0.207 **23/23**/0。
- 真实 PostgreSQL 16 实库重跑：`verify-postgres.ps1 -HostPort 55517` 全量 **326 run / 326 pass / 0 skipped**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0208-rerun.log`。首次 `target/postgres-acceptance-v0208.log` 因 Windows 临时 SQLite `agentx-queue.db` 关闭时被占用导致既有 `PersistenceRestartTest` 清理失败（非本次断言失败）；同一代码重跑通过。
