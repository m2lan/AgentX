# ADR 0272：SSE fetch 加固测试覆盖

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0268](0268-sdk-fetch-cache-redirect-hardening.md)

## 背景与决策

v0.268 为普通请求与 `streamRun` SSE fetch 都设置了 `cache:'no-store'`、`redirect:'error'`；既有 Node 测试仅断言普通 `listSessions` 请求的 init。现于 SSE 关键测试中包装 `fetch` 捕获 `streamRun` 的 init 并委托 globalThis.fetch，在流读取后断言 `streamInit.cache==='no-store'`、`streamInit.redirect==='error'`。不改运行时/服务端/API/DB。

## 验证

- Node **25/25**（SDK 12 + chat 7 + iframe config 4 + iframe host 2）、tsc strict NodeNext exit 0；日志 `target/node-v0272-*.log`（Node v22.13.1）。
- 运行时沿用 v0.268；服务端沿用 v0.270 当前树 Maven **329/325/4 skipped**、PG 16 沿用 v0.263/264 **329/329、0 skipped**；Edge/Chrome 沿用 v0.271 当前树 no-store 双浏览器日志。
