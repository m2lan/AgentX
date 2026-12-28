# ADR 0239：Chrome Chat 取消/Stop 回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0238](0238-chat-stop-button-runid-lifecycle.md)、[ADR 0233](0233-chrome-abort-signal-regression.md)

## 背景

v0.237–v0.238 修改了 `<agentx-chat>` 的初始请求 AbortSignal 传播与 Stop 按钮可用状态；Edge 已复验，但双浏览器覆盖需重新确认 Chrome 对当前验收页/组件行为同样通过。

## 决策与验证

- 使用当前 v0.238 组件/验收页与 0.235.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK、审批、聊天发送/完成/事件/气泡、iframe、列表迭代器）；无源码/测试/配置改动。
- Chrome 日志 `target/browser-acceptance-v0239-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_22e95a814a704873a742920e3c74761b`、`chatRun=run_5a6e06b6632c4bfb9a718ef18b792f74`、`iframeRun=run_626e5ced9c6e4a82965fbe29e69d8e13`；exit 0。Edge v0.238 复验 `target/browser-acceptance-v0238-full.log` 与本次 Chrome 日志共同覆盖双浏览器。
- 无 Java/SDK/测试改动：Node 沿用 v0.238 **25/25**/tsc 0；Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
