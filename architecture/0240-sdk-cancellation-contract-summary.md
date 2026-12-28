# ADR 0240：SDK 取消契约文档汇总

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0235](0235-sdk-write-requests-abort-signals.md)、[ADR 0238](0238-chat-stop-button-runid-lifecycle.md)

## 背景与决策

v0.230–v0.238 分几轮为所有公开网络方法补齐 AbortSignal 并修复 Chat 初始请求/Stop。版本 bullet 分散，宿主不易确认契约边界。v0.240 在 embed-sdk README 顶部新增取消总览：

- 所有公开网络方法接受可选 `signal?: AbortSignal` 并通过 fetch 透传；`waitForRun` 每次轮询 GET 共用同一 signal；`<agentx-chat>` 一次发送中的 createSession/startRun/streamRun/waitForRun 共用同一 controller.signal。
- opaque cursor 迭代器每轮请求前 `throwIfAborted`，已取消迭代不请求。AbortSignal 仅取消客户端等待/传输，不能撤销服务端已接受动作，不自动重试/重连。
- Chat 新消息清空旧 runId，当前 startRun 返回 runId 前 Stop 禁用；可用后的 Stop 调服务端 cancelRun。
- README 当前边界补 v0.230–v0.235 全网络方法 signal、v0.237–v0.238 Chat 行为及 v0.228/v0.233/v0.239 双浏览器 smoke 现状。仅文档/版本，不改代码/测试/API/DB。

## 验证

- 按 mjs 读取公开方法清单核对每个网络方法均接受/透传 signal；未改运行代码，沿用 v0.238 Node **25/25**/tsc 0、v0.236 当前树 Maven **329/325/4 skipped**、PG 16 v0.225 **329/329**（端口 55526）与 v0.238 Edge/v0.239 Chrome 日志。
