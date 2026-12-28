# ADR 0177：Web Component sendMessage 返回最终 RunView

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0050](../architecture/0050-embed-web-component.md)、[ADR 0121](../architecture/0121-agentx-chat-typescript-types.md)

## 背景

`<agentx-chat>.sendMessage(text?)` 原只返回 `Promise<void>`；宿主若需把最终回复/runId 用于自身界面或链路追踪，只能监听 `agentx-run-complete` 事件。v0.177 让成功发送也直接 resolve 最终公共 `RunView`。

## 决策

- `AgentXChatElement.sendMessage` 初始 `finalResult=null`；仅当收到 `run.completed` 并经既有 `client.waitForRun` 获取 `finalRun` 后，在派发 `agentx-run-complete` 前设置 `finalResult=finalRun`；函数最终 `return finalResult`。失败、取消、异常、空文本或正在发送时的早退均返回 `null`；原有事件、DOM 文本、状态与 abort 行为不变。
- `agentx-chat.d.mts` 的 `sendMessage(text?: string)` 返回类型改为 `Promise<RunView | null>`；`embed-sdk/README.md` 同步方法语义。
- 测试：`agentx-chat.test.mjs` 首个流程改为直接调用 `sendMessage('hello')`，与 `agentx-run-complete` 事件并行等待并断言返回值 deepEqual；其他测试仍覆盖表单 submit 路径。`browser-host.html` 在真实聊天验收中 `await sent`，断言 `sentChatRun.runId/reply` 与 `chatRun` 一致并输出 `chatSendReturnedRun=true`。无服务端/DB/API 变更。

## 验证

- Node 仍 **23/23**（SDK 10 + chat 7 + iframe-config 4 + iframe-host 2）、TypeScript strict NodeNext exit 0，日志 `target/node-v0177-*.log`。
- 真实浏览器（0.175 JAR，包含 v0.176 错误协商修复）：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_a850ba84ad3444609f263c44aae97d9d`、`chatRun=run_7514717023ae40fda70b59528b545789`、`iframeRun=run_1414ca6a380b4aabb95d694d9dc68413`，`chatSendReturnedRun=true`、`streamEventsTypeFiltered=true`、`eventsTypeFiltered=true`，日志 `target/browser-acceptance-v0177.log`。
- 无 Java 改动：Maven 沿用 v0.176 的 **326/322/4 skipped**；PG 仍因 Docker Desktop 引擎不可用未重跑，最后成功 PG 为 v0.175 **326/326**（端口 55505）。
