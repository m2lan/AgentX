# ADR 0187：真实浏览器审批列表 limit 验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0186](0186-run-approvals-limit.md)、[ADR 0168](0168-browser-approval-tool-name-filter-acceptance.md)

## 背景

v0.186 的服务/API 测试验证了 run 审批列表的 limit 截断与边界；v0.187 在真实 headless 浏览器 smoke 中补验 SDK 查询参数的公开路径和零 limit 的错误协商。Echo run 没有审批记录，因此浏览器只验证空数组保持与 400，截断由默认 Maven 的 `ToolApprovalApiTest` 覆盖。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在审批 toolName 非法值检查后调用 `client.listApprovals(runId,{limit:1})`，断言仍是空数组；调用 `{limit:0}` 捕获 error，断言 `status===400`、`code==='invalid_request'`；输出新增 `approvalLimitFiltered=true`。不新增服务端行为/字段/事件，临时服务/SQLite/loopback/profile finally 清理。

## 验证

- 0.186 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0：`approvalLimitFiltered=true`、`approvalStatusFiltered=true`、`approvalToolNameFiltered=true`、`eventsLimitFiltered=true`、`streamEventsTypeFiltered=true`、`chatIdentityGetters=true`、`lastSequence=7`、`theme=#111827`，日志 `target/browser-acceptance-v0187.log`（脚本未保留 run ID 行）。
- 无 Java 改动：Maven 沿用 v0.186 **326/322/4 skipped**；Node/tsc 沿用 v0.186 **23/23**、tsc 0；Docker Desktop 引擎仍不可用，PG 未重跑，最后成功 v0.175 **326/326**（端口 55505）。
