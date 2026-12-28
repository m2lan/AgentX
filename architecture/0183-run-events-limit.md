# ADR 0183：运行事件列表可选 limit

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0173](0173-run-events-type-filter.md)、[ADR 0154](0154-run-events-after-filter.md)

## 背景

`GET /v1/runs/{runId}/events` 对长 run 会返回全部事件；调用方可能只需要前 N 条增量。v0.183 在既有 after/type 过滤后增加可选 `limit` 上限，不改变缺省全量语义。

## 决策

- `RunService.eventsAfter` 新增五参 `(principal,runId,afterSequence,requestedType,Integer requestedLimit)`；旧四参/三参重载委托 null。先 `requireOwned`、type 校验（不变），再校验 limit：非 null 必须 1–500，否则 400 `invalid_request`。读取既有 `runs.eventsAfter` 后按 type 精确过滤，再按原 sequence 升序截取前 N 条；不新增响应头/字段、不改变 after/type/无权 404 语义。调用方需要下一页时可用最后一条 `sequence` 作为下一次 `after`；返回不足 N 条时才可认为已尽（等于 N 时可能还有更多，没有新的 has-more 标志）。
- `RunController.events` 新增可选 `limit`；after/type/limit 均缺省仍走原 `runs.events`。
- SDK `listEvents(runId,{after,type,limit})` 仅非 undefined/null 时依次附加 query（after→type→limit），`.d.mts` 加 `limit?: number`。
- 测试：`RunServiceTest` 验证 type+limit 返回首条、limit 0/501 INVALID_REQUEST；`PlatformApiTest` 验证 after=2&type=message.delta&limit=1 仅 sequence3（不含4）、limit=0 为 400；SDK listEvents query 为 `?after=2&type=run.completed&limit=1`。无 schema/迁移/新事件。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0183.log`。
- Node **23/23**、tsc strict NodeNext exit 0（`target/node-v0183-*.log`）。PostgreSQL 未重跑：Docker Desktop 引擎仍不可用（`verify-postgres.ps1` 报 Docker engine not running，`target/postgres-acceptance-v0183.log`）；最后成功 PG 仍为 v0.175 **326/326**（端口 55505）。
