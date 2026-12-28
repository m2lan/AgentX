# ADR 0238：Chat Stop 按钮与 runId 生命周期修复

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0237](0237-chat-send-signal-propagation.md)、[ADR 0180](0180-chat-identity-getters.md)

## 背景

`<agentx-chat>.sendMessage` 未在新消息开始时清空上一轮 `_runId`，而 `_setBusy(true)` 只要 busy 就启用 Stop。因此：

1. 新消息的 `createSession`/`startRun` 尚未返回时，点击 Stop 会使用上一条 runId 调用 `cancelRun`，可能误取消上一轮；首条消息时 `_runId` 为 null 则 Stop 可见但调用无效果。
2. `cancel()` 只在 `_client && _runId && _sending` 时调用 `cancelRun`；在尚不知当前 runId 时无法安全取消新 run。

## 决策

- `sendMessage` 在通过非空/非发送中检查后、开始新发送前设置 `this._runId = null`；当前公开 `runId` getter 在启动新消息阶段返回 null，`startRun` 返回后设置新 runId。
- `_setBusy(busy)` 中 `this._cancel.disabled = !busy || !this._runId`；`startRun` 成功设置 `_runId` 后立刻 `_cancel.disabled = false`。因此 Stop 只在当前 runId 已知且发送中可用，不会无作用或误取消旧 run。
- 不改变显式 `cancel()` 的调用语义（仍在 `_sending && _runId` 时调用服务端 `cancelRun`）或服务端状态机；不增加自动取消或重试。
- chat Node 测试扩展（总 25 不变）：首次发送后立即断言 `runId===null` 且 Stop disabled；Escape 取消用例先设 `_runId=null/_setBusy(true)` 断言 Stop disabled 且 `cancel()` 返回 null，再设置 runId 并 `_setBusy(true)` 断言 enabled 后继续既有取消断言。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0238-*.log`。
- 0.235 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0238-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_bb77209061124322bc2611dabab42cf2`、`chatRun=run_9516cc2b1c7541a8a0580f7d8f2ca198`、`iframeRun=run_c4fbdbd64cdf4e21924b0287dd92d83c`。无 Java 改动：Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
