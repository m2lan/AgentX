# ADR 0179：Web Component cancel 返回服务端 RunView

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0177](0177-chat-send-message-return-run-view.md)、[ADR 0050](../architecture/0050-embed-web-component.md)

## 背景

`<agentx-chat>.cancel()` 原只调用 `client.cancelRun` 并丢弃返回的 `RunView`。v0.179 让调用者能直接获得取消请求的服务端结果，而无需再查一次 run。

## 决策

- `AgentXChatElement.cancel()`：无 `_client`/`_runId`/`_sending` 时返回 `null`；调用 `client.cancelRun` 后保存并返回服务端 `RunView`（仍 `_statusText('Cancelling…')`）；请求抛错时按既有行为 `_dispatchError(error)` 并返回 `null`。原 SSE 终态事件、取消按钮/Escape 快捷键、DOM 行为不变。
- `agentx-chat.d.mts` 改 `cancel(): Promise<RunView | null>`；`embed-sdk/README.md` 同步。无服务端/API/DB 改动。
- 测试：`agentx-chat.test.mjs` 的 Escape 取消测试让 mock `cancelRun` 返回 `{runId:'run_chat',status:'cancelled'}`，验证 Escape 仍调用一次；再直接 `await element.cancel()` 断言返回值 deepEqual 且调用两次。

## 验证

- Node 全量 **23/23**（`target/node-v0179-*.log`）；TypeScript strict NodeNext tsc exit 0。无 Java 改动：Maven 沿用 v0.176 **326/322/4 skipped**，PG 沿用最后成功 v0.175 **326/326**（Docker Desktop 引擎仍不可用，v0.176 以后未重跑 PG）。
