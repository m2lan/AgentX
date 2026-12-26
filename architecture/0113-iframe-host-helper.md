# ADR 0113：iframe host helper

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0052](0052-iframe-embed-page.md)、[ADR 0112](0112-iframe-resize-message.md)

## 背景

宿主需重复构造 fragment、校验 resize 消息并清理监听。v0.113 提供零依赖的 `attachAgentXFrame`，统一这些步骤。

## 决策

- 新 `embed-sdk/agentx-frame-host.mjs` 导出 `attachAgentXFrame(iframe, {baseUrl,token,title?,sessionId?,theme?,frameUrl?})`：复用 `parseFrameConfig`（base-url/token/title/session-id/theme 校验），只用校验后的值重新构造 URL fragment（含规范化 base-url，不暴露额外字段），设置 `iframe` src，并监听来自 `iframe.contentWindow` 且 origin 等于 iframe 文档窗口 origin 的 `agentx-frame:resize`，仅接受正整数 height 并应用到 `iframe.style.height`；返回 cleanup 移除监听。无效配置不设置 src；不自动重试、不改 token/隐藏错误。
- 新增 `iframe-host.test.mjs` 2 个 jsdom 测试（fragment/规范化、resize 应用、非法 source/origin/height 忽略、cleanup、无效配置不设 src、缺 iframe 报错）。不新增服务端/API/DB/浏览器行为；此前 v0.112 的浏览器证据仍有效。

## 验证

- Node 共 **23** 个测试通过：SDK 11 + chat 6 + iframe-config 4 + iframe-host 2；日志 `target/node-iframe-host-v0113b.log` 等。Maven 未改 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**。
