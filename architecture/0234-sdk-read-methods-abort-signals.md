# ADR 0234：其余 SDK 读取方法 AbortSignal

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0232](0232-sdk-list-abort-signals.md)

## 背景

v0.230–v0.232 已覆盖 run 轮询、列表/分页/迭代器；单对象/配额/用户连接/审计汇总/导出这些读取方法仍不能传 `signal`，取消语义不完整。

## 决策

- 为以下 SDK 读取方法增加 `signal` 并透传到 `request`/fetch：
  - `getSession(sessionId,{signal}={})`
  - `getApproval(runId, approvalId, {signal}={})`
  - `getCurrentLimits({signal}={})`
  - `listUserConnections({signal}={})`
  - `summarizeAuditToolCalls({...,signal})`
  - `exportAuditToolCalls({...,signal})` 直接在 `this.fetch(...init)` 加 `signal`
- 返回结构/URL/鉴权/错误处理不变；`.d.mts`/README 同步。未改 start/rename/cancel/审批决定/OAuth 授权完成/撤销/audit deliver 等写请求。
- Node 事件用例追加断言（总 25 不变）：自定义 fetch 捕获 `init.signal` 并返回 200 `{}`，依次调用上述 6 个方法，断言捕获 6 次且全部等于同一 controller.signal，`exportAuditToolCalls` 文本正常返回。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0234-*.log`。
- 0.225 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0234-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_f5173d17e8f249daabb91696ad6de6dd`、`chatRun=run_3022189c33d74f6da050bb0fab3a09b1`、`iframeRun=run_eca144bd0de2451a9cfb23ef3a3bbac8`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
