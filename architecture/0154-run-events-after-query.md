# ADR 0154：公开运行事件列表 after 增量查询

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0080](0080-session-run-list-pagination.md)、[ADR 0048](0048-embed-sdk.md)

## 背景

公开 `GET /v1/runs/{runId}/events` 此前总是返回全部事件；SDK 有 `streamRun({after})` 与 `waitForRun`，但轮询调用方只能自行在客户端过滤已读事件。内部 `RunService.eventsAfter` 已存在；v0.154 将其作为同一 run owner 边界内的可选增量读取公开。

## 决策

- `RunController.events` 接收可选 `@RequestParam Long after`：null 调用原 `runs.events`，非空调用 `runs.eventsAfter`。负数沿用存储校验返回 400 `invalid_request`；run 所有权/404 与公共 `RunEvent[]`/字段/顺序不变，不新增事件/表/迁移。
- SDK `listEvents(runId,{after}={})` 仅在 after 非 undefined/null 时用 URLSearchParams 附加 `after=<number>`；省略保持无 query 的既有路径；`.d.mts` 为 `listEvents(runId, options?:{after?:number})`。
- 测试：`RunServiceTest.eventsAfterReturnsOnlyTheTail` 增加负值 INVALID_REQUEST 断言；SDK streamRun 测试（名字扩展为 listEvents resumes with after）在同一本地 server 上验证无 after 路径 `/v1/runs/run_1/events` 与 `after=2` 路径 `/v1/runs/run_1/events?after=2`、嵌入 bearer。Node 测试方法数不变仍 23，Maven 计数不变。

## 验证

- 默认 Maven **326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0154.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55497`，一次性容器已清理，日志 `target/postgres-acceptance-v0154.log`。
