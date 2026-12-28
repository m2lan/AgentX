# ADR 0220：嵌入 SDK 会话与 run 列表自动翻页迭代器

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0219](0219-embed-approval-iterators.md)、[ADR 0179](0179-session-run-list-cursors.md)

## 背景

SDK 的 `listSessions`、`listRuns`、`listOwnedRuns` 已返回 `{items,nextCursor}`，host 需手工翻页；v0.220 补齐这三个列表的 async generator 便利封装，复用既有服务端 keyset cursor 与所有权/过滤校验。

## 决策

- `iterateSessions({title,updatedAfter,updatedBefore,cursor,pageSize=50})`：循环 `listSessions({...filters,limit:pageSize,cursor:next})`，逐条 yield；`nextCursor===null` return；已有 cursor 且 `nextCursor===cursor` 抛 `Session pagination cursor did not advance`。
- `iterateRuns(sessionId,{status,createdAfter,createdBefore,cursor,pageSize=50})` 与 `iterateOwnedRuns({...same filters,pageSize=50})`：循环对应 list 方法，逐条 yield；未前进抛 `Run pagination cursor did not advance`。
- 不自动重试、不缓存 token、不绕过服务端 scope/status/time 过滤或 limit/cursor 校验；`.d.mts` 声明 `AsyncGenerator<SessionView,...>`/`AsyncGenerator<RunView,...>`；embed-sdk README 同步；无服务端/API/schema 改动。
- 新增 Node 测试（SDK 11 个，Node 总 **24**）：mock 三页（每页 pageSize=2）覆盖 sessions、session runs、owned runs；断言收集 id 序列、两页 query 与过滤（`title=Report`、`status=failed/succeeded`）、cursor 转义前的原样 query 及每次 Authorization。`iterateSessions` 请求 `?limit=2&title=Report` / `?limit=2&cursor=session_next&title=Report`；`iterateRuns` `?limit=2&status=failed` / `?limit=2&cursor=run_session_next&status=failed`；`iterateOwnedRuns` `?limit=2&status=succeeded` / `?limit=2&cursor=run_owned_next&status=succeeded`。

## 验证

- Node **24/24**、tsc strict NodeNext exit 0；日志 `target/node-v0220-*.log`。
- 无 Java 改动：默认 Maven 沿用 v0.214 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.216 **329/329**（端口 55525）。
