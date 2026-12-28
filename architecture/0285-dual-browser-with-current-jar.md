# ADR 0285：0.282 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0283](0283-current-tree-package.md)、[ADR 0284](0284-node-host-with-current-jar.md)

## 背景与决策

v0.283 重新 package 生成 0.282.0 JAR，v0.284 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.282 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.282.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0285-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_78e59a87084e45abbaa7dc1b40dfff52`、`chatRun=run_a0fd8d2d771d4d848ab7453a7fe11206`、`iframeRun=run_6465c50b7ef841249525f582024c8399`，exit 0。
- Chrome `target/browser-acceptance-v0285-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_26942baca9f94c85a683c8fd69c5808c`、`chatRun=run_359c7b90de5b4e5bbb80ad166d1acb14`、`iframeRun=run_b902b3042f564bb7b39805a93c02c2aa`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.283 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
