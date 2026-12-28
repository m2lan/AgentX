# ADR 0222：分页迭代器 cursor 未前进保护测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0217](0217-embed-iterate-events.md)、[ADR 0221](0221-embed-pending-audit-iterators.md)

## 背景

v0.217–v0.221 共新增 8 个 async generator 自动翻页方法；每个方法都有“已有 cursor 且服务端返回相同 cursor/未前进时抛错”的防无限循环保护。此前测试只覆盖正常翻页，未直接验证异常服务端行为。

## 决策

- 新增 Node 测试 `pagination iterators reject cursors that do not advance`：
  - mock server 对每个分页路径均返回一条 item 和与请求相同的 next cursor（events 用 after=3/header `X-AgentX-Run-Event-Next-After: 3`）。
  - 依次对 `iterateEvents`、`iterateApprovals`、`iterateApprovalVotes`、`iterateSessions`、`iterateRuns`、`iterateOwnedRuns`、`iteratePendingApprovals`、`iterateAuditToolCalls` 调用并消费，断言抛对应固定错误：
    - Event pagination cursor did not advance
    - Approval / Approval vote / Session / Run / Audit pagination cursor did not advance
  - 断言总共只发出 8 次请求（每个迭代器一次），防止读到相同 cursor 后继续循环。
- 仅测试/文档，无生产/SDK 行为/服务端/API/schema 改动；SDK 测试数 12，Node 总 **25**。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0222-*.log`。
- 无 Java 改动：默认 Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
