# 0300 · 跨重启审批挂起与最小上下文恢复（AX-010A～010C）

2026-12-29 · 状态：已实现（本地原型，默认关闭）· 关联 [下一轮计划](../docs/NEXT_ITERATION.md)

## 结论与范围

本轮把写工具执行从审批决定中解耦，建立持久化写执行台账，并提供可选的跨重启审批恢复路径：

- 写执行台账记录 `PENDING_EXECUTION → EXECUTING → SUCCEEDED / FAILED / UNKNOWN_OUTCOME`，`UNKNOWN_OUTCOME` 只能人工核销为 `RESOLVED_SUCCEEDED / RESOLVED_FAILED`，永远不能回到 `EXECUTING`。
- 审批通过后，必须先通过唯一 `approval_id` 条件占据 `EXECUTING` 才允许调用写工具；网络超时、断连、中断和不可解析回执固定落为 `UNKNOWN_OUTCOME`，自动路径不重试。
- 控制台新增“执行台账与异常核对”页签以及人工核销接口；核销只改台账，不再次调用写工具。
- 可选 durable-resume 模式把跨重启的等待建模为“Run 保持 `RUNNING` + 持久化 checkpoint”；审批完成后 worker 带 Run 租约条件领取，并续执行已批准的那个写工具。

**不在本原型范围**：持久化并重放整轮 ReAct、第二轮及后续工具调用、真实生产写入、完整审批 TTL 过期调度、写入补偿/撤销、OIDC/多实例控制台（后续 AX-018）。

## 状态与客户端兼容

不新增 `RunStatus` 枚举值。挂起中的 Run 仍是 `running`，由 `agentx_approval_checkpoint` 的 `WAITING_APPROVAL` 行标记等待状态。这样：

- `/v1/runs`、`RunView` 与既有 embed SDK 的终态判定不变；
- 旧客户端看到 `running` 时继续等待/刷新，不会把未知状态误判为终态；
- 取消/重启后 Run 的失败和拒绝语义仍走原有 `RunStore` 状态机。

代价是查询“是否等待审批”必须通过 checkpoint/审批表或控制台台账，而不是新增的 Run 状态。ADR 有意选择兼容性优先。

## 执行台账（V14）

`agentx_write_execution` 以 `execution_id` 为主键、`approval_id` 为唯一约束和上游幂等键。字段只包含作用域、状态、`receipt_digest`、固定 `failure_class`、尝试次数、时间与人工核销信息。

- 不保存写工具参数、请求 header、凭据、上游错误正文或响应正文。
- `receipt_digest` 是安全回执字符串的 SHA-256（`sha256:<hex>`），只用于核对/关联，不是回执原文。
- `begin` 在一个事务内插入 `PENDING_EXECUTION` 并原子更新为 `EXECUTING`；唯一约束让并发调用至多一个成功。
- 后续终态和人工核销都使用 `WHERE status = <expected>` 的条件 UPDATE；不使用 `SELECT ... FOR UPDATE`。
- 运行时的写工具路径把工具返回分为“可证明未接受上游调用的失败”和“不确定结果”；只有后者进入 `UNKNOWN_OUTCOME`。抛出的异常和空回执按不确定处理。
- 成功写调用先结算台账，再同步旧审批记录；台账是执行状态的权威来源。若台账收尾本身失败，成功结果保持成功、其他结果保守按未知向模型返回，避免引发盲重试。

## 最小恢复 checkpoint（V15）

`agentx_approval_checkpoint` 仅保存：

`checkpoint_id`、`approval_id`、`run_id`、`agent_version`、`tool_call_id`、`tool_name`、状态、`confirmed_result_digest`、尝试次数、`claimed_by` 和时间。

不保存模型思考链（ThinkingBlock）、原始消息列表、工具参数、凭据、长 token 或框架对象的序列化快照。工具参数在续执行时从既有审批记录按 `approval_id` 读取，checkpoint 只提供身份/定位元数据。

### 为什么不重放整轮 ReAct

原进程内的 ReAct 状态在重启后不可恢复；把完整消息/思考链持久化会扩大敏感数据面并引入重放副作用。本原型明确采用**只续执行已批准写步骤**的恢复模型：

1. worker 检查审批、Run、pinned `agent_version` 和执行台账；
2. 台账已是 `SUCCEEDED` / `UNKNOWN_OUTCOME` 等终态时，直接从台账生成安全结果摘要，不再进入写工具；
3. 台账不存在时，调用运行时的 `resumeApprovedWrite(request, approval)`；AgentScope 适配器只按审批中的工具名解析当前授权的写工具，并执行这一调用（仍受原策略/角色门约束）；
4. 运行时返回固定的成功/失败/未知摘要，不重新调用语言模型，也不重放前序 ReAct 推理。

因此完成后 Run 的最终回复是确定性安全摘要，而不是“模型重新生成的完整回答”。这是本原型的明确取舍；后续若需要模型级续写，应另行设计可审计的、不重复工具副作用的续写协议。

## 崩溃窗口与无盲重试

