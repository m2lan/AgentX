# ADR 0095：嵌入 SDK SIEM 审计投递辅助

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0045](0045-audit-siem-webhook.md)、[ADR 0086](0086-embed-sdk-audit-helpers.md)

## 背景

SDK 已覆盖审计查询/汇总/导出，但尚未封装 auditor 角色的手动 SIEM 投递端点。v0.95 添加一个 POST query helper，便于宿主显式触发一次有界元数据投递。

## 决策

- `AgentXEmbedClient.deliverAuditToolCalls(options = {})` 只调 `POST /v1/audit/tool-calls/deliver`，无请求体，按非 undefined/null 参数追加 `runId/externalUserId/toolName/eventType/from/to/cursor` query，只发 caller embed token。
- `requestWithMeta` 解包 JSON `{delivered,rows}` 与 `X-AgentX-Audit-Next-Cursor`，返回 `{delivered,rows,nextCursor}`（未返回时为 null）；不自动翻页/重试，不新增/修改服务端路由；服务端仍要求 auditor 角色/token scope、配置的固定 webhook 和现有 7 字段元数据，不返回 webhook URL/token/响应体；无服务端/表/迁移/事件变化。
- `.d.ts` 添加 options 与返回类型；README 说明 legacy 端点可能重复的手动投递语义不变。

## 验证

- `agentx-embed.test.mjs` 审计 helper 用例增加 mock：断言 POST 路径、无 body、query 过滤、Bearer、`{delivered:true,rows:2}` 与 `deliver-next` cursor header 解包。
- Node 总 19（SDK11/chat6/iframe2）全过；Maven 未改：**311 run / 307 pass / 4 skipped**；PostgreSQL 16 **311/311**。
