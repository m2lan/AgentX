# ADR 0230：waitForRun 向 getRun 传递 AbortSignal

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0048](0048-embed-sdk.md)

## 背景

`waitForRun` 已接受 `signal` 并在轮询间 `delay` 时响应取消，但 `getRun(runId)` 没有 signal 参数，取消不能中止在途的 `GET /v1/runs/{runId}`，慢网络下 host 仍需等待该 fetch 完成。

## 决策

- `AgentXEmbedClient.getRun(runId,{signal}={})` 将 signal 传入 `request(...)` → fetch；保留返回 `RunView` 与错误行为。
- `waitForRun` 每次轮询调用 `this.getRun(runId,{signal})`，与轮询间 delay 使用同一 signal；`waitForRun` 超时 `wait_timeout` 行为不变。
- `.d.mts` 同步 `getRun(runId: string, options?: { signal?: AbortSignal }): Promise<RunView>`。
- Node 测试扩展现有 waitForRun 用例（总 25 不变）：自定义 fetch 记录 `init.signal` 并等待 abort；断言身份等于传入 controller.signal，调用 controller.abort() 后 `waitForRun` 以 `error.name==='AbortError'` 拒绝。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0230-*.log`。
- 0.225 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0230-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_43452dd363254c2c897502dc6b78b90d`、`chatRun=run_266e2619263949399de188ab6cf17309`、`iframeRun=run_0804d751f5e045d39fc3774b87f4417a`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
