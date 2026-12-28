# ADR 0269：SDK fetch 加固后 Chrome 回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0268](0268-sdk-fetch-cache-redirect-hardening.md)

## 背景与决策

v0.268 为 SDK 普通 fetch 与 SSE fetch 显式设置 `cache:'no-store'`、`redirect:'error'`，已通过 Node 单测/Node 第二宿主与 Edge 复验；需确认 Chrome 对当前 SDK 的完整真实浏览器 smoke 仍通过。

使用当前 v0.268 SDK/验收页与 0.266.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（Playwright 自带 Node v22.13.1 置于 PATH），无源码/测试/配置改动。日志 `target/browser-acceptance-v0269-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_e9a42124b23b49e69fccdcf082a07beb`、`chatRun=run_faa83aa4f70141698cd19a663271f605`、`iframeRun=run_b6a87fd727f74999b703bd236ca99003`，exit 0。与 Edge v0.268 复验 `target/browser-acceptance-v0268-full.log` 共同覆盖双浏览器。

## 验证

- 无 Java/SDK/测试改动：Node 沿用 v0.268 **25/25**/tsc 0；Maven 沿用 v0.267 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
