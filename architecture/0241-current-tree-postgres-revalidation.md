# ADR 0241：当前树 PostgreSQL 16 实库复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0236](0236-current-tree-maven-and-browser-revalidation.md)、[ADR 0225](0225-current-tree-maven-postgres-revalidation.md)

## 背景

最近一次 PostgreSQL 16 全量验收为 v0.225；之后在 v0.226–v0.240 修改了 SDK 取消语义、Chat、文档并推进 POM，但未对当前树重新跑实库全套。需要确认迁移校验、实库并发/持久化与所有 PostgreSQL 验收仍通过。

## 决策与验证

- 在 v0.240 当前树运行：
  ```powershell
  .\scripts\verify-postgres.ps1 -HostPort 55526 -MavenRepoLocal 'target\build-m2'
  ```
  日志 `target/postgres-acceptance-v0241.log`。
- 结果：**329 run / 0 failures / 0 errors / 0 skipped**，`PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55526/agentx_test`；脚本清理一次性 `agentx-pg-verify` 容器，`docker ps` 确认无残留。
- 本轮不改代码/测试/迁移/配置；默认 SQLite Maven 基线沿用 v0.236 当前树 **329/325/4 skipped**；Node 沿用 v0.238 **25/25**/tsc 0；真实浏览器沿用 v0.238 Edge/v0.239 Chrome 日志。该实库验收仍是当前树回归，不改变真实外部 MCP/业务系统阻塞状态。
