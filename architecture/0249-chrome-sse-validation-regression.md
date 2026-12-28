# ADR 0249：Chrome SSE 校验回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0247](0247-sse-content-type-validation.md)、[ADR 0248](0248-node-host-sdk-acceptance-rerun.md)

## 背景与决策

v0.246–v0.247 增加 SSE 命名事件过滤与 Content-Type 校验后仅 Edge 做真实浏览器复验；需确认 Chrome 对当前 v0.248 SDK/验收页和真实 AgentX SSE 响应的路径同样通过。

使用当前 v0.248 SDK/验收页与 0.244.0 JAR，以 `-BrowserPath` 指定 Chrome 159.0.8154.113 运行完整真实无头 smoke（SDK session/run/SSE/events、审批、chat、iframe、列表迭代器），无源码/测试/配置改动。日志 `target/browser-acceptance-v0249-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_804e335d35b34aff9a465a26d57d918e`、`chatRun=run_7a3b8f6376ff4d698ba0acbd9a5e33d9`、`iframeRun=run_067a5264bea0476ba5039db4a554955b`，exit 0。与 Edge v0.247 复验 `target/browser-acceptance-v0247-full.log` 共同覆盖双浏览器。

## 验证

- 无 Java/SDK/测试改动：Node 沿用 v0.247 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；Node 第二宿主沿用 v0.248 日志。
