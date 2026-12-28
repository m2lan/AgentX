# ADR 0167：审批列表 toolName 过滤

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0161](0161-approval-list-status-filter.md)

## 背景

v0.161 审批列表支持 status 过滤；宿主按某个工具查看该 run 的审批仍需客户端过滤。v0.167 增加可选精确 toolName 过滤，可与 status 组合。

## 决策

- `ToolApprovalService` 增加 `list(String runId, String requestedStatus, String requestedToolName)` 与 `list(Principal actor, String runId, String requestedStatus, String requestedToolName)`；旧单参/两参/三参重载委托新方法。toolName 非 null 时 strip 后必须 1–128 字符，空白/超长 400 `invalid_request`；status 校验沿用。先 `requireViewableRun`；先执行既有非 RUNNING 的 PENDING→CANCELLED 归一化，再按 status 与 toolName 精确 AND 过滤；返回同一 `ToolApproval`/`ToolApprovalView[]`、顺序与参数保密规则。
- `ApprovalController.list` 接收可选 `toolName`；SDK `listApprovals(runId,{status,toolName})` 仅非 undefined/null 时把 status、toolName 依次加到 query（顺序 status→toolName），`.d.mts` 增加 `toolName?: string`。无 schema/迁移/事件。
- 测试：`ToolApprovalServiceTest` 首个流程在 EXECUTED 后验证 `(executed," create_refund ")` 返回该审批、不匹配 `create_note` 空、空白与 129 字符 INVALID_REQUEST；SDK approvals 测试扩展 query 为 `?status=pending&toolName=create_refund`。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0167.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55501`，一次性容器已清理，日志 `target/postgres-acceptance-v0167.log`。
