# ADR 0297：0.294 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0295](0295-current-tree-package.md)、[ADR 0296](0296-node-host-with-current-jar.md)

## 背景与决策

v0.295 重新 package 生成 0.294.0 JAR，v0.296 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.294 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.294.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0297-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_ce263041fd69452896fe2d269daeae6d`、`chatRun=run_46365b3d77f04239884e8cb0d23878a2`、`iframeRun=run_900edcdf971e45c2995673b57cce97f0`，exit 0。
- Chrome `target/browser-acceptance-v0297-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_eb52d54880134665a4da2951b9a44a3b`、`chatRun=run_1245923adfbe486f833a9a7a396cc8df`、`iframeRun=run_a9b132efb70e47899e9abdcec0c4e54e`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.295 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
