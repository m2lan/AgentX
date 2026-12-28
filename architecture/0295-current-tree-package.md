# ADR 0295：v0.294 当前树 package 复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0292](0292-current-tree-package.md)、[ADR 0294](0294-dual-browser-with-current-jar.md)

## 背景与决策

当前 v0.294 树在 v0.292 后仅推进文档/POM 版本，再次执行默认 Maven package，确认生成 0.294 JAR 并默认测试通过。

`mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.294.0-SNAPSHOT.jar`（58,623,469 bytes）；日志 `target/maven-package-v0295.log`。

## 验证

- 本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.294 当前 0.291 JAR 双浏览器日志；4 个 skipped 是既有 PostgreSQL profile 跳过，不能通过改 assertion 消除。
