# ADR 0194：审批投票 limit 变更后的浏览器回归验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0190](0190-approval-votes-limit.md)、[ADR 0189](0189-browser-chat-idempotency-replay-acceptance.md)

## 背景

v0.190 修改了 `ToolApprovalService.votes` 与 `ApprovalController.votes`，并在同轮通过 Maven/H2 与 PostgreSQL 实库。v0.191/192/193 主要是实库恢复、备份恢复演练和 Node 宿主验收；v0.194 在 PostgreSQL 实库恢复后再跑一次真实无头浏览器 smoke，确认既有 SDK/Web Component/iframe 路径没有回归。

## 决策

- 用当前 v0.192 JAR（包含 v0.190 limit 实现）运行 `./scripts/verify-browser-embed-acceptance.ps1`：临时服务/临时 SQLite/loopback CORS/临时浏览器 profile，finally 清理。没有新增浏览器检查或生产代码，仅是验证记录。

## 验证

- exit 0：`chatIdempotencyReplayed=true`、`chatSendReturnedRun=true`、`chatIdentityGetters=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`、`streamEventsTypeFiltered=true`、`streamEventsTypeUnknownClosed=true`、`approvalStatusFiltered=true`、`approvalToolNameFiltered=true`、`sessionsTitleFiltered=true`、`runsCreatedAfterFiltered=true`、`a11ySemantics=true`、`axTreeSemantics=true`、`lastSequence=7`、`theme=#111827`、`browser=headless-windows`，日志 `target/browser-acceptance-v0194.log`（脚本未保留 run ID 行）。
- 无代码改动：Maven 沿用 v0.190 **326/322/4 skipped**；Node/tsc **23/23**、tsc 0；PostgreSQL 实库 v0.191 **326/326**、v0.192 备份恢复演练均保持通过。
