# ADR 0152：审计时间线 day 桶测试

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0145](0145-admin-audit-timeline.md)、[ADR 0146](0146-audit-timeline-multibucket-test.md)

## 背景

时间线接口支持 `hour`/`day`，但 v0.146 的核心测试只验证 hour 桶。v0.152 在同一组 500+1 跨页事件上补充 day 桶断言，不修改生产代码。

## 决策

- 在 `ToolCallAuditServiceTest.summaryDefaultStoreImplementationReadsEveryPageWithoutDuplicates` 的 hour 断言后，以同一 `[NOW-1s,NOW+7200s)` 查询调用 `timelineAll(...,"day")`：断言总 store reads 4→6，返回 1 个桶，bucketStart 为 `2026-12-24T00:00:00Z`；summary total/started/completed=501/500/1。随后非法 bucket 不读 store 的 reads 断言更新为 6。
- 无 API/DB/生产代码变化，Maven 测试方法计数不变。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0152.log`。
- 生产代码与 v0.148 相同：PostgreSQL 16 **326/326**（端口 55495）适用；Node 仍 **23**。
