# ADR 0252：SDK/iframe token 空白与换行拒绝

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0251](0251-iframe-base-url-validation.md)

## 背景

`AgentXEmbedClient` 构造只把空字符串/null/非字符串 token 当作缺失，纯空白 token 仍会作为 `Authorization: Bearer` 值发出；含 CR/LF 的 token 还会依赖 fetch 的 header 校验抛错，错误不可控且可能泄露输入。iframe 配置已 trim token，但内部 CR/LF 仍会先通过。

## 决策

- SDK 构造：`!token || typeof token !== 'string' || token.trim().length === 0` → `TypeError('token is required')`；`token.includes('\r') || token.includes('\n')` → `TypeError('token must not contain line breaks')`。固定文案，不回显 token。有效 token 的保存/发送不变，不新增 token 缓存。
- iframe `parseFrameConfig`：既有的空/长度校验外，新增含 CR/LF → `AgentXFrameConfigError('token must not contain line breaks')`；不改变 fragment 清除、不持久化/不打印 token、session-id/theme/base-url 校验。
- Node SDK 首个测试新增空白 token 与 `abc\ndef` 两个 `assert.throws`；iframe-config unsafe 测试新增含换行 token 断言，且错误消息不得包含 token；Node 总数仍 25。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0252-*.log`。
- 0.244 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0252-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_82703b6d45d4475483094a26a21a0736`、`chatRun=run_3dcb54c326ca4562929fbccd324cd47d`、`iframeRun=run_ba05d6a231cf4fb19d45f22e6eeb88c5`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。
