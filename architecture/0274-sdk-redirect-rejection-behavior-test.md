# ADR 0274：SDK 重定向拒绝行为测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0268](0268-sdk-fetch-cache-redirect-hardening.md)、[ADR 0272](0272-sse-fetch-hardening-test.md)

## 背景与决策

既有测试断言 `redirect: 'error'` init 存在；本轮新增行为测试证明该选项实际生效：使用 `withServer` 让 `/v1/sessions` 返回 `302 Location: /redirected-target`，`AgentXEmbedClient.listSessions()` 必须 reject；若跟随则目标会以 200 `[]` 返回并使调用 resolve。测试记录 `redirectedTargetHit` 并断言为 false，证明未跟随重定向。仅测试改动，不改运行时/服务端。

## 验证

- Node **25/25**（SDK 12 + chat 7 + iframe config 4 + iframe host 2）、tsc strict NodeNext exit 0；日志 `target/node-v0274-*.log`（Node v22.13.1）。
- 运行时沿用 v0.268；服务端沿用 v0.270 当前树 Maven **329/325/4 skipped**；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**；浏览器沿用 v0.271 当前树 no-store 双浏览器日志。
