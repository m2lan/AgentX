# ADR 0262：SDK 类型声明 JSDoc 时机/边界同步

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0257](0257-wait-for-run-timeout-enforcement.md)、[ADR 0252](0252-sdk-token-shape-validation.md)

## 背景与决策

v0.250–v0.257 已更新嵌入 SDK 的 baseUrl/token 构造校验和 `waitForRun` 超时行为，但 `.d.mts` 只有函数签名，没有提示调用方这些边界。本轮仅补充类型声明 JSDoc，不改运行时：

- `AgentXEmbedClientOptions.baseUrl`：绝对 http(s) URL；必须省略 URL userinfo、query 和 fragment；允许 path 前缀。
- `AgentXEmbedClientOptions.token`：短时 embed bearer token；必须非空白且不含 CR/LF。
- `waitForRun`：`timeoutMs` 也约束挂起的单次 `getRun`；无 caller signal 时在 deadline 中止挂起轮询；有 caller signal 时每次 `getRun` 收到同一个原 signal，超时以 `wait_timeout` reject 但不 abort 该 caller signal。

## 验证

- 仅 `.d.mts` 注释 + 版本/文档改动，无 `.mjs` 行为变化。
- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0262-*.log`。浏览器沿用 v0.260 当前树新 JAR 双浏览器日志（`target/browser-acceptance-v0260*.log`）；Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。
