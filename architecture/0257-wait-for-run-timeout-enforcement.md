# ADR 0261：waitForRun 超时中止挂起轮询

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0230](0230-wait-for-run-signal.md)

## 背景

`waitForRun(runId,{timeoutMs})` 原来只在 `await getRun` 返回后检查 deadline。若单次 `getRun` 的 fetch 一直挂起，超时不会生效，调用方可能永久等待；这与超时参数及取消约束不一致。

## 决策

- 每轮先计算剩余 deadline；到期直接抛既有 `AgentXEmbedError('AgentX run wait timed out',{code:'wait_timeout'})`，不再起下一次请求。
- **未提供 caller signal**：每次 `getRun` 使用内部 `AbortController.signal`，按剩余 deadline 设定 timer；timer 到点 abort 该次轮询（本地 fetch/等待），异常统一映射为固定 `wait_timeout`；finally 清理 timer。若很快得到终态，终态仍按原逻辑返回。
- **提供 caller signal**：为保持 `sendMessage` 等调用方“所有请求共用一个 controller.signal”的既有契约和 v0.230 信号透传，`getRun` 仍收到**同一个原 signal**，用 `Promise.race` 与剩余 deadline 的 timer 竞争，超时抛 `wait_timeout` 但**不 abort caller signal**；调用方可继续 abort 自己的 signal，挂起的底层 fetch 在超时后可能继续至 caller abort/settle（waitForRun 仅本地等待超时，不承诺撤销服务端已接受动作）。finally 清理 timer，不添加自动重试。
- Node 测试（总 25 不变）在 `waitForRun` 用例新增：无 signal 的挂起 fetch 在 20ms 后 `wait_timeout` 且捕获的 fetch signal.aborted=true；带 caller signal 的挂起 fetch 同样 `wait_timeout`，但 getRun 收到的 signal 与 caller signal 同一对象且未因超时 aborted；既有 signal 透传断言保留（所有请求同一 signal）。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0257-*.log`。
- 0.254 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0257-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_5b0def1838334956829d1b3f1e2c6a66`、`chatRun=run_95a408f444eb45aaa40042fe779b5d76`、`iframeRun=run_833956d16a554d4aa09b816bd8b09a13`。无 Java 改动：默认 Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**。
