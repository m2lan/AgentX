# ADR 0164：API 审计边界同步 admin 时间线

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0163](0163-audit-boundary-doc-sync.md)、[ADR 0145](0145-admin-audit-timeline.md)

## 背景

v0.163 修正了 README，但 `architecture/API.md` 错误语义后仍写“当前审计查询……没有……时间分桶”。该句没有区分 scoped auditor 与 admin 全局视图，会误导 admin 时间线使用。

## 决策

- 更新 API 审计边界段落：明确 scoped auditor 查询仍无保留期配置、后台导出任务、时间分桶或客户端自选排序；补充 admin-key-only 视图有 v0.132/v0.133 跨 scope 列表与同步导出、v0.122 全局聚合、v0.145 UTC hour/day 时间线（仅计数/工具名、窗口≤31 天）。保留既有 toolName/SIEM/V9 语义。仅文档。

## 验证

- 无生产/API/DB/测试变更；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.161 生产代码，端口 55499），Node 仍 **23**。
