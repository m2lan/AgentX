# ADR 0255：v0.254 当前树 package 与双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0254](0254-chrome-after-validation-hardening.md)、[ADR 0245](0245-current-tree-package-and-dual-browser.md)

## 背景与决策

v0.245 之后持续做了 SSE 事件过滤/Content-Type、游标与 baseUrl/token 校验及浏览器/Node 复验；需再次确认 v0.254 当前树可完整 package（含默认测试）生成新版本 JAR，并以该新 JAR 在 Edge 与 Chrome 当前验收页通过。

## 验证

- 在 v0.254 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.254.0-SNAPSHOT.jar`（58,621,369 bytes）；日志 `target/maven-package-v0255.log`。
- 以该 0.254 JAR 运行真实无头浏览器（当前 v0.254 SDK/验收页）：
  - Edge `target/browser-acceptance-v0255-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_987f1837845044d1bb0715df8950cf4e`、`chatRun=run_bf22c01182ee46bbad98c22aad285c22`、`iframeRun=run_0912557b44264bafae29774838fbcb65`，exit 0。
  - Chrome `target/browser-acceptance-v0255-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_579f3db9066143059f6ac9e74519a49f`、`chatRun=run_843d38c1d9ff42c898dda2300e7cea7e`、`iframeRun=run_c88e4bd8cdf342f8bac8555f63a4579f`，exit 0。
- 本轮不改代码/测试；Node 沿用 v0.252 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
