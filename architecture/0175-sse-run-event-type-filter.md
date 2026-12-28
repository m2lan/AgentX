# ADR 0175：SSE 事件流 type 过滤

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0173](0173-run-events-type-filter.md)

## 背景

v0.173 已对非流式 events 列表提供 type 过滤；实时 SSE 消费仍会发送全部事件。v0.175 将同一精确类型过滤扩展到 SSE。

## 决策

- `RunEventStreamService.open(principal,runId,afterSequence)` 旧签名保留并委托 null；新增四参 `open(..., String requestedType)`。在既有 `after` 非负检查并 `runs.requireOwned` 后校验 type（strip 后 1–64 字符，否则 400 `invalid_request`）；pump 用既有 `runs.eventsAfter` 读取全部事件，仅对匹配 type 的事件 `emitter.send`，但**每个事件无论是否匹配都推进内部 cursor**，避免重复读取；run 终态仍正常 `emitter.complete()`（即使没有匹配事件）。事件 id 仍是原 sequence，after/Last-Event-ID 和公共 RunEvent 字段不变；未知型合法但无 data 事件。
- `RunController.stream` 新增可选 `type` 并传给 `streams.open`；无 schema/迁移/新事件，权限仍 requireOwned。
- SDK `streamRun(runId,{after=0,signal,type})` 在 type 非 undefined/null 时把编码后的 type 追加到 SSE URL query，`.d.mts` 加 `type?: string`。
- 测试：`PlatformApiTest.sseReplaysStoredEventsAndClosesAtTerminalState` 新增 `after=0&type=message.delta` 全为 delta 且非空、空白 type 400；SDK streamRun 测试验证 `after=2&type=run.completed` URL。

## 验证

- 默认 `mvn test`：第一次运行 `PersistenceRestartTest` 收尾删除临时 SQLite `agentx-queue.db` 时 Windows 文件占用导致扩展上下文关闭失败（`target/maven-test-v0175.log`，非断言失败）；重跑 **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0175b.log`）。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55505`，一次性容器已清理，日志 `target/postgres-acceptance-v0175.log`。
