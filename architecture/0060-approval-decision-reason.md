# ADR 0060：审批决定理由

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0017](0017-independent-approver-role-and-four-eyes.md)、[ADR 0055](0055-multi-approver-quorum.md)

## 背景

审批理由此前完全由宿主自行保存，审批记录本身不可追溯。v0.60 为单个 approve/reject 和批量决定增加可选 reason，并以 V12 保存最终决定理由与多审批票理由；理由不是权限条件。

## 决策

- `POST /v1/runs/{runId}/approvals/{approvalId}/approve` / `reject` 增加可选请求体 `ApprovalDecisionReasonRequest(reason)`；无 body/`{}` 兼容。批量 `ApprovalBatchDecision` 追加可选 `reason`（保留三参构造器），`ApprovalDecision` 同样追加；`/v1/approvals/batch-decide` 的 `decisions[i].reason` 可选。
- `ToolApprovalService`：`normalizeReason` 做 `strip()`，null/空白 → null，最大 500 字符，超长抛 `PlatformException.invalid`（400，状态不变）；batch 对全部项先做结构校验（包括 reason 长度）再执行任何决定。既有 scope/四眼/quorum/RUNNING/幂等/相反决定冲突与事件语义不变。
- V12 `ALTER TABLE agentx_tool_approval ADD COLUMN decision_reason TEXT;` 与 `agentx_tool_approval_vote ADD COLUMN reason TEXT;`；`JdbcToolApprovalStore.decideWithReason` 写最终 `decision_reason`，`approveWithQuorum(...,reason)` 先保存该票 `reason`，达到门槛时把同一 reason 写最终审批；中间票理由仅存 vote 表（当前 API 只返回最终 `ToolApprovalView.decisionReason`）。旧调用通过 default 方法/兼容构造器以 null reason 继续工作。
- 普通单审批走 `decideWithReason`；多审批票/调用不传 reason 时为 null。`ToolApproval.decisionReason` / `ToolApprovalView.decisionReason` 均可空，旧数据库行升级后为 null。`ToolApprovalView` 其他字段/排序/分页语义不变。
- 理由不进入 `approval.decided` 等 SSE/公开事件（事件仍四字段），不改变审批参数保密/保留期；不构成条件批准、审批步骤或额外授权。`reason` 只作为纯文本保存/返回，客户端须按文本渲染。

## 验证

- `ToolApprovalServiceTest` 8 个：新增 reason 单审批 trim/持久化/500 上限与 quorum 中间票 null、最终票 reason。
- `SchemaMigrationTest` 14 个：全新 V12 列存在；V11→V12 升级；旧迁移升级用例在模拟旧 schema 时移除新增列后重跑通过（14 个全部通过）。
- 默认 `mvn test`：**294 run / 290 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**294/294 通过**（`-HostPort 55451`）；V12 下备份/恢复演练通过（schema 12，13 表，`agentx_schema_migration_history=12`）。
