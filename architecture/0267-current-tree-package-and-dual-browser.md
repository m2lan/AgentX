# ADR 0267：v0.266 当前树 package 与双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0266](0266-chrome-after-chat-controller-cleanup.md)、[ADR 0260](0260-current-tree-package-and-dual-browser.md)

## 背景与决策

v0.265 为 `<agentx-chat>` sendMessage finally 增加 controller 清理/abort（并已有 Node/Edge/Chrome 复验）。需确认 v0.266 当前树可完整 package（含默认测试）生成新版本 JAR，并以该新 JAR 在 Edge 与 Chrome 当前验收页通过。

## 验证

- 在 v0.266 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.266.0-SNAPSHOT.jar`（58,621,376 bytes）；日志 `target/maven-package-v0267.log`。
- 以该 0.266 JAR 运行真实无头浏览器（当前 v0.266 SDK/验收页；Playwright Node v22.13.1 置于 PATH）：
  - Edge `target/browser-acceptance-v0267-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_255eda42268c43679776a0e843e67a68`、`chatRun=run_e8884b3333b94794abe9db480cc1cd14`、`iframeRun=run_b0961cb8171643e283f7b9c486eb339a`，exit 0。
  - Chrome `target/browser-acceptance-v0267-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_920fc09aca1d4a26a959a3287bb56625`、`chatRun=run_fe50148ea32d4631ace71d270b380dbf`、`iframeRun=run_25e0ab5c74aa45cdb20d83aa8de6626f`，exit 0。
- 本轮不改代码/测试；Node 沿用 v0.265 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
