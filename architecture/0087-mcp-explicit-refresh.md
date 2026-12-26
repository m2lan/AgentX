# ADR 0087：MCP 工具目录显式刷新

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0027](0027-mcp-client.md)、[ADR 0048](0048-embed-browser-sdk.md)

## 背景

MCP 客户端原先只在启动时 `initialize`/`tools/list` 并冻结允许工具，管理员更新远端工具说明/清单必须重启。v0.87 提供显式 admin 刷新以重新发现工具；不改显式 allowlist、角色/scope 和审批边界，也不实现服务器推送的 `tools/list_changed`。

## 决策

- `McpConnector` 保存配置与 `DelegatedCredentialProvider`，`servers` 改为 `volatile List<BoundServer>`；`refreshTools()` 在 `synchronized` 下重新创建每个 server 的 `McpClient`、`initialize`、分页/校验 `tools/list`、仅绑定 `allowed-tools` 并维持 `read-only-tools` 分类；全部 server 成功后才一次性替换快照，返回 `McpRefreshResult(servers, readOnlyTools, writeTools)`。任一步失败抛异常且保留上一份快照；旧 invocations 保留旧 client 引用。
- 新增 admin-key-only `POST /v1/admin/connectors/mcp/refresh`（不开放 CORS）；未启用 MCP 返回 `404 MCP connector is not enabled`，无有效 admin key 401。成功返回 `McpRefreshView{refreshed:true,servers,readOnlyTools,writeTools}` 只含计数；失败只记录安全异常类名、固定 500 `MCP tool refresh failed`。无 schema/迁移/事件/新持久状态；不修改配置、allowlist、角色、scope、审批，不调用任何工具，不处理推送或自动调度。

## 验证

- `McpConnectorTest.explicitRefreshReplacesSnapshotAndFailureKeepsLastGoodTools`：本地 MCP test server 工具描述 First→Second 后 `refreshTools` 使同一 provider 看见 Second；随后缺 allowed 工具时 refresh 抛 `IllegalArgumentException` 且 provider 仍见 Second。
- `McpConnectorAdminControllerTest`：无/错 admin key 401，无 connector 404。
- 默认 `mvn test`：**308 run / 304 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **308/308**（`-HostPort 55466`，容器已清理）。
