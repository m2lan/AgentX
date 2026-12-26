# ADR 0081：嵌入 SDK 运行列表

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0080](0080-session-run-list-pagination.md)、[ADR 0074](0074-embed-sdk-session-list.md)

## 背景

v0.80 服务端支持会话 run 列表，但官方嵌入式 SDK 还没有对应辅助方法。v0.81 添加 `listRuns`，与 `listSessions` 一样返回 `{items,nextCursor}`，以便宿主展示/选择会话历史中的 run。

## 决策

- `AgentXEmbedClient.listRuns(sessionId, {limit, cursor} = {})`：仅对非 undefined/null 参数构造 `URLSearchParams`，路径使用 `encodeURIComponent(sessionId)`，调用 `requestWithMeta('GET', '/v1/sessions/{encoded}/runs' + query)`，沿用 Bearer auth headers；返回 `{items: body, nextCursor: headers.get('X-AgentX-Run-Next-Cursor')}`（缺失为 null）。
- 不自动翻页/重试、不缓存 token、不绕过服务端 session owner/limit 1..200/cursor 校验；服务端 404/400 → 既有 `AgentXEmbedError`。`.d.ts` 同步 `listRuns(sessionId: string, options?: {limit?:number;cursor?:string}): Promise<{items: RunView[]; nextCursor: string | null}>`；SDK README 说明。
- 无服务端/协议(除SDK类型)/表/迁移变化，不新增权限；Node 测试 14（SDK7/chat5/iframe2）。

## 验证

- `agentx-embed.test.mjs` 新用例：`?limit=25` 不传 cursor、`?limit=1&cursor=next%2Fwith+space` 编码、GET/Bearer、`nextCursor` 由 `X-AgentX-Run-Next-Cursor` 解包且缺失为 null；Node 14 全过。
- Maven 未改：默认 **306 run / 302 pass / 4 skipped**；PostgreSQL 16 **306/306** 保持上一轮证据。
