# ADR 0204：run events 截断后续 sequence 响应头

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0183](0183-run-events-limit.md)、[ADR 0184](0184-browser-events-limit-acceptance.md)

## 背景

v0.183 的 events `limit` 能截断但只能让调用方从最后一条 sequence 推断下一 `after`。v0.204 在确实截断时返回 `X-AgentX-Run-Event-Next-After`，并把该值包装进 SDK `listEventsPage`，让分页续传语义明确。

## 决策

- 新增 core `RunEventPage(List<RunEvent> items, Long nextAfter)` record；`RunService.eventsAfterPage` 复用 after/type/limit 校验与 `requireOwned`，过滤后若 `filtered.size()>limit`，返回前 limit 条并设 `nextAfter` 为本次最后一条 sequence，否则 `nextAfter=null`；旧 `eventsAfter` 委托其 `items()`，行为/计数不变。
- `RunController.events` 改为 `ResponseEntity<List<RunEvent>>`：无过滤参数仍返回 `runs.events` 无头；其它路径使用 `eventsAfterPage`，仅 `nextAfter!=null` 设置 `X-AgentX-Run-Event-Next-After`；响应体仍兼容。`NEXT_EVENT_AFTER_HEADER` 加入 CORS exposedHeaders（不新增 `*` / credentials）。
- SDK 新增 `listEventsPage(runId,{after?,type?,limit?})` 通过 `requestWithMeta` 返回 `{items,nextAfter}`：头不存在 null，存在转 Number（服务端仅写整数）；旧 `listEvents` 不变；`.d.mts`/README 同步。
- 测试：PlatformApiTest 断言截断层 header=3、后续不截断（limit=50）无该头；SDK mock 增加 limit=1 头并断言 `{items,nextAfter:3}` 与无头 `nextAfter:null`，同时保留 listEvents query/Authorization/SSE 断言。不是授权凭证，不改变 scope；无 schema/迁移/事件字段。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0204.log`）；Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0204-*.log`）。
- 真实 PostgreSQL 16 实库：`verify-postgres.ps1 -HostPort 55513` 全量 **326 run / 326 pass / 0 skipped**，`PostgreSQL acceptance passed`，临时容器清理，日志 `target/postgres-acceptance-v0204.log`。
