# ADR 0088：MCP 工具目录定时刷新

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0087](0087-mcp-explicit-refresh.md)

## 背景

v0.87 允许管理员手动刷新 MCP 工具目录，但仍需人工触发。v0.88 增加可选定时间隔，让远端工具描述/清单在重启前被周期性重新发现；仍不处理 `tools/list_changed` 推送，也不改 allowlist/scope。

## 决策

- `McpConnectorProperties` 增加 `Refresh(enabled=false, intervalMs=60000)`（`agentx.connectors.mcp.refresh.*`）；`McpConnectorConfiguration` 在 MCP enabled 且 refresh enabled 时用 `@ConditionalOnProperty` 注册 `McpRefreshScheduler`（`@Bean(initMethod=start,destroyMethod=close)`）。
- `McpRefreshScheduler` 校验 interval 1000..86400000 ms；单 daemon 线程用 `ScheduledExecutorService.scheduleWithFixedDelay` 每 tick 调用同一 `McpConnector.refreshTools()`，成功只记录计数，异常只记录类名并等下一 tick；`close` 设置 started=false 并 `shutdownNow`；重复 start 幂等。
- 无去重/持久队列/历史/重试次数保证；失败保留上一快照，持续失败可重复，配置修改仍需重启；无新 HTTP 路由/表/迁移/事件。`tools/list_changed` 服务器推送仍不支持；定时刷新不调用工具、不修改静态 allowlist/read-only 分类/角色/scope/审批。

## 验证

- `McpConnectorTest.schedulerTickRefreshesCatalogAndIntervalIsBounded`：本地 MCP server 描述 First→Scheduled 后 `scheduler.tick()` 使同一 provider 看见 Scheduled；`interval<1000` 抛 IllegalArgumentException，close 幂等。
- 默认 `mvn test`：**309 run / 305 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **309/309**（`-HostPort 55467`，容器已清理）。
