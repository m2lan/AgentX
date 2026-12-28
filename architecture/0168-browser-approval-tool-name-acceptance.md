# ADR 0168：真实浏览器审批 toolName 过滤验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0167](0167-approval-list-tool-name-filter.md)、[ADR 0162](0162-browser-approval-status-filter-acceptance.md)

## 背景

v0.167 在审批列表追加 toolName；v0.168 在真实 headless 浏览器 smoke 中通过无审批 Echo run 验证组合过滤的空结果与空白参数拒绝路径。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 approvals 检查后调用 `listApprovals(runId,{status:'pending',toolName:'create_refund'})` 断言空数组；再调用 `toolName:'   '`，捕获 error.status/code 断言 400/`invalid_request`；报告新增 `approvalToolNameFiltered=true`。
- 只验证空审批与参数校验，有数据的 status/toolName 过滤由 JDBC 测试覆盖；仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.167.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_3c427460405746f4a3bc4421bb9db9d0`、`chatRun=run_3eedeb2f01e84449aa48ba4a9abc15cd`、`iframeRun=run_1a6d7163a42b4324aa1a9e6b7643e3e3`，`approvalToolNameFiltered=true`、`approvalStatusFiltered=true`、`eventsAfterFiltered=true`、`sessionsTitleFiltered=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0168.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.167 生产代码，端口 55501）适用，Node 仍 **23**。
