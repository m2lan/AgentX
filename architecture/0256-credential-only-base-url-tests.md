# ADR 0256：仅 userinfo 密码的 baseUrl 回归测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0250](0250-sdk-base-url-validation.md)、[ADR 0251](0251-iframe-base-url-validation.md)

## 背景与决策

SDK 与 iframe 配置的 credentials 检查使用 `username` 非空或 authority 部分含 `@`，目的是同时覆盖 username 为空、仅携带 userinfo 密码的 URL（例如 `https://:pw@host`）。此前测试只有 `user:pw@`，没有锁定这一分支。本轮仅扩展测试（Node 总数仍 25）：

- `agentx-embed.test.mjs` 首个 SDK 测试新增 `https://:pw@agentx.example` → `baseUrl must not include credentials` 的 `assert.throws`。
- `iframe-config.test.mjs` unsafe base-url 清单新增 `https://:pw@agentx.example.com` → `/must not include credentials/`，继续断言不回显 token。
- 无运行时/服务端改动；行为沿用 v0.250/v0.251 的 authority `@` 检查。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0256-*.log`。
- 无运行时改动，浏览器沿用 v0.255 当前树新 JAR 的 Edge `target/browser-acceptance-v0255-full.log` 与 Chrome `target/browser-acceptance-v0255-chrome-full.log`；Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。
