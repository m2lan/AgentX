# ADR 0280：v0.279 当前树 package 复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0270](0270-server-api-no-store.md)、[ADR 0279](0279-official-mcp-sdk-local-acceptance-rerun.md)

## 背景与决策

在 v0.270–v0.279 的 API no-store、SDK 测试加固、PostgreSQL 备份恢复演练与官方 MCP SDK 复验后，再次对当前 v0.279 树执行默认 Maven package，确认重新生成含 no-store 策略的 0.279 JAR 并通过默认测试。

`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.279.0-SNAPSHOT.jar`（58,623,474 bytes）；日志 `target/maven-package-v0280.log`。

## 验证

- 本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
