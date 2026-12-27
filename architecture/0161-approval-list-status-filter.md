# ADR 0161：审批列表 status 过滤

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0127](0127-session-rename-api.md)

## 背景

`GET /v1/runs/{runId}/approvals` 返回 run 的全部审批；宿主需要按状态展示待处理/终态。v0.161 在不改变授权、脱敏或字段的前提下增加可选精确状态过滤。

## 决策

- `ToolApprovalService` 新增 `list(String runId, String requestedStatus)` 与 `list(Principal actor, String runId, String requestedStatus)`，旧两参/单参重载委托 null。非 null status strip+uppercase 解析 `ToolApprovalStatus`（pending/approved/rejected/cancelled/expired/executed/failed，大小写不敏感）；非法 400 `invalid_request`。先用既有 `requireViewableRun` 授权；先执行原 `list` 的 PENDING→CANCELLED 归一化，再对结果按精确状态过滤；仍返回同一 `ToolApproval[]` 及 `ToolApprovalView[]`，参数保密与字段/排序不变。
- `ApprovalController.list` 接可选 `status` 并调用带过滤的服务方法；SDK `listApprovals(runId,{status}={})` 仅 status 非 undefined/null 时加 `status` query，`.d.mts` 用七个状态小写字面量联合。无 schema/迁移/事件。
- 测试：`ToolApprovalServiceTest` 首个流程在 EXECUTED 后断言 status=executed 返回该审批、PENDING 空、bogus 为 INVALID_REQUEST；SDK approvals 测试扩展现有 server 断言 `listApprovals('run_1',{status:'pending'})` 的 `?status=pending` query。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0161b.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55499`，一次性容器已清理，日志 `target/postgres-acceptance-v0161.log`。
