# ADR 0146：审计时间线多桶分页测试

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0145](0145-admin-audit-timeline.md)

## 背景

v0.145 的 controller 测试只覆盖单个小时桶；时间线的核心价值是跨多个桶和时间顺序。v0.146 在 `ToolCallAuditServiceTest` 现有分页测试上扩展多桶与分页断言，不增加生产代码。

## 决策

- 将 `summaryDefaultStoreImplementationReadsEveryPageWithoutDuplicates` 的测试 store 改为同时实现 `findToolCalls`/`findToolCallsAll` 的匿名 `AuditStore`：第一页 500 条 `lookup_customer` started 事件在 08:00–08:08，第二条在 09:00 的 `create_note` completed。
- 调大测试 summary 窗口为 `[NOW-1s, NOW+7200s)`，保留原汇总断言后，调用 `timelineAll(...,"hour")`：断言读取次数从 2 增至 4、两桶 bucketStart 分别为 NOW 与 NOW+3600、第一桶 total/started=500/500、第二桶 total/completed=1/1；随后以 `bucket="minute"` 断言 400 且不再读取 store。无生产行为/API/DB 变更，Maven 测试计数不变。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0146.log`。
- 生产代码与 v0.145 相同：PostgreSQL 16 **326/326**（v0.145 实库验收，端口 55494）适用。Node 仍 **23**。
