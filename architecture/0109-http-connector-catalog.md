# ADR 0109：HTTP 连接器工具目录只读查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0023](0023-openapi-readonly-import.md)、[ADR 0024](0024-openapi-write-import.md)、[ADR 0102](0102-mcp-schedule-configuration-view.md)

## 背景

MCP 已有 admin 工具目录，但 HTTP/OpenAPI 连接器的配置工具名无只读目录。v0.109 增加仅名称/operation allowlist 的目录，不暴露 URL/header/凭据/schema/scope，也不触发连接器初始化或配置变更。

## 决策

- admin-key-only `GET /v1/admin/connectors/http/catalog`（不开放 CORS）读取 `agentx.connectors.http.enabled` 与可选 `HttpConnectorProperties`，返回 `HttpConnectorCatalogView{enabled,readToolNames,writeToolNames,readOpenApi:[{name,allowedOperationIds}],writeOpenApi:[...]}`；disabled 时各数组为空。只读配置名称，不返回 base URL/path/headers/credential/schema/scope；不触发导入/刷新/连接器调用，不改配置；无表/迁移/事件；无/错 admin key 401。

## 验证

- `HttpConnectorCatalogControllerTest`：四类工具/源名与 allowlist、禁用空数组、无/错 admin key 401。
- 默认 **320 run / 316 pass / 4 skipped**；Docker PostgreSQL 16 **320/320**（`-HostPort 55480`，容器已清理）。
