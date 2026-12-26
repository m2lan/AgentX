# ADR 0089：嵌入 SDK 审计导出辅助

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0021](0021-audit-export.md)、[ADR 0086](0086-embed-sdk-audit-helpers.md)

## 背景

SDK 已有审计列表/汇总 helper，但导出端点成功响应是 CSV 或 JSONL 而非 JSON，不能复用 `request`/`requestWithMeta` 的 JSON 解析。v0.89 添加一个只读文本 helper。

## 决策

- `AgentXEmbedClient.exportAuditToolCalls(options = {})` 只调 `GET /v1/audit/tool-calls/export`；按非 undefined/null 参数追加 `format/maxRows/runId/externalUserId/toolName/eventType/from/to/cursor` query；仅发 caller embed token。
- 先 `response.text()` 读取成功体；2xx 返回 `{text, contentType, nextCursor}`（nextCursor 仅来自 `X-AgentX-Audit-Next-Cursor`，缺失 null）；非 2xx 若 body 是 JSON 只提取安全 `message/code`，否则抛通用 `AgentXEmbedError`，不把非 JSON body 当异常文本回显。
- `.d.ts` 添加方法类型；服务端继续执行 auditor 角色/token scope、7 字段视图、CSV 公式中和与 RFC 4180 转义、maxRows/cursor 校验；不新增/修改服务端路由/表/迁移/事件，不自动翻页、不缓存 token、不声称是文件存储/可靠任务。

## 验证

- `agentx-embed.test.mjs` 审计 helper 用例增加导出 mock：断言 GET `/v1/audit/tool-calls/export`、query 编码、Bearer、CSV 文本原样、Content-Type 与 `export-next` cursor。
- Node 总 18（SDK11/chat5/iframe2）全过；Maven 未改：**309 run / 305 pass / 4 skipped**；PostgreSQL 16 **309/309**。
