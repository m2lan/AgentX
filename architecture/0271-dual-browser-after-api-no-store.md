# ADR 0271：API no-store 策略后双浏览器回归

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0270](0270-server-api-no-store.md)

## 背景与决策

v0.270 为 `/v1/**` 增加 `Cache-Control: no-store` interceptor 并通过 Maven H2 测试；需以包含该改动的 0.269.0 JAR 和当前 v0.270 SDK/验收页确认真实浏览器完整 smoke 通过（检查流式 SSE 与普通请求路径未受响应头策略影响）。

## 验证

使用 `agentx-server/target/agentx-server-0.269.0-SNAPSHOT.jar`（Maven package v0270 产物）与当前 SDK/验收页，Playwright Node v22.13.1 置于 PATH：
- Edge `target/browser-acceptance-v0271-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_c00fb9ff603a4c1eab474eccf866bd00`、`chatRun=run_c8a1dd2ebba24d638e019ace380ded9f`、`iframeRun=run_d91d2f966f8c49bd901d0111d833e78a`，exit 0。
- Chrome `target/browser-acceptance-v0271-chrome-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_5ba640d8496a46c9a60b280c596862f7`、`chatRun=run_4110a93aa7f84794a468cd8262f6bced`、`iframeRun=run_21f9db7445434d3d99f311cda72af80a`，exit 0。

本轮不改代码/测试；Node 沿用 v0.268 **25/25**/tsc 0；Maven 沿用 v0.270 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
