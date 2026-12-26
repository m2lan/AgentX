# ADR 0079：浏览器验收基础可访问性语义

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0076](0076-browser-list-sessions-acceptance.md)、[ADR 0078](0078-chat-basic-accessibility-semantics.md)

## 背景

v0.78 只在 jsdom 断言了 `<agentx-chat>` 的基础语义。v0.79 在已存在的真实无头 Edge/Chrome smoke 中确认这些属性确实在浏览器自定义元素里生效，并验证发送期 `aria-busy` 的切换。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 chat 挂载后检查 `.chat` 的 `role=region`、`aria-labelledby` 指向的标题文本、初始 `aria-busy=false`；messages 的 log/polite/additions text，status role，textarea aria-label 与 actions group label。
- 发送调用后立即断言 `aria-busy=true`；`agentx-run-complete` 且 await send 完成后断言恢复 false；结果输出 `a11ySemantics=true`。不改变服务端/JS 行为、token/scope/CORS 或 timed waits；临时 SQLite/origin/profile 仍 finally 清理。
- 只验证基础 ARIA 语义，不声称完整键盘、焦点顺序、屏幕阅读器、对比度、自动化 axe 或跨浏览器矩阵验收；无 Java/DB 变化。

## 验证

- 重新构建当时 0.78.0 server jar 并运行 `scripts/verify-browser-embed-acceptance.ps1`（headless Edge + CDP）：`BROWSER SDK ACCEPTANCE PASSED`、`a11ySemantics=true`、`sessionsListed=true`、`lastSequence=7`、theme `#111827`。SDK `run_4a4f08d7d2d64612bcf734b1580d6dbb`、chat `run_2b731a3b7bcb44ada147d5ac4f14916c`、iframe `run_309b2750ff5e44dfb3dcb1a6c90719fe`。
- Node 仍 13 通过；Maven 未改：**304 run / 300 pass / 4 skipped**；PostgreSQL 16 保持 **304/304** 上一轮证据。
