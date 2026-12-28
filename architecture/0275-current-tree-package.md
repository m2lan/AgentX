# ADR 0275：v0.274 当前树 package 复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0270](0270-server-api-no-store.md)、[ADR 0274](0274-sdk-redirect-rejection-behavior-test.md)

## 背景与决策

在 v0.270–v0.274 的 API no-store interceptor、测试补充与 POM 版本推进后，再次对当前 v0.274 树执行默认 Maven package，确认重新生成带 no-store 策略的 0.274 JAR 并通过默认测试。

`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.274.0-SNAPSHOT.jar`（58,623,468 bytes）；日志 `target/maven-package-v0275.log`。

## 验证

- 本轮不改代码/测试；Node 沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.273 当前树 **329/329、0 skipped**；浏览器沿用 v0.271 no-store 双浏览器日志（0.269 JAR 与当前 SDK）；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
