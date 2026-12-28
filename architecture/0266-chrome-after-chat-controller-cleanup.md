# ADR 0266：Chat controller 清理后 Chrome 回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0265](0265-chat-controller-cleanup.md)

## 背景与决策

v0.265 修改 `<agentx-chat>` `sendMessage` finally，在仍持有当前 controller 时清空并 abort，已通过 Node 与 Edge 复验；需确认 Chrome 对合法输入的完整真实浏览器 smoke 仍通过。

使用当前 v0.265 SDK/验收页与 0.259.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（显式将 Playwright 自带 Node v22.13.1 置于 PATH，避免默认 Node 14 无 node:test），无源码/测试/配置改动。日志 `target/browser-acceptance-v0266-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_475a83b2c74e4be890528345d6bdff41`、`chatRun=run_46038e671c3a4de191ca31c1412ee64e`、`iframeRun=run_eb0fa66ba83e4c5997bc66591183059a`，exit 0。与 Edge v0.265 复验 `target/browser-acceptance-v0265-full.log` 共同覆盖双浏览器。

## 验证

- 无 Java/SDK/测试改动：Node 沿用 v0.265 **25/25**/tsc 0；Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
