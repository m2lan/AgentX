# ADR 0063：真实浏览器 iframe 嵌入 smoke

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0052](0052-iframe-embed-page.md)、[ADR 0062](0062-headless-browser-embed-acceptance.md)

## 背景

v0.52 的 iframe 页此前只有 Node 配置解析测试，没有在真实浏览器里加载。v0.63 复用 v0.62 的无头 Edge/Chrome/CDP 验收，验证 iframe 从 fragment 启动、清除 token、渲染 `<agentx-chat>` 并完成一次聊天。

## 决策

- `browser-host.mjs` 的静态白名单增加 `agentx-frame.html`、`agentx-frame-config.mjs`；不增加其他文件/目录访问。
- `browser-host.html` 在 SDK/独立组件测试后创建同源 iframe，`src=/agentx-frame.html#base-url&token&title`；等待 load，检查：
  - `contentWindow.location.hash === ''`（fragment 被 iframe 页面清掉）；
  - iframe 内存在 `<agentx-chat>`，`title` 来自 fragment；
  - 经 iframe 内 `sendMessage` 收到 `agentx-run-complete`、成功状态、期望 echo reply，并在阴影 DOM 看到 reply；
  - 完成后 `frame.remove()`，结果不含 token。
- 此测试**未设置 iframe sandbox**：`sandbox="allow-scripts"` 会让 origin 变成 opaque，当前 CORS 只允许具体 http(s) origin，故不冒称 sandbox/CSP 验收。仍不是跨浏览器矩阵、可访问性或焦点验收。
- 不改 `agentx-frame.html`/`agentx-frame-config.mjs`/服务端/DB/API；Node 10 测试和 Maven 计数不变。

## 验证

- `scripts/verify-browser-embed-acceptance.ps1` 实测 `BROWSER SDK ACCEPTANCE PASSED`：SDK `run_15acc7def703447a9fb878ca194b54bd`、chat `run_e2b19a5318c5429db7bef4fd24995996`、iframe `run_52198b7810714ee5b2c0ce81c27b774c`；`lastSequence=7`、reply `AgentX echo: hello browser sdk`、dark bg `#111827`。临时 profile/server/DB 已清理。
- Node 测试仍 10/10；Maven 仍 294 run / 290 pass / 4 skipped；PostgreSQL 16 仍 294/294。
