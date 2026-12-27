# ADR 0150：run status 过滤分页测试

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0148](0148-session-run-status-filter.md)

## 背景

v0.148 已实现按 status 过滤后 keyset 分页，但原测试每种状态最多一条，未覆盖过滤序列自身跨页。v0.150 仅扩展测试，不修改生产代码。

## 决策

- `RunServiceTest.listRunsUsesOwnedSessionAndKeysetPagination` 在原有未过滤断言后追加第二个 succeeded run `run_e`（base+10s，晚于 run_b），先断言 `status=succeeded limit=10` 为 `[run_e,run_b]`，再以 limit=1 调用两次：首页 `[run_e]` + 非空 cursor，下一页 `[run_b]` + 空 cursor，证明过滤序列内 keyset 不混入 failed/queued。
- `JdbcRunStoreListBySessionTest` 在已完成过滤断言后追加 succeeded `run_e`（base+4s），以 limit=1 调用五参 `listBySession(...,RunStatus.SUCCEEDED)`，首尾页仍为 run_e→run_b。无 API/DB/生产变化，Maven 计数不变。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0150.log`。
- 生产代码与 v0.148 相同：PostgreSQL 16 **326/326**（端口 55495）适用；Node 仍 **23**。
