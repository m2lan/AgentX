# ADR 0265：Chat 发送结束清理 AbortController

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0257](0257-wait-for-run-timeout-enforcement.md)、[ADR 0238](0238-chat-stop-runid-lifecycle.md)

## 背景与决策

Chat `sendMessage` 的 finally 只清 `_abort=null`，不 abort controller。v0.257 起带 caller signal 的 `waitForRun` 超时以 `wait_timeout` reject 但不 abort caller signal（保持 caller 控制），因此 Chat 的 10s wait 超时后，其内部那一次挂起 `getRun` fetch 可能继续在途；成功结束后 controller 也未被释放。现 finally 仅当 `this._abort === controller` 时清空并 `controller.abort()`。这不影响 Stop/newSession/断开连接等已有 abort 路径，所有请求仍共用同一个 controller.signal；终态处理后取消尾部请求。

Chat 现有首个测试新增断言：发送完成、`isSending=false` 后 `messageRequests[0].signal.aborted === true`。Node 测试总数仍 25。

## 验证

- 环境注意：本轮 pwsh 默认 `node` 指向 Node 14（无 `node:test`），Node 测试/tsc/浏览器脚本显式使用 `C:\Users\Administrator\AppData\Local\ms-playwright-go\1.50.1\node.exe`（v22.13.1）并置于 PATH。
- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0265-*.log`。
- 0.259 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0265-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_4995fdaf46ef40d68edea5c97f4c7054`、`chatRun=run_d2b29b8b79574867afadae765b9b7d7a`、`iframeRun=run_a192a45db408429993d1bd8e3604f276`。无 Java 改动：默认 Maven 沿用 v0.260 当前 v0.259 树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
