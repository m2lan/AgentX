# ADR 0209：真实浏览器 approvals 空页与非法 cursor 验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0206](0206-run-approvals-cursor.md)

## 背景

v0.206 的 run approvals cursor 已有服务/API/SDK 测试，v0.209 在真实浏览器 + Echo run（无写工具审批）上补走 `listApprovalsPage` 的公开 SDK→HTTP 路径，验证空页和 cursor 拒绝跨 origin 可读。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在既有 listApprovals 空数组断言后调用：
  - `client.listApprovalsPage(started.runId,{limit:1})`，断言 `items` 为空数组、`nextCursor===null`；
  - `listApprovalsPage(started.runId,{limit:1,cursor:'not-a-cursor'})`，捕获并断言 400 `invalid_request`；
  - 报告新增 `approvalsPageCursor=true`。
- 仅验收无生产/API/DB 改动；临时服务/SQLite/loopback/CORS/profile finally 清理。

## 验证

- 0.208 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0209-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_10b84dc8ffc744c6ab92321a53144a51`、`lastSequence=7`、`approvalLimitFiltered=true`、`approvalsPageCursor=true`。`target/browser-acceptance-v0209.log` 仅脚本保留的末 30 行片段。
- 无 Java 改动：Maven 沿用 v0.208 **326/322/4 skipped**；Node/tsc 沿用 v0.207 **23/23**、tsc 0；PostgreSQL 16 v0.208 重跑 **326/326**（端口 55517）保持。
