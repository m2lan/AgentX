# ADR 0045：审计 SIEM webhook 投递

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0023](0023-audit-metadata-export.md)、[ADR 0020](0020-tool-call-audit-query.md)

## 背景

v0.21 的导出接口允许 `auditor` 以 CSV/JSONL 下载有界元数据，但没有把元数据推送给外部 SIEM 的能力。此增量提供**手动、按页的 webhook 投递**：管理员配置固定 webhook，审计员用现有 embed token 和过滤/cursor 触发一页投递，响应继续返回同一个下页游标。它不是自动调度、持久化投递通道或 exactly-once 保证。

## 决策

- 配置 `agentx.audit.siem`（`AuditSiemProperties`）：
  - `enabled` 默认 false；只有 true 时 `AuditSiemConfiguration` 注册 `AuditSiemDeliveryService`，`AuditSiemController` 才注册 `POST /v1/audit/tool-calls/deliver` 路由。未启用时路由不存在。
  - `url` 必填，必须绝对 http(s)，无 userinfo/query/fragment；`request-timeout-ms` 100..60000（默认 5000）；`max-rows` 1..5000（默认 1000）；可选 `bearer-token` 不以日志/响应/toString 输出。`application.yml` 提供 `AGENTX_AUDIT_SIEM_*` 环境变量占位符。
- `AuditSiemDeliveryService.deliver(Principal, ToolCallAuditQuery)` 调用现有 `ToolCallAuditService.export(actor, query, maxRows)`：`auditor` 角色、tenant/workspace/agent token 作用域、全部过滤校验和 keyset cursor 语义完全复用。调用方不能指定 webhook URL/header，也不能扩展数据范围。
- 非空页把 `AuditExportWriter.jsonl` 生成的 JSON Lines（严格 7 字段 `ToolCallAuditView`：`runId`、`externalUserId`、`toolCallId`、`toolName`、`eventType`、`sequence`、`occurredAt`）以 `application/x-ndjson` POST 到固定 URL；有 bearer token 时发送 `Authorization: Bearer`。HttpClient 不跟随重定向，connect/request timeout 使用配置。空页不发 HTTP 请求。
- 成功返回 `200 {"delivered":true,"rows":N}`；`page.nextCursor()` 非空时通过既有 `X-AgentX-Audit-Next-Cursor` 头返回，调用方可重放相同过滤加 cursor。webhook 非 2xx/IO/超时/中断 → 固定 `500 Audit SIEM delivery failed`，不回显上游 body；不自动重试/去重/记录持久投递游标，手动重试可能重复；没有调度器、死信队列、邮件导出或后台任务。
- 不改审计列表、summary、导出、签名密钥、worker、状态机或数据库 schema；无新表/迁移/事件/字段。`AuditExportWriter` 仅提升为 public 以复用同一 JSONL 渲染，不加字段。

## 边界

- 只有持有有效 embed token 且 `roles` 含 `auditor` 的主体可调用；无 token 401、无角色 403；其他用户/租户数据不可见。webhook URL 是管理员配置（SSRF 面由部署者控制），不来自请求/模型，不允许重定向。
- 不返回值、工具参数、错误、模型文本、审批细节或 token；不外泄 webhook bearer token。
- 手动投递不是可靠消息系统：失败后状态由调用方保存 cursor 并重试；重复投递由接收方按公共字段去重（没有平台幂等键）。

## 测试

- `AuditSiemDeliveryServiceTest`：直接验证 7 字段 JSONL 载荷、Bearer、Content-Type、只传 Auditor 作用域到存储；非 auditor 拒绝；maxRows=1 游标；非 2xx 固定错误且不泄漏上游内容、无隐式重试。
- `AuditSiemPropertiesTest`：绑定与 URL/超时/maxRows 校验、token 在 toString 中不出现。
- `AuditSiemApiTest`：真实 Spring HTTP + H2 + loopback webhook：auditor 两页投递与 cursor continuation、响应无 token 字段、无权限 403、无认证 401，未授权不触达 webhook。
- 默认 `mvn test`：**273 个测试，269 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 实库：**273 个测试，273 通过 / 0 failures / 0 errors / 0 skipped**（`-HostPort 55442`，一次性容器已清理）。
