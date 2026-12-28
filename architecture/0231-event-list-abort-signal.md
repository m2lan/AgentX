# ADR 0231：事件列表与分页迭代 AbortSignal

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0230](0230-wait-for-run-signal-propagation.md)、[ADR 0204](0204-run-events-next-after.md)

## 背景

`streamRun` 支持 `signal`，`waitForRun` 已传递 signal 到 `getRun`，但事件列表、事件分页与 `iterateEvents` 没有取消入口；在途 GET 无法中止，迭代器在已取消时仍会发请求。

## 决策

- `listEvents(runId,{after,type,limit,signal}={})` 将 signal 传入 `request(...)`；`listEventsPage(...)` 将 signal 传入 `requestWithMeta(...)`；返回结构与 cursor 校验不变。
- `iterateEvents(runId,{after,type,pageSize=100,signal}={})` 在每轮发请求前 `signal?.throwIfAborted()`，并把 signal 传给 `listEventsPage`；取消语义沿用标准 AbortSignal/AbortError。`.d.mts` 对三者补 `signal?: AbortSignal`。
- Node 事件用例补充（总 25 不变）：
  - 预先 abort 的 `iterateEvents` 不发任何 fetch 并以 AbortError 拒绝；
  - 自定义 fetch 记录 `init.signal` 并等待 abort，断言其身份等于 controller.signal，`listEventsPage` 在途请求以 AbortError 拒绝；
  - `listEvents(...,{signal})` 将 signal 传入自定义 fetch 且仍解析 JSON。
- 其他 list/迭代器的 signal 支持不在本次范围；不改变服务端/API/DB。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0231-*.log`。
- 0.225 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0231-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_2dd45e42197944898f9fc7f4af661f1c`、`chatRun=run_31c1c0a10a4a444c9c55133752e40645`、`iframeRun=run_a8ef8545311d4998ad4184739a5c58b6`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
