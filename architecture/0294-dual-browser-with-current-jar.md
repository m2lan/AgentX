# ADR 0294：0.291 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0292](0292-current-tree-package.md)、[ADR 0293](0293-node-host-with-current-jar.md)

## 背景与决策

v0.292 重新 package 生成 0.291.0 JAR，v0.293 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.291 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.291.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0294-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_b2c1d9e473bd4e6994e1ed9d566cf662`、`chatRun=run_a5a92eeaaf5843b58de7989a5311aa03`、`iframeRun=run_d1bdb61667af495d8025121051ab3df3`，exit 0。
- Chrome `target/browser-acceptance-v0294-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_6a9465ca438048e7918c18632885a705`、`chatRun=run_ec93ead802214aacbbcfa6b3765bce39`、`iframeRun=run_e2b79a53b7ed4384bdb74f40fba4ec09`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.292 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
