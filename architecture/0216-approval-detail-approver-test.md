# ADR 0216：同 scope approver 审批详情读取验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0211](0211-single-approval-get.md)、[ADR 0015](0015-approval-access.md)

## 背景

v0.211 的单个审批详情复用 `requireViewableRun`，允许同 tenant/workspace/agent 且带 `approver` 角色的主体查看；此前 API 成功路径只测了 run owner，未直接测 approver 在详情路由上的读取。

## 决策

- 扩展 `ToolApprovalApiTest`：`tokens.issue("tenant-approval","workspace-1","carol","agent-1",60,List.of("approver"))` 得到同 scope approver token；`GET /v1/runs/{runId}/approvals/apr_api_1` 断言 200、approvalId 正确并返回 arguments（amount=42）；保留 bob（无 approver）详情 404。仅测试/文档，无生产/API/DB/schema 改动。

## 验证

- 默认 Maven **329 run / 325 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0216.log`）；Node/tsc 沿用 v0.207 **23/23**、tsc 0。
- 真实 PostgreSQL 16 实库 `verify-postgres.ps1 -HostPort 55525` 全量 **329/329**、`PostgreSQL acceptance passed`、容器清理，日志 `target/postgres-acceptance-v0216.log`。
