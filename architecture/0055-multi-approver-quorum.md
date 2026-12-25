# ADR 0055：多人审批门槛（批准票 quorum）

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0017](0017-independent-approver-role-and-four-eyes.md)、[ADR 0024](0024-approval-queue-filters-and-cursor.md)、[ADR 0011](0011-write-tool-approvals.md)

## 背景

既有审批只有一次 decide 后从 PENDING 变为 APPROVED/REJECTED。四眼模式只保证 owner 不能自批，不等同于多个审批人共同同意。v0.55 增加可选批准门槛，要求 N 个**不同 externalUserId** 的批准票才允许写工具执行。它不改变单审批默认行为，也不是顺序多级链或条件批准。

## 决策

- 配置 `agentx.approval.required-approvals`（`AGENTX_APPROVAL_REQUIRED_APPROVALS`），默认 1，合法 1..10；由 `PlatformConfiguration` 传入 ToolApprovalService。每次启动读取；修改作用于重启后的所有 PENDING 审批。服务在不支持 quorum 的审批存储上构造 required>1 时 fail-fast。
- V10 迁移新增 `agentx_tool_approval_vote(approval_id, approver_external_user_id, decided_at)`，主键 `(approval_id, approver_external_user_id)`，外键 CASCADE；并为已有 STATUS 为 APPROVED/EXECUTED/FAILED 且有 `decided_by` 的行回填一票（`COALESCE(decided_at, created_at)`）。`JdbcSchemaMigrator.CURRENT_VERSION=10`；所有新库与 V9 升级测试更新。
- `ToolApprovalStore` 增加向后兼容的 default 钩子：`supportsApprovalQuorum()`（默认 false）、`approveWithQuorum(...)`、`approvalCount(...)` 和 `QuorumApproval(approval, approvalsReceived, runActive)`。`JdbcToolApprovalStore` 实现：先按既有顺序锁 run 行，检查 run 为 RUNNING 且 lease 未过期；对 PENDING 批准票做条件 INSERT SELECT（同 approver 不重复）；计数达到 required 时条件 UPDATE 为 APPROVED、`decided_by` 为最后投票人、`decided_at` 记录时间，并与既有 `approval.decided` 事件同事务。未达门槛保持 PENDING、不写 decided 字段或事件。拒绝仍走既有 `decide`，立即 REJECTED。
- `ToolApprovalService` 新增 8 参构造器（requiredApprovals 最后）；既有构造器默认 1。批准且 JDBC store 走 `approveWithQuorum`；若 `runActive=false` 按既有语义取消并抛冲突。四眼、角色、scope、RUNNING 检查仍在每次决定前执行；同 externalUserId 多 token 只算一票。`ToolApprovalView` 追加 `approvalsReceived`/`requiredApprovals`，控制器列表、待办队列、单条/批量决定都从服务填充。历史批准的回填票 1。
- 不新增公共事件类型或动作；`approval.decided` 仍只四个字段。参数、decidedBy、选票细节不进入 SSE。没有顺序审批链、两级不同条件、撤回/改票、条件批准、补偿或跨重启等待。配置变更需重启；多个不同审批人的并发票由 run 行锁串行化，同一审批人重复票幂等。

## 验证

- `ToolApprovalServiceTest` 新增 quorum 用例：required=2，第一票仍 PENDING/count=1，同 externalUserId 重复票幂等，第二不同审批人达到 APPROVED、decidedBy=第二人、等待线程恢复（真实 H2 JDBC 迁移与投票表）。
- `SchemaMigrationTest` 新增 V9→V10 升级并断言投票表；当前 11 个迁移测试。
- 默认 `mvn test`：**287 run / 283 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**287/287 通过**（`-HostPort 55447`，一次性容器已清理）。
- 备份恢复演练在 V10 下重跑：schema 版本 10、全部 12 个 AgentX 表行数一致（`agentx_tool_approval_vote=0`）。
- 未做浏览器审批 UI、真实多人多实例/高并发 soak 或外部审批系统验收。
