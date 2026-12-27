# ADR 0162：真实浏览器审批 status 过滤验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0161](0161-approval-list-status-filter.md)、[ADR 0160](0160-browser-title-filter-invalid-acceptance.md)

## 背景

v0.161 的服务/JDBC/SDK 测试覆盖审批列表 status；v0.162 在真实 headless 浏览器 smoke 中通过 Echo run（无写工具审批）验证实际公开端点响应与非法参数错误码。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在成功 run 后调用 `listApprovals(runId)` 与 `listApprovals(runId,{status:'pending'})`，断言两者均为空数组；再调用 `status:'bogus'`，捕获 error.status/code 断言 400/`invalid_request`；报告新增 `approvalStatusFiltered=true`。
- 只验证空审批与非法状态，不用 Echo 冒充真实写工具审批；有审批数据的状态过滤由核心 JDBC 测试覆盖。仍仅公开 embed API、临时 SQLite/loopback/临时浏览器 profile，finally 清理；无生产/API/DB 改动。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.161.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_e518a2ad67a94501b577869d7f7cccc5`、`chatRun=run_1c34550a5ae841f7bd67298f09f119da`、`iframeRun=run_eec223803a49484d9b9d199c892e6947`，`approvalStatusFiltered=true`、`eventsAfterFiltered=true`、`sessionsTitleFiltered=true`、`sessionsTitleInvalidRejected=true`、`runsStatusFiltered=true`、`imeEnterGuarded=true`，日志 `target/browser-acceptance-v0162.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499）适用，Node 仍 **23**。
