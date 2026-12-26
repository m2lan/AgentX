# ADR 0114：iframe host helper 浏览器验收

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0113](0113-iframe-host-helper.md)、[ADR 0112](0112-iframe-resize-message.md)

## 背景

v0.113 helper 仅有 jsdom 测试。v0.114 让真实 Edge/Chrome 验收也使用 helper，验证浏览器里的 fragment 设置、resize 高度应用和 origin 过滤。

## 决策

- `browser-host.mjs` 静态资产增加 `/agentx-frame-host.mjs`；`browser-host.html` 导入 `attachAgentXFrame`，不再手工拼 iframe fragment/监听 resize。断言 helper 设置 `/agentx-frame.html` 且 title/session-id/theme 参数正确；等待 `iframe.style.height` 为正整数，且同 source 但 foreign origin 的 resize 消息不改变高度；完成后调用 cleanup 并移除 iframe；最终结果追加 `hostHelperResize=true`。
- 不改产品逻辑/服务端/API/DB；仍仅 Edge/Chrome smoke，不是跨浏览器矩阵/sandbox/CSP 验收。

## 验证

- 当前 `agentx-server-0.113.0-SNAPSHOT.jar` 双浏览器包装：Edge SDK `run_68389ea0b79a401099fead714d4c8882`/chat `run_e5868b56f5f3402abd00deac620711be`/iframe `run_9e0b3bfaee2041baa40b84ea49f46f7f`；Chrome SDK `run_bef5f4d115cf4e6599b2bab5c31fb5fa`/chat `run_ded6d019c519400aa500daf149556c8f`/iframe `run_971b94e88b244563955a957632ac3190`；均含 `resizeReported=true`、`hostHelperResize=true`。日志 `target/browser-acceptance-v0114-matrix.log` 及 `target/browser-acceptance-matrix-{edge,chrome}.log`。Maven 未改 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**；Node 23。
