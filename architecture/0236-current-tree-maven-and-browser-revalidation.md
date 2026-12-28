# ADR 0236：当前树 Maven 与 0.235 JAR 浏览器复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0235](0235-sdk-write-requests-abort-signals.md)、[ADR 0225](0225-current-tree-maven-postgres-revalidation.md)

## 背景

v0.226–v0.235 为 SDK 取消语义与文档改动，虽然无 Java 源码改动，但父 POM/8 个模块版本已推进；需要确认当前树可完整编译测试并生成新版本服务 JAR，且新 JAR 与当前 SDK/验收页真实浏览器配合正常。

## 决策

- 在 v0.235 当前树运行 `mvn -s target\local-build-settings.xml test`（默认 profile），汇总 **329 run / 0 failures / 0 errors / 4 skipped**；日志 `target/maven-test-v0236.log`。
- 运行 `mvn -s target\local-build-settings.xml -DskipTests package`，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.235.0-SNAPSHOT.jar`（58,621,372 bytes）；日志 `target/build-v0236.log`。
- 以该 **0.235 JAR** 运行 Edge 159 真实无头浏览器 smoke（当前 v0.235 SDK/验收页），exit 0；完整日志 `target/browser-acceptance-v0236-full.log`。本轮不改代码/测试；PostgreSQL 16 基线仍沿用 v0.225 **329/329**（端口 55526，本轮未重跑 PG）。

## 验证

- Microsoft Edge：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_2f143838e6fa451bb8b509d9e59792c2`、`chatRun=run_d7374ef14548427c8fab9d46ab0382a0`、`iframeRun=run_55e3a68d2d634200948302c3484ebcb9`。
- Node 沿用 v0.235 **25/25**、tsc 0；默认 SQLite 测试的 4 个 skipped 是既有 PostgreSQL profile 跳过，不通过修改 assertion/迁移消除。
