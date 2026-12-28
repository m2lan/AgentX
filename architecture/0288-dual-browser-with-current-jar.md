# ADR 0288：0.285 JAR 双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0286](0286-current-tree-package.md)、[ADR 0287](0287-node-host-with-current-jar.md)

## 背景与决策

v0.286 重新 package 生成 0.285.0 JAR，v0.287 已通过 Node 第二宿主；本轮用该 JAR 与当前 SDK/验收页重跑 Edge 与 Chrome 完整真实无头 smoke，使浏览器与 Node 证据对齐到同一 0.285 JAR。

## 验证

使用 `agentx-server/target/agentx-server-0.285.0-SNAPSHOT.jar`，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0288-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_e22701a940e24b7d890bff874a8539eb`、`chatRun=run_ddc27498daf146bd82c8ef336420495c`、`iframeRun=run_6aa42f4d2781449b968e3ce966bb917c`，exit 0。
- Chrome `target/browser-acceptance-v0288-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_045bee6e5af643d3ad456a5080a52cb9`、`chatRun=run_451fc7d123c7446a8f965e9f2f83677a`、`iframeRun=run_1b56e0c5e3104966af4d47fc604d0f61`，exit 0。

本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.286 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**。这是 Windows Edge/Chrome 两个 Chromium 的 smoke，不是跨浏览器引擎矩阵或严格 iframe sandbox/CSP 验收。
