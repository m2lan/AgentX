# ADR 0173：运行事件 type 过滤

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0154](0154-run-events-after-filter.md)

## 背景

宿主要消费某类运行事件（如只取 `message.delta` 或 `run.completed`）时只能客户端过滤；v0.173 在 events 列表追加可选精确 `type` 过滤，可与 after 组合。

## 决策

- `RunService` 新增 `eventsAfter(principal, runId, afterSequence, String requestedType)`，旧三参重载委托 null。先 `requireOwned`，再校验 type：非 null strip 后必须 1–64 字符，否则 400 `invalid_request`；调用既有 `runs.eventsAfter` 后在公共事件上按事件 `type` 精确过滤（AND），未知类型返回空数组。无新事件/字段/schema/迁移，不改变 events 的 sequence 升序和权限。
- `RunController.events` 新增可选 `type`；当 after 与 type 均缺省保持原 `runs.events`，仅 type 时用 `after=0` 等价返回全部后过滤；非法 after/type 与越权语义不变。缺省 type 不带过滤。
- SDK `listEvents(runId,{after,type})` 仅非 undefined/null 时附加 `type` query（在 after 之后），`.d.mts` 加 `type?: string`。
- 测试扩展：`RunServiceTest` 验证 `message.delta` 类型过滤返回序列 3/4、未知类型空、空白与 65 字符 INVALID_REQUEST；`PlatformApiTest` 验证 after=2&type=message.delta 仅 delta、不含 run.completed、空白 type 400；SDK listEvents 测试断言 `?after=2&type=run.completed`。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0173c.log`。
- 全部 Node **23/23**、TypeScript strict NodeNext exit 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55504`，一次性容器已清理，日志 `target/postgres-acceptance-v0173.log`。
