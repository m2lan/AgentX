# ADR 0102：MCP 刷新调度配置只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0088](0088-mcp-scheduled-refresh.md)、[ADR 0101](0101-alert-configuration-view.md)

## 背景

MCP 刷新状态接口只展示已发布工具与最近刷新结果，不展示是否开启调度/间隔。v0.102 添加只读调度配置视图，方便管理员确认当前部署值，不触发刷新或修改调度。

## 决策

- admin-key-only `GET /v1/admin/connectors/mcp/schedule`（不开放 CORS）从 Environment 读取 `agentx.connectors.mcp.enabled`、`agentx.connectors.mcp.refresh.enabled`、`agentx.connectors.mcp.refresh.interval-ms`（缺省 60000），并通过 `ObjectProvider<McpRefreshScheduler>` 返回 `schedulerPresent`，形成 `McpScheduleView`。不返回 server/tool/配置详情，不调用 refresh/test/properties 转换，不新增 scheduler，无表/迁移/事件；无/错 admin key 401。

## 验证

- `McpScheduleControllerTest` 覆盖显式属性读取（true/true/30000）、缺省值（false/false/60000）、schedulerPresent=false 与 401。
- 默认 **316 run / 312 pass / 4 skipped**；Docker PostgreSQL 16 **316/316**（`-HostPort 55476`，容器已清理）。
