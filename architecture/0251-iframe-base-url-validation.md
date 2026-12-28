# ADR 0251：iframe base-url 凭据/查询/片段拒绝

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0250](0250-sdk-base-url-validation.md)

## 背景

v0.250 让 `AgentXEmbedClient` 构造拒绝带 userinfo/query/fragment 的 `baseUrl`，但 `agentx-frame-config.mjs` 的 `parseFrameConfig` 仍只校验绝对 http(s)，会让 iframe 配置先接受随后组件才失败。应与 SDK 同规则尽早给出固定 `AgentXFrameConfigError`。

## 决策

- `parseFrameConfig` 在 URL 解析与协议检查后：URL `username` 非空或 authority 部分含 `@` → `AgentXFrameConfigError('base-url must not include credentials')`；存在 `search` 或 `hash` → `AgentXFrameConfigError('base-url must not include a query or fragment')`。固定文案不回显 base-url、token 或解析值。
- 保留 http(s) 主机/端口/path 前缀（例如 `/base/` 规范化）；fragment 中 token 的读取/长度上限/不持久化、session-id/theme 校验不变；SDK 构造校验仍为最后一层。
- Node iframe-config 测试（总数 25 不变）在 unsafe 值测试补 3 个坏 base-url：含 `user:pw@`、`?tenant=other`、`#fragment`，断言固定类型/文案且不包含 token。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0251-*.log`。
- 0.244 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0251-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_70ee555a985e4f46b61fc92580d51c95`、`chatRun=run_0eb59a51ed5744ce91dc71b5de1637a7`、`iframeRun=run_670d993312c84901b76e3d1a3dc6a46b`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。
