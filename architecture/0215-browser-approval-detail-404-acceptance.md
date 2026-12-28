# ADR 0215：真实浏览器单个审批详情缺失 404 验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0211](0211-single-approval-get.md)、[ADR 0209](0209-browser-approvals-page-acceptance.md)

## 背景

v0.211 新 GET 单条审批路由已有 API/SDK 测试；v0.215 用真实浏览器 + Echo run 验证公开 SDK `getApproval` 对不存在 approvalId 返回安全 404，覆盖端到端错误解包。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 approvals page / invalid cursor 断言后调用 `client.getApproval(started.runId, 'apr_missing_browser')`，捕获并断言 error.status 404、error.code `not_found`；报告新增 `approvalDetailMissing404=true`。不新增生产/API/DB 改动，临时服务/SQLite/loopback/CORS/profile finally 清理。

## 验证

- 0.214 JAR 实跑 `./scripts/verify-browser-embed-acceptance.ps1` exit 0，完整输出 `target/browser-acceptance-v0215-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_9050a03be1cf4d49879061eaeebb93ec`、`chatRun=run_628074003064430a92176ebd05869ebd`、`iframeRun=run_ec829ca392be48669ff0110a51f5e49e`、`lastSequence=7`、`approvalsPageCursor=true`、`approvalDetailMissing404=true`。`target/browser-acceptance-v0215.log` 仅脚本末 30 行片段。
- 无 Java 改动：Maven 沿用 v0.214 **329/325/4 skipped**；Node/tsc 沿用 v0.207 **23/23**、tsc 0；PostgreSQL 16 v0.214 **329/329**（端口 55524）保持。
