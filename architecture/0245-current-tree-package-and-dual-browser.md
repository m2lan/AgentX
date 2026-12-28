# ADR 0245：v0.244 当前树 package 与双浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0244](0244-direct-page-empty-cursor-headers.md)、[ADR 0236](0236-current-tree-maven-and-browser-revalidation.md)

## 背景

近期为 SDK 取消/空游标/数字游标与 Chat 行为做了多轮改动并推进 POM 至 0.244；需要确认当前树可完整 package（含默认测试）生成新版本 JAR，并以该新 JAR 在 Edge 与 Chrome 两个真实浏览器中的当前验收页通过。

## 决策与验证

- 在 v0.244 当前树运行 `mvn -s target\local-build-settings.xml package`：默认测试汇总 **329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.244.0-SNAPSHOT.jar`（58,621,362 bytes）；日志 `target/maven-package-v0245.log`。
- 以该 0.244 JAR 运行真实无头浏览器（当前 v0.244 SDK/验收页）：
  - Edge `target/browser-acceptance-v0245-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_701f0f65a0c4414a8b26089fea5344f4`、`chatRun=run_14c3cb8659274eb8b1f065beed605086`、`iframeRun=run_1b50d326a60a42ae821b3877396db109`。
  - Chrome `target/browser-acceptance-v0245-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_2639304dc98f481699de77e3e3a17fe1`、`chatRun=run_7579efa1f78e4575aaf27eae8190092b`、`iframeRun=run_ea5df35b796f40f48bf9cc88211353a5`。
- 本轮不改代码/测试；Node 沿用 v0.244 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
