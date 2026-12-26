# ADR 0093：MCP 工具目录只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0087](0087-mcp-explicit-refresh.md)、[ADR 0090](0090-mcp-refresh-status.md)

## 背景

v0.87/v0.88 的刷新与 v0.90 的状态只提供数量/时间，管理员无法确认当前发布快照里具体有哪些 allowlist 工具以及它们的读/写分类。v0.93 添加只读目录视图。

## 决策

- `McpConnector.toolCatalog()` 从 volatile `servers` 快照按 server 顺序收集 published `ReadOnlyTool`/`WriteTool` descriptor 名称，返回 `McpToolCatalogEntry{serverName,toolName,readOnly}`，不调用工具、不重读远端。
- admin-key-only `GET /v1/admin/connectors/mcp/tools`（不开放 CORS）返回 `List<McpToolView>` 同字段；无/错 key 401，无 connector 404，空 allowlist 可返回空数组。只读名称/分类，不返回 schema/描述/参数/结果/审批/配置；无新表/迁移/事件。

## 验证

- `McpConnectorTest.explicitRefreshReplacesSnapshotAndFailureKeepsLastGoodTools` 增加初始与刷新失败后 catalog 断言（crm/lookup_customer/readOnly=true）。
- `McpConnectorAdminControllerTest` 增加 tools 方法无/错 admin key 401、无 connector 404。
- 默认 **310 run / 306 pass / 4 skipped**；Docker PostgreSQL 16 **310/310**（`-HostPort 55470`，容器已清理）。
