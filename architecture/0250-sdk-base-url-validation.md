# ADR 0250：SDK baseUrl 凭据/查询/片段拒绝

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0048](0048-embed-sdk.md)

## 背景

`AgentXEmbedClient` 构造只检查 `baseUrl` 为绝对 http(s)。URL 中的 userinfo 或 `?query`/`#fragment` 会与后续拼接 API 路径冲突（query 被移位到另一路径），也可能让宿主误把凭据放入 URL；反向代理路径前缀则是合法用例，应保留。

## 决策

- 构造 `new URL(baseUrl)` 后除原协议检查外：
  - 若 URL `username` 非空或 authority 部分含 `@` → `TypeError('baseUrl must not include credentials')`；
  - 若 URL 有 `search` 或 `hash` → `TypeError('baseUrl must not include a query or fragment')`。
- 错误文案固定、不回显 URL 中的值；不限制 http(s) 主机/端口/path 前缀；现有去掉尾部斜杠与 fetch 箭头包装不变。仅 SDK 构造校验，不改服务端鉴权/API/CORS。
- Node 首个 SDK 测试新增 3 个 `assert.throws`：含 `user:pw@`、`?tenant=other`、`#fragment`（总数 25 不变）。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0250-*.log`。
- 0.244 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0250-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_eaf462b0aa314ff7accc01ef7d28647c`、`chatRun=run_1c2d842d11854ad791c82d97c8736036`、`iframeRun=run_d35655ed1c264070aa83010886d27976`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。
