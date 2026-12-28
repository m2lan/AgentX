# ADR 0260：v0.259 当前树 package 与双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0259](0259-chrome-after-wait-timeout-fix.md)、[ADR 0255](0255-current-tree-package-and-dual-browser.md)

## 背景与决策

v0.257 为 `waitForRun` 增加按剩余 deadline 约束单次 getRun 的超时处理，并完成 Node/Edge/Chrome 回归。需再次确认 v0.259 当前树可完整 package（含默认测试）生成新版本 JAR，并以该新 JAR 在 Edge 与 Chrome 当前验收页通过。

## 验证

- 在 v0.259 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.259.0-SNAPSHOT.jar`（58,621,377 bytes）；日志 `target/maven-package-v0260.log`。
- 以该 0.259 JAR 运行真实无头浏览器（当前 v0.259 SDK/验收页）：
  - Edge `target/browser-acceptance-v0260-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_a0a2d4a53b2c4de68b614ecfcadd93c4`、`chatRun=run_90a1f742596c45a5bc114db028337473`、`iframeRun=run_42ae7bef535a4259ba947c6ba4a44751`，exit 0。
  - Chrome `target/browser-acceptance-v0260-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_acdc0ec5cf7048699bcf6ed162d69687`、`chatRun=run_50b05e4db37b4d4fa5b6bb0d075f32ce`、`iframeRun=run_a164668f0c544783bcd2f64ce263e565`，exit 0。
- 本轮不改代码/测试；Node 沿用 v0.257 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
