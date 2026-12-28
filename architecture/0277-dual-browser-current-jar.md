# ADR 0277：当前 0.274 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0275](0275-current-tree-package.md)、[ADR 0271](0271-dual-browser-after-api-no-store.md)

## 背景与决策

v0.275 重新 package 生成了包含 API no-store interceptor 的 0.274.0 JAR，v0.276 已通过 Node 第二宿主；v0.271 的双浏览器日志使用较早的 0.269 JAR。本轮以当前 0.274 JAR + 当前 v0.274 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一当前 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.274.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0277-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_cfe476cd8c194f5b8d4fd93e85ddc4e2`、`chatRun=run_ba4da7517b434228af313d50d287ec99`、`iframeRun=run_6e4761257c80472e9ee3450cf460b65b`，exit 0。
- Chrome `target/browser-acceptance-v0277-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_2812dc50fb204348aa88327887724a9a`、`chatRun=run_4eca1ce346f048b1b7980a2834dd090b`、`iframeRun=run_4176d411edda4a47af25bba332069712`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；Maven 沿用 v0.275 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
