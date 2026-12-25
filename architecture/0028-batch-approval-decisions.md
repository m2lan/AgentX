# ADR 0028：批量审批决策

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0011](0011-write-tool-approvals.md)、[ADR 0014](0014-approval-events-and-argument-retention.md)、[ADR 0017](0017-independent-approver-role-and-four-eyes.md)、[ADR 0018](0018-approver-pending-queue.md)、[ADR 0024](0024-approval-queue-filters-and-cursor.md)

## 背景

v0.16–v0.24 已经提供带过滤和 keyset 游标的跨 run 待审批队列，但审批人处理一页待办时只能逐条调用
`POST /v1/runs/{runId}/approvals/{approvalId}/approve|reject`。逐条请求没有改变授权规则，却让人自然希望有一个“批量批准”接口。若直接做一个“按查询条件批准全部”的接口，很容易绕过四眼模式、扩大到筛选结果之外或变成无法追责的自动批准；同时，批量写入会引入部分成功语义，必须显式定义而不是假装原子。

本轮只提供**逐项、显式、非原子的批量决策输入**：最多 50 条明确列出 `runId`/`approvalId`/`decision` 的请求，逐项复用现有单条决定服务。没有条件批准、自动批准、多级审批或后台批处理。

## 决策

### 1. API 与响应形状

新增 `POST /v1/approvals/batch-decide`，需要与既有审批 API 相同的 embed bearer token：

```json
{
  "decisions": [
    {"runId": "run_...", "approvalId": "apr_...", "decision": "approve"},
    {"runId": "run_...", "approvalId": "apr_...", "decision": "reject"}
  ]
}
```

请求结构合法时返回 `200`：

```json
{
  "results": [
    {"index": 0, "ok": true, "approval": {"status": "approved"}, "error": null},
    {"index": 1, "ok": false, "approval": null,
     "error": {"code": "not_found", "message": "Approval not found"}}
  ]
}
```

- `decisions` 必须包含 1–50 项；`decision` 只接受小写 `approve`/`reject`；`runId` 和 `approvalId` 必须是 1–160 字符的字符串；同一批次内 `approvalId` 必须唯一。空列表、缺失/null、超限、未知 decision、空白/过长 ID、重复 approvalId、畸形 JSON 在调用任何决定前整体返回 `400 invalid_request`。
- 响应 `results[]` 与输入下标一一对应，包含 `index`、`ok`；成功项的 `approval` 是既有 `ToolApprovalView`（与单条决定相同，含当前调用者可查看的 arguments），失败项的 `approval` 为 `null`，`error` 只包含平台既有安全语义的 `code`/`message`。不会把逐项失败作为整个 HTTP 400/403/404：由于批次可以部分成功，结构合法的请求统一 `200`，客户端必须检查每个 `ok`。
- 不新增公共事件、事件字段、审批视图字段、路由响应头或数据库列；成功状态迁移仍由既有存储在同一事务写 `approval.decided`。没有新增表、迁移，schema 版本保持 5。

### 2. 逐项复用授权与状态迁移

`ToolApprovalService.decideBatch(Principal, List<ApprovalDecision>)` 负责业务规则，HTTP 适配器只把 wire 的 `approve`/`reject` 映射为布尔决定并包装视图。核心先完成整个请求的结构校验，再按输入顺序对每一项调用既有的
`decide(actor, runId, approvalId, approve)`。因此每一项仍受以下全部约束，批量不会放宽其中任何一条：

- 必须是认证后 token 的 tenant/workspace/agent；run 的 owner 或同作用域带 `approver` 角色的主体才可查看；未知或跨作用域资源返回 `not_found`（不区分存在性）。
- 默认允许 owner 决定自己的审批；`agentx.approval.require-independent-approver=true` 时 owner 仍是 `forbidden`，需要另一个同作用域且有 `approver` 角色的主体。批量请求不可能绕过四眼。
- approval 必须存在且属于该 `runId`；拒绝/批准只对 RUNNING run 的 PENDING 审批生效，重复相同决定幂等，相反决定或已终结审批是 `conflict`，run 已结束时按既有的取消/冲突语义处理。
- 没有按 `toolName`、`externalUserId`、游标或查询条件自动选择审批的入口；请求必须逐条列出 ID，且不会顺带批准同一 run 的其他审批。

### 3. 非原子语义与错误隔离

批次不是单个数据库事务，也没有跨项回滚或“全有/全无”保证：每项由既有 `ToolApprovalStore` 在独立事务中完成条件状态迁移与事件写入；前面项成功后，后面项的 `not_found`/`forbidden`/`conflict` 不会撤销前面已提交的状态。`results[]` 明确报告每项结局，调用方不能把 `200` 当成整批成功，也不能把失败项当作“从未决定”。同一请求中的重复 approvalId 在结构校验时拒绝，避免同一审批出现两个相互矛盾的目标状态；重试同一批次时，已成项的相同决定保持幂等，相反决定/冲突项继续返回失败。

批处理只减少请求往返，不改变 worker 阻塞等待审批的模型，也不实现“审批等待释放槽位”、条件批准、多级批准、审批理由/评论、后台任务或补偿。

### 4. 验证与实现的模块边界

- `agentx-core`：新增 `ApprovalDecision` 与 `ApprovalBatchResult` 值对象，并在 `ToolApprovalService.decideBatch` 中实现结构校验、逐项调用与安全错误结果；常量 `MAX_BATCH_DECISIONS=50`。
- `agentx-protocol`：新增 `ApprovalBatchRequest`、`ApprovalBatchDecision`、`ApprovalBatchResponse`、`ApprovalBatchResultView`，全部是无框架依赖的 wire 类型。
- `agentx-server` 的 `ApprovalController` 增加端点，解析决定字符串并映射核心结果到协议视图；授权和状态迁移留在核心服务，不写进 Controller。
- CORS 已允许 `/v1/**` 的 POST 和 `Authorization`/`Content-Type`，无需新增允许头；不新增管理接口或跨域放宽。
- 未改动 JDBC 迁移/状态机；因此不需要 PostgreSQL 实库验收，也未在本机重跑（Docker 不可用）。

## 非目标与限制

- 不提供“按待审批队列过滤条件批量批准全部”、基于规则/金额/工具名的条件批准、多级或双人顺序审批、审批理由/评论、撤销已批准决定、批量取消 run 或补偿对账。
- 不保证整批原子性或跨项顺序之外的任何执行顺序；批次不重试，不自动重试失败项。
- 不新增审批推送、审批人目录、权限等级或队列排序；仍由既有待办队列和单条 API 组合使用。

## 验证

- 新增 `ApprovalBatchApiTest`（2 个，默认 H2 端到端，四眼模式开启）：
  - 逐项结果和部分失败：owner 批量决定被逐项 `forbidden` 且审批仍 PENDING；同作用域 `approver` 在一个批次内成功批准/拒绝多个审批，同时验证错误 `runId`/未知 approvalId/跨租户 run 返回逐项 `not_found`、成功项有 `decidedBy`，后续项失败不回滚已成功项；重复同决定幂等、相反决定 `conflict`；未涉及的审批保持 PENDING。
  - 结构校验：空/缺失 body、空决策、null 项、未知 decision、空白 `runId`、空白或过长 `approvalId`、重复 approvalId、51 项、畸形 JSON 都在决定前返回 `400 invalid_request` 且审批仍 PENDING；无 bearer 返回 `401`；合法 approver 请求可批准。
- 全量 `mvn test`：**206 个测试，202 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收因未设置 `AGENTX_PG_TEST_URL` 跳过）；无数据库迁移，schema 版本保持 5。
