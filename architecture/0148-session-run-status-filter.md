# ADR 0148：会话 run 列表 status 过滤

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0080](0080-session-run-list-pagination.md)、[ADR 0074](0074-embed-sdk-session-list.md)

## 背景

`GET /v1/sessions/{sessionId}/runs` 只支持 limit/cursor 分页；宿主想展示失败/等待审批的 run 时需要拉全量再过滤。v0.148 在服务端分页前增加可选精确状态过滤，并同步 SD​​K。

## 决策

- `RunStore` 增加默认 `listBySession(..., RunStatus status)` 重载：null 委托原方法，不支持过滤的存储抛 UnsupportedOperationException；`InMemoryRunStore` 和 `JdbcRunStore` 覆盖并在过滤后执行原有 `(created_at DESC, run_id DESC)` keyset 与 LIMIT（JDBC 用参数化 `AND status = ?`）。旧四参方法保留并委托 null。
- `RunService.listRuns(..., String status)` 保留旧四参重载；status 可省略/null，非空时 `strip().toUpperCase(Locale.ROOT)` 解析 `RunStatus`，非法值返回 400 `invalid_request`（合法 queued/running/succeeded/failed/cancelled，大小写不敏感）。先做 session 所有权与 limit/cursor 校验，状态过滤在 store 内先于 limit，过滤后的 next cursor 仅在该状态序列内续页。
- `RunController` 给 `/v1/sessions/{sessionId}/runs` 增加 `status` 参数；SDK `listRuns(sessionId,{limit?,cursor?,status?})` 仅在 status 非 undefined/null 时加入 query，`.d.mts` 用 `RunView['status']` 联合类型。测试扩展现有 `RunServiceTest` 与 `JdbcRunStoreListBySessionTest`（SUCCEEDED/FAILED 过滤、非法 status）及 SDK listRuns 查询顺序；无 schema/迁移/事件、不改授权/可读字段。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0148c.log`。
- 全部 Node 测试 **23/23**（SDK 10、chat 7、iframe-config 4、iframe-host 2），TypeScript strict NodeNext check 退出 0；Docker PostgreSQL 16 **326/326**，`-HostPort 55495`，一次性容器已清理，日志 `target/postgres-acceptance-v0148.log`。
