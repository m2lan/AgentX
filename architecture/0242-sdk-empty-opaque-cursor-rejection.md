# ADR 0242：SDK 空 opaque cursor 拒绝

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0224](0224-embed-cursor-cycle-protection.md)

## 背景

共享 `iterateCursorPages` 原来只在 `nextCursor === null` 时结束；遇到空字符串响应头（或异常 page 值的非字符串）会继续把空 `cursor=` 发给下一请求。空字符串不是合法游标或正常末页标记（正常末页是 `null`），可能造成无意义请求或依赖服务端 400。

## 决策

- `iterateCursorPages` 在 `page.nextCursor === null` 后新增：若非 `typeof === 'string'` 或 `length === 0`，立即抛对应既有 `Session/Run/Approval/Approval vote/Audit pagination cursor did not advance` 文案，不再发下一请求。非空游标继续走原有 seen Set 循环检测与严格 keyset 透传。
- Node guard 测试在既有用例（总 25 不变）末段设置 sessions mock 返回 `X-AgentX-Session-Next-Cursor: ''`，调用 `iterateSessions({pageSize:1})` 断言抛固定文案且期间只发 1 次请求；关闭之前 cycle mock 模式保证场景独立。无服务端/API/DB 改动。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0242-*.log`。
- 0.235 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0242-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_ec33de8c571a4098b9417236d240cf66`、`chatRun=run_7f3fadde0fa44ba6aa57d2a0847585b4`、`iframeRun=run_250999e792b341aba43ca11ed34b3e3c`。无 Java 改动：默认 Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。
