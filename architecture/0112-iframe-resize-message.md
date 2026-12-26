# ADR 0112：iframe 高度变化通知

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0052](0052-iframe-embed-page.md)、[ADR 0103](0103-iframe-session-id.md)、[ADR 0104](0104-iframe-theme.md)

## 背景

宿主无法知道 iframe 内聊天内容高度，需手动固定高度/滚动。v0.112 在 iframe 内监听高度，通过 postMessage 通知父页面；父页面自行决定是否调整高度。

## 决策

- `agentx-frame.html` 仅在 `window.parent !== window` 时创建 `ResizeObserver` 观察 `document.body`（并监听一次 load、初始立即上报）；计算 `max(documentElement.scrollHeight, body.scrollHeight)`，高度变化时 `postMessage({type:'agentx-frame:resize',height}, '*')`，只含正整数高度，不包含 token/消息内容，不自动修改父 iframe。父页面应校验 `event.source` 与 `event.origin`；消息无敏感数据，使用 `'*'` 仅为兼容未知宿主 origin。
- `browser-host.html` 在 iframe 加载前注册 message 监听，校验 source/origin/type 并等待正高度；结果追加 `resizeReported=true`。仍只是 Edge/Chrome smoke，不是跨浏览器矩阵/sandbox/CSP 验收；不改服务端/API/DB。

## 验证

- 用 `agentx-server-0.111.0-SNAPSHOT.jar`：Edge `run_63b4a450c88d43feb6ce127b4adbb1dc`/`run_c400d53f569244cfa36f2184776ce69e`/`run_6e7e8ff9034f4253b1baad47d7a119c3`；Chrome `run_e3fdcc04511d44838d6f7e0dd7ca4a2e`/`run_3d07c62a39304442b4bec2d3fa1609e7`/`run_398ea95951f54ffc9599cb154de77e18`；均 `BROWSER SDK ACCEPTANCE PASSED` + `resizeReported=true`。日志 `target/browser-acceptance-v0112-edge-resize.log`、`target/browser-acceptance-v0112-chrome-resize.log`。Maven 未改 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**；Node 21。