- 运行时先创建 PENDING 审批和 checkpoint，再让 Run 结束本轮。进程在 checkpoint 写入前崩溃：Run 的租约到期后由 reaper 处理，写工具未被调用。
- checkpoint 已写入但 Run 租约未释放时崩溃：worker 的常规 reaper **跳过**存在 `WAITING_APPROVAL`/`CLAIMED` checkpoint 的 Run；租约到期后由恢复 worker 领取。
- 审批通过后、worker 领取前崩溃：checkpoint 仍为 `WAITING_APPROVAL`，Run 租约为空/过期，下一个 worker 可领取。
- 写工具调用期间、结算前崩溃：台账停留在 `EXECUTING`；恢复 worker 先将它结算为 `UNKNOWN_OUTCOME`，绝不再次调用工具。
- 写工具成功但 Run 还没完成时崩溃：worker 从 `SUCCEEDED` 台账直接完成 Run，不二次调用。
- Run 已完成但 checkpoint 仍为 `CLAIMED`：Run 已终态，恢复查询不会领取该 checkpoint；这是可清理的遗留状态，不影响写入次数。

### 租约条件领取

`JdbcApprovalCheckpointStore.claimResumable` 在一个事务内：

1. 条件更新 `WAITING_APPROVAL`/超时 `CLAIMED` checkpoint 为 `CLAIMED`，要求审批已离开 `PENDING`、Run 为 `RUNNING` 且 Run 租约为空/过期；
2. 条件更新 Run 的 `lease_owner`/`lease_expires_at`，取得工作租约。

任一条件不满足则回滚或返回空，因此同一审批最多一个 worker 续执行。运行时和终端写入继续使用原有 lease fencing。

### 拒绝、过期与取消

审批已为 `REJECTED` / `EXPIRED` / `CANCELLED` 时，恢复 worker 不调用写工具，将 Run 以固定安全错误失败并完成 checkpoint。legacy 阻塞模式仍保留原行为。

**原型限制**：durable 模式目前没有后台任务为长期无决定的 PENDING 审批执行 TTL 过期；它依赖人工决定或外部管理动作。正式启用前必须补上过期调度，或将该模式限定在已有外部审批超时器的部署。

## 配置与灰度

- `agentx.approval.durable-resume=false`（默认）：保持原线程内阻塞等待、`ToolApprovalWaitListener` 释放 worker permit 的路径。
- `agentx.approval.durable-resume=true`：AgentScope 写工具先提交 PENDING 审批并落 checkpoint，运行时以内部 `ApprovalSuspended` 输出结束本轮；审批决定后由 RunWorker 的 checkpoint 分支续执行。
- durable 模式要求审批 gate 支持 `submitApproval`；自定义 gate 不支持时启动失败，避免伪装成可用路径。
- 公开事件、客户端 token 与权限模型不因 durable 模式改变。

## 人工核销 API（AX-010B）

- `GET /v1/approvals/executions`：需要 embed token 且角色含 `approver` 或 `auditor`；按认证主体的 tenant/workspace/agent 过滤，支持 `status`、`toolName`、`runId`、`limit`（1–200）和 keyset `cursor`。按 `(createdAt DESC, executionId DESC)` 返回 `{items,nextCursor}`；`auditor` 只读。
- `POST /v1/approvals/executions/{executionId}/resolve`：仅 `approver`，参数 `outcome=succeeded|failed` 与必填非空 `note`（≤500 字符）。`require-independent-approver=true` 时发起人不可自行核销（403）。未知/越界 404；非 `UNKNOWN_OUTCOME`、结论相反或已终结冲突 409；重复相同结论 200。
- 控制台同源封装 `/console/api/approvals/executions` 只接受独立审批人 Cookie + CSRF，不接受管理员会话或 admin key。
- 核销写 `resolved_by/resolved_at/resolution_note`，不触发任何 runtime/写工具调用。

## 验证证据

- 状态机：`WriteExecutionStatusTest`（合法/非法迁移、重复领取、未知结果禁止回到执行、终态禁止二次核销）。
- JDBC：`JdbcWriteExecutionStoreTest`（SQLite 重启保留执行中/未知行、H2 12 线程抢占仅 1 成功、无参数/凭据列）；`JdbcApprovalCheckpointStoreTest`（无 Run 租约仍可决定等待 checkpoint 的审批、10 线程仅 1 个 claim）。
- 迁移：`SchemaMigrationTest` 全新库与 V13→V14、V14→V15 升级；PostgreSQL 表存在性断言。
- 运行时：`AgentScopeRuntimeWriteToolTest`（超时/异常落 `UNKNOWN_OUTCOME` 且写工具调用次数为 1、重复审批不二次调用、durable 挂起不执行、恢复只执行 1 次）；`DurableApprovalRestartTest`（两个独立 Spring context/连接池共享数据库的重启、超时丢回执、两个 worker 并发领取，成功写入次数严格为 1）。
- API：`ApprovalExecutionApiTest`（401/403/404/409、auditor 只读、四眼、分页/筛选、幂等核销、核销不增加尝试次数）；`ConsoleApiTest`（审批人 Cookie/CSRF 才能访问控制台台账，管理员会话 401）。
- 前端：`ApprovalsView.test.ts`（执行页签筛选、`UNKNOWN_OUTCOME` 核销提交、冲突刷新、无原始参数展示）。
- 真实控制台 E2E：`verify-console-acceptance.ps1` 通过验收专用种子接口创建 `UNKNOWN_OUTCOME`，在审批页执行台账中可见并完成核销留痕（`execution-ledger-resolve`），核销不调用写工具。

## 未完成/后续

- 完整控制台端到端浏览器证据与真实业务 `wl95` 试点（AX-004/AX-009）。
- 多模型路由、控制台多角色/持久化会话/管理审计、策略版本与 Agent 生命周期（AX-017～019，仍属下一阶段）。
- durable 模式审批 TTL 到期调度、遗留 checkpoint 清理任务以及更丰富的续写协议。
