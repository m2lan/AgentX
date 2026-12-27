# ADR 0163：README 审计边界同步 admin 时间线

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0145](0145-admin-audit-timeline.md)、[ADR 0162](0162-browser-approval-status-filter-acceptance.md)

## 背景

README 当前边界仍写“仍没有……时间分桶/多维度聚合”，但 v0.145 已提供 admin-only 全局 UTC hour/day 时间线，v0.122/v0.132/v0.133 已提供全局聚合/列表/导出。该句会误导用户。

## 决策

- 更新 README 审计边界 bullet：保留 scoped auditor 列表/导出/聚合/SIEM 描述，补充 v0.132/v0.133 admin 全局列表与导出、v0.122 全局聚合、v0.145 admin 全局 UTC hour/day 时间线（仅计数/工具名）；剩余边界改为“仍没有通用审计平台、保留期配置、任意自定义时间桶/跨 scope 下钻聚合、死信队列或逐条重放”。
- 无生产/API/DB/测试改动，仅文档同步。

## 验证

- 文档仅有 README/CHANGELOG/ADR/AGENTS/runbook/版本号更新；无代码或测试计数变化。Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node 仍 **23**。
