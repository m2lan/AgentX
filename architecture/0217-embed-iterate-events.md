# ADR 0217：嵌入 SDK 事件自动翻页迭代器

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0204](0204-run-events-next-after.md)、[ADR 0193](0193-node-host-sdk-limit-acceptance.md)

## 背景

v0.204 的 `listEventsPage` 已暴露 run events keyset 分页的 `nextAfter`，host 必须自行循环；常见需求是读取全部后续事件（如终态轮询）。v0.217 提供只读 async generator 包装，仍复用公开 `GET /v1/runs/{runId}/events` 与既有 `X-AgentX-Run-Event-Next-After` 头。

## 决策

- `AgentXEmbedClient.iterateEvents(runId,{after,type,pageSize=100}={})` 为 async generator：维护 `cursor=after`；循环 `listEventsPage(runId,{after:cursor,type,limit:pageSize})`；逐条 `yield page.items`；`page.nextAfter === null` 时 return。
- 如果已有 cursor 且 `page.nextAfter <= cursor`，抛固定 `Event pagination cursor did not advance`，避免错误服务端导致的无限循环；不重试、不缓存 token、不绕过 scope/limit 校验。
- `.d.mts` 声明 `AsyncGenerator<RunEvent, void, void>`；embed-sdk README 同步；不新增服务端 API/schema/事件。
- Node 测试扩展现有 events 用例（仍 10 个 SDK 测试）：mock 为 `limit=2` 返回第一页 seq1/2 与 nextAfter=2，`after=2&limit=2` 返回 seq3 无 nextAfter；断言 `iterateEvents(...,{pageSize:2})` 产出 [1,2,3] 且仅发两次带预期 query/Auth 的请求。tsc strict NodeNext exit 0。

## 验证

- 全部 Node 测试 **23/23**（SDK 10 + chat 7 + iframe config 4 + iframe host 2），tsc strict NodeNext exit 0；日志 `target/node-v0217-*.log`。
- 无 Java 改动：默认 Maven 沿用 v0.214 **329 run / 325 pass / 4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
