# ADR 0225：当前树 Maven/PostgreSQL 基线重验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0224](0224-embed-cursor-cycle-protection.md)

## 背景

v0.215–v0.224 完成多轮纯 SDK/测试/文档增量；Java 源文件自 v0.214 未变。为避免版本/POM/文档与测试证据陈旧，v0.225 在当前树重新运行默认 Maven 与 PostgreSQL 16 实库全套验证。

## 决策

- 不修改源码/测试/配置；只复跑并记录结果。
- 默认 Maven 全量（`target/maven-test-v0225.log`）：**329 run / 325 pass / 0 failures / 0 errors / 4 skipped**，与 v0.214 基线一致。
- PostgreSQL 16 实库（`verify-postgres.ps1 -HostPort 55526`，`target/postgres-acceptance-v0225.log`）：**329 run / 329 pass / 0 skipped**、`PostgreSQL acceptance passed`、一次性容器清理。
- SDK 侧最近结果保持：Node **25/25**、tsc strict NodeNext exit 0（v0.224），真实浏览器 smoke exit 0（`target/browser-acceptance-v0224-full.log`）。

## 验证

- 当前树默认 Maven **329/325/4 skipped**；PostgreSQL 16 **329/329**；Node **25/25**；无新源码改动、Node/浏览器结果沿用最近 v0.224。
