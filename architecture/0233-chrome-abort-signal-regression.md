# ADR 0233：Chrome 当前树 AbortSignal 回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0232](0232-sdk-list-abort-signals.md)、[ADR 0228](0228-windows-edge-chrome-smoke-matrix.md)

## 背景

v0.230–v0.232 连续修改 SDK 的 signal 传播与迭代器取消逻辑后，仅 Edge 做了真实浏览器复验；需保持 Chrome 在当前版本同样通过，避免“双浏览器矩阵”只停留在旧代码。

## 决策

- 使用当前 v0.232 SDK/验收页、0.225.0 JAR，通过 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器）；不修改源码/测试配置。
- 结果输出 `browserName=chrome` 且 `BROWSER SDK ACCEPTANCE PASSED`；Edge v0.232 复验（`target/browser-acceptance-v0232-full.log`）与本次 Chrome 日志共同覆盖两浏览器。

## 验证

- Chrome 159.0.8154.113：`target/browser-acceptance-v0233-chrome-full.log`，`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_3a6f5efcb0114e0cadd0e39747a31a42`、`chatRun=run_2c4d518440004e6a8842132afb6758d3`、`iframeRun=run_16f160949b61451086849c2e3d3be264`；exit 0。0.225 JAR、Windows 无头、临时 SQLite/CORS/profile 清理。
- 无 Java/SDK/测试改动：Node 沿用 v0.232 **25/25**/tsc 0；Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
