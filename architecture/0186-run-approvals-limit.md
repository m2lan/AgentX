# ADR 0186：run 审批列表可选 limit

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0167](0167-run-approvals-tool-name-filter.md)、[ADR 0161](0161-approval-status-filter.md)

## 背景

`GET /v1/runs/{runId}/approvals` 对审批较多的 run 会返回全部记录。v0.186 增加可选 `limit`，与 events list 的限页方式保持一致但不新增游标头。

## 决策

- `ToolApprovalService.list(runId,status,toolName)` 保留并委托新增四参 `(runId,status,toolName,Integer requestedLimit)`；增加有授权版五参 `(actor,runId,status,toolName,limit)`（旧四参委托 null）。保持 `requireViewableRun`、非 RUNNING run 的 PENDING→CANCELLED 归一化、status/toolName 校验与 AND 过滤不变。limit 非 null 必须 1–200，否则 400 `invalid_request`；在归一化和过滤后按存储原创建顺序返回前 N 条（`subList`），不新增响应头/字段/游标/权限；不足 N 条才可认为已尽。
- `ApprovalController.list` 新增可选 `limit` 并仍映射 `ToolApprovalView`（fields/参数保密不变）。
- SDK `listApprovals(runId,{status,toolName,limit})` 仅非 undefined/null 时按 status→toolName→limit 附加 query；`.d.mts` 加 `limit?: number`。
- 测试：`ToolApprovalApiTest` 在 run 有两个审批后请求 `?limit=1` 断言只返回 apr_api_1、不含 apr_api_2，并断言 limit 0/201 为 400；SDK 测试 query 为 `?status=pending&toolName=create_refund&limit=1`。无 schema/迁移/新事件。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0186.log`）。
- Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0186-*.log`）。Docker Desktop 引擎仍不可用（本轮 `docker version` 仍 npipe 失败），PG 未重跑；最后成功 PG 仍为 v0.175 **326/326**（端口 55505）。
