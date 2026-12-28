# ADR 0237：Chat 初始请求 AbortSignal 传播

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0235](0235-sdk-write-requests-abort-signals.md)、[ADR 0050](0050-web-component.md)

## 背景

`<agentx-chat>.sendMessage` 已把内部 `AbortController.signal` 传给 `streamRun` 和 `waitForRun`，但初始的 `createSession`/`startRun` 未传；disconnectedCallback/newSession 等触发 abort 时，初始网络请求仍无法中止。v0.235 已让这两个 SDK 方法支持 signal。

## 决策

- `sendMessage` 在调用 `client.createSession({title, signal: controller.signal})` 和 `client.startRun(..., {idempotencyKey, signal: controller.signal})` 时传递同一个 controller.signal；原有 `streamRun`/`waitForRun` 已使用该 signal，至此一次发送的全部网络请求共用同一取消信号。
- 不改变重试、自动取消、服务端运行取消或显式 `cancel()` 语义；abort 只是本地 fetch 取消信号，不能撤销服务端已接受的动作（既有说明仍适用）。
- chat Node 测试的 fake transport 记录 `init.signal`；在既有首次发送用例中追加断言（总 25 不变）：createSession 的 signal 是 AbortSignal，且除后来 rename 请求外全部消息请求的 signal 严格等于 createSession 的 signal（≥4 次）。无新增测试数量/服务端/DB 变更。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0237-*.log`。
- 0.235 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0237-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_44ed5487b8a24037971b32880fdab5ea`、`chatRun=run_a075fa4193f444c4924f0055a483ad5f`、`iframeRun=run_fcee7f0d734d47f29a28a131b117a0d8`。无 Java 改动：Maven 沿用 v0.236 当前树 **329/325/4 skipped**（临时 0.235 构建后现版本 0.236）；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
