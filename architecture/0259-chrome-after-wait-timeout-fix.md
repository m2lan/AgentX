# ADR 0259：waitForRun 超时修复后 Chrome 回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0257](0257-wait-for-run-timeout-enforcement.md)、[ADR 0254](0254-chrome-after-validation-hardening.md)

## 背景与决策

v0.257 修改了 `waitForRun` 的剩余 deadline 与挂起 fetch 处理，并已通过 Node 单测/第二宿主与 Edge 复验；需确认 Chrome 对合法输入的完整真实浏览器 smoke 仍通过。

使用当前 v0.258 SDK/验收页与 0.254.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。日志 `target/browser-acceptance-v0259-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_593f5ab6a77f492aa9f64ddae97a3d77`、`chatRun=run_c67eb4873a7343368fa326b984b7e41b`、`iframeRun=run_38a24ae8713f4f729861b50cef99e0b1`，exit 0。与 Edge v0.257 复验 `target/browser-acceptance-v0257-full.log` 共同覆盖双浏览器。

## 验证

- 无 Java/SDK/测试改动：Node 沿用 v0.257 **25/25**/tsc 0；Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；Node 第二宿主沿用 v0.258 日志。
