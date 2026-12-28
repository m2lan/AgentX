# ADR 0291：0.288 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0289](0289-current-tree-package.md)、[ADR 0290](0290-node-host-with-current-jar.md)

## 背景与决策

v0.289 重新 package 生成 0.288.0 JAR，v0.290 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.288 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.288.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0291-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_ef44549cf9354cada4c772a0f16f9c9f`、`chatRun=run_d8ec1f5f9355412e9f0e329478cda645`、`iframeRun=run_119fcd43eaec4cbdb8c92dff7f1028f8`，exit 0。
- Chrome `target/browser-acceptance-v0291-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_5ed31e57ca444f828a2c26f76af874ff`、`chatRun=run_f2c7370832da4021b0147d0b2ae8d734`、`iframeRun=run_1abb21d942104363a572b84aeb0db582`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.289 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
