# ADR 0282：0.279 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0280](0280-current-tree-package.md)、[ADR 0281](0281-node-host-with-current-jar.md)

## 背景与决策

v0.280 重新 package 生成 0.279.0 JAR，v0.281 已通过 Node 第二宿主；本轮用该 JAR 与当前 v0.279 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.279 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.279.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0282-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_a0fd6eec3a284591ab097e58630feeb7`、`chatRun=run_a021aa2f533444d5b20879785a4eeb01`、`iframeRun=run_be3d7c5de55840389388575d4e0b148b`，exit 0。
- Chrome `target/browser-acceptance-v0282-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_ea70318769004704aac23f7dd59d72eb`、`chatRun=run_3db7e146bb954f2197d1e135085d4d96`、`iframeRun=run_3408fb902f1247abad78c923e560ada0`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.280 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
