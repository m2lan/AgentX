# ADR 0115：iframe host helper 支持 frameOrigin

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0113](0113-iframe-host-helper.md)、[ADR 0114](0114-iframe-host-helper-browser-acceptance.md)

## 背景

`attachAgentXFrame` 原先把 resize 消息 origin 固定为宿主当前 origin；若 iframe 静态页托管在不同 origin（CORS 已允许其 API 调用），height 通知会被忽略。v0.115 增加显式 `frameOrigin`。

## 决策

- `attachAgentXFrame` 新增可选 `frameOrigin`：必须为合法 http(s) origin 且与 `new URL(frameOrigin).origin` 完全相等（path/query/trailing slash 不接受），否则抛 `AgentXFrameConfigError` 且不设置 src；缺省仍为 `iframe.ownerDocument.defaultView.location.origin`。消息只接受 `event.source === iframe.contentWindow` 且 origin 等于期望 origin 的 `agentx-frame:resize` 正整数高度，设置 `iframe.style.height` 并返回 cleanup；无自动重试、token 行为不变。
- jsdom `iframe-host.test.mjs` 原 2 个测试扩展为显式 `frameOrigin` 场景（仍 2 个、Node 仍 23），不新增服务端/API/DB。

## 验证

- Node 测试通过（SDK11/chat6/iframe-config4/iframe-host2）；日志 `target/node-iframe-host-v0115.log` 等。Maven 仍 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**。此前 v0.114 真实 Edge/Chrome 证据仍有效。
