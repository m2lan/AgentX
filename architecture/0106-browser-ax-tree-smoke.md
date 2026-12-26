# ADR 0106：真实浏览器 Accessibility 树 smoke

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0062](0062-browser-embed-sdk-acceptance.md)、[ADR 0098](0098-edge-chrome-browser-smoke.md)、[ADR 0099](0099-dual-browser-acceptance-script.md)

## 背景

浏览器验收此前通过 DOM 属性检查 `a11ySemantics=true`，未读取浏览器的 Accessibility tree。v0.106 在真实 Edge/Chrome 的 CDP 会话中直接调用 `Accessibility.getFullAXTree`，验证浏览器计算的语义角色/名称。

## 决策

- `browser-host.html` 在直接聊天组件完成回复后设置 `window.__agentxA11yReady=true`，等待 harness 的 `__agentxA11yContinue(ok)`；`browser-host.mjs` 在轮询中看到 ready 后启用 CDP Accessibility 并取完整树，断言 `region`/"Browser acceptance"、`log`、`status`、`textbox`/"Message"、`button`/"Send"、`button`/"New"；通过后 caller 继续 iframe smoke，最终结果追加 `axTreeSemantics=true`。
- 仍只是 Chromium Edge/Chrome 的自动 smoke，不是屏幕阅读器/键盘矩阵/WCAG/完整可访问性审计；不改变产品或 API、不增 Maven/Node 测试数。

## 验证

- 用 `agentx-server-0.105.0-SNAPSHOT.jar` 分别运行真实 Edge 与 Chrome：均 `BROWSER SDK ACCEPTANCE PASSED`、`a11ySemantics=true`、`axTreeSemantics=true`。Edge SDK `run_ac4cb29fc9274377a0d76db09065c033`/chat `run_5b46071c469b4d65a737d5ce09be167c`/iframe `run_dbdb12d012b44935846f314f225985f3`；Chrome SDK `run_e04ac496b74c495a99e674f835333d49`/chat `run_68566fc350214d42835312de2a59d0b5`/iframe `run_57ec3cd71f5a4b1e91fbbbc23d53ffd1`。日志 `target/browser-acceptance-v0106-edge-ax.log`、`target/browser-acceptance-v0106-chrome-ax.log`。
- Maven 未改：**317 run / 313 pass / 4 skipped**；PostgreSQL 16 **317/317**；Node 21。
