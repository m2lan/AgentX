# ADR 0235：SDK 写请求 AbortSignal 覆盖

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0234](0234-sdk-read-methods-abort-signals.md)

## 背景

v0.230–v0.234 让读路径支持 AbortSignal，但写/授权/审计交付仍不能传入 signal；宿主无法用同一取消机制中止正在等待的请求（仅取消网络等待，不代表服务端撤销已开始动作）。

## 决策

- 为以下 SDK 请求方法增加可选 `signal` 并透传到 `request`/`requestWithMeta`/fetch：
  - `createSession({title,context,signal})`
  - `renameSession(sessionId,title,{signal})`
  - `startRun(sessionId,message,{idempotencyKey,signal})`
  - `cancelRun(runId,{signal})`
  - `startUserAuthorization(provider,{signal})`
  - `completeUserAuthorization(provider,{state,code,signal})`
  - `revokeUserConnection(provider,{signal})`
  - `deliverAuditToolCalls({...,signal})`
  - `approve(runId,approvalId,{reason,signal})` / `reject(...)`
  - `decideBatch(decisions,{signal})`
- 只改变可选参数/透传，不改变 URL、body、鉴权、幂等键、审批/权限/服务端状态语义；客户端 abort 仅中止本地 fetch，不能撤销已发送的写请求。`.d.mts`/README 同步。Chat 组件现有调用不带 signal，行为不变。
- Node 事件用例追加（总 25 不变）：自定义 fetch 返回 200 `{}` 捕获 `init.signal`，依次调用 11 个上述方法，断言捕获 11 次且均等于同一 controller.signal。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0235-*.log`。
- 0.225 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0235-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_4adff667fec345eab858ab1f880abddb`、`chatRun=run_019fb13826bd4a5a8d2d245bcdcc8f1a`、`iframeRun=run_4e5bda4f6f734e76a97413bbf68defe1`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
