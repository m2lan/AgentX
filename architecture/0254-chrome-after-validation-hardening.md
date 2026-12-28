# ADR 0254：校验加固后 Chrome 回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0253](0253-node-host-after-validation-hardening.md)

## 背景与决策

v0.250–v0.252 为 SDK/iframe 添加 baseUrl userinfo/query/fragment、空白 token、CR/LF token 校验；Edge 已复验，需确认 Chrome 对合法输入的完整真实浏览器 smoke 仍通过。

使用当前 v0.253 SDK/验收页与 0.244.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。日志 `target/browser-acceptance-v0254-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_0132faed249b4c95af0bddb2fddf2e9b`、`chatRun=run_35183fa956624bbabe133e5b12f25931`、`iframeRun=run_8d2f25e067d048499354dedb2cc0d807`，exit 0。与 Edge v0.252 复验 `target/browser-acceptance-v0252-full.log` 共同覆盖双浏览器。

## 验证

- 无 Java/SDK/测试改动：Node 沿用 v0.252 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；Node 第二宿主沿用 v0.253 日志。
