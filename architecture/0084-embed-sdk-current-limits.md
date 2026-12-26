# ADR 0084：嵌入 SDK 当前配额查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0043](0043-quota-usage-query.md)、[ADR 0048](0048-embed-browser-sdk.md)

## 背景

服务端 v0.43 提供 `GET /v1/limits/current`，但嵌入式 SDK 尚无对应 helper。v0.84 添加 `getCurrentLimits()`，让宿主能展示当前 bearer 主体窗口限额/已用值，不新增配额或身份暴露。

## 决策

- `AgentXEmbedClient.getCurrentLimits()` 仅 `request('GET', '/v1/limits/current')`，使用既有 auth headers，返回服务端 `RunLimitUsageView` 等价的 `{runStarts,tokens:{limit,used,windowStart,windowEnd},cost:{currency,limit,used,windowStart,windowEnd}}`；不解析/缓存 token，不发送请求体/query。
- `.d.ts` 导出 `QuotaWindowLimit`、`QuotaCostLimit`、`CurrentLimitsView`；服务端仍只按认证主体返回，绝不消费 run-start 计数或返回身份/token，不改配额窗口/缓存逻辑；无服务端/表/迁移/事件变化。

## 验证

- `agentx-embed.test.mjs` 新用例：`GET /v1/limits/current`、Bearer、返回 runStarts/tokens/cost 字段（limit/used/window/currency）；SDK 8 + chat 5 + iframe 2 = Node 总 15 全过。
- Maven 未改：默认 **306 run / 302 pass / 4 skipped**；PostgreSQL 16 **306/306**。
