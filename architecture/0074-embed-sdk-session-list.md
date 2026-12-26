# ADR 0074：嵌入 SDK 会话列表

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0073](0073-session-list-pagination.md)、[ADR 0048](0048-embed-browser-sdk.md)

## 背景

v0.73 服务端支持会话分页后，浏览器宿主仍只能保存创建时的 sessionId。v0.74 在官方嵌入式 ES module 增加只读 `listSessions`，提供与既有审批分页一致的 `{items,nextCursor}` 形状。

## 决策

- `AgentXEmbedClient.listSessions({limit, cursor} = {})`：仅当参数 !== undefined 且 !== null 时放进 `URLSearchParams`；调用 `requestWithMeta('GET', '/v1/sessions' + query)`，使用既有 Bearer auth headers。返回 `{items: body, nextCursor: headers.get('X-AgentX-Session-Next-Cursor')}`（缺失 header 为 null）。
- 不解析/生成/缓存 cursor、不自动翻页或重试、不改变 token/scope/server 校验；limit 服务端默认 50、1..200，非法 cursor 由服务端 400 → 既有 `AgentXEmbedError`。
- `.d.ts` 同步 `listSessions(options?: {limit?:number; cursor?:string}): Promise<{items: SessionView[]; nextCursor: string | null}>`；SDK README 说明。没有服务端/表/迁移变更，不新增 admin 或其他权限。

## 验证

- `node embed-sdk/test/agentx-embed.test.mjs`：请求 query `?limit=25` / `?limit=1&cursor=next%2Fwith+space`，Authorization bearer，不传 header 时 nextCursor=null，有 header 时解包字符串；SDK 6 + chat 3 + iframe 2 = Node 总 11 全部通过。
- Maven 未改：默认 **304 run / 300 pass / 4 skipped**；PostgreSQL 16 **304/304** 保持上一轮证据。
