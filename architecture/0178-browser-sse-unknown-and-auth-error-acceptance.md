# ADR 0178：浏览器 SSE 未知 type 与 401 错误协商验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0176](0176-sse-json-error-negotiation.md)、[ADR 0177](0177-chat-send-message-return-run-view.md)

## 背景

v0.176 修复 SSE 路由在 `Accept: text/event-stream` 下错误响应被协商为 500 的问题，并覆盖空白 type 的 400。v0.178 在真实 headless 浏览器中补验未知 type 的合法空流行为，以及无效 token 的认证错误同样返回 JSON `ErrorView`。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在空白 type 检查后调用 SDK `streamRun(runId,{after:0,type:'no.such-browser-event'})`，遍历消费并断言没有事件、迭代正常结束（run 已终态时连接关闭）；使用 `new AgentXEmbedClient({baseUrl,token:'not-a-valid-browser-token'})` 请求已存在 run 的 SSE（`type:'run.completed'`），捕获错误断言 `status===401` 且 `code==='unauthenticated'`；报告新增 `streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`。
- 仅真实浏览器 smoke 验收，无生产/API/DB/依赖改动；仍使用临时服务、临时 SQLite、loopback 与临时浏览器 profile，finally 清理。

## 验证

- 使用 0.175 JAR（已包含 v0.176/ApiExceptionHandler 修复）运行 `./scripts/verify-browser-embed-acceptance.ps1`：exit 0，`sdkRun=run_e49ac41494a244c8922711f7b7f1a169`、`chatRun=run_0d0519d924124eeb9031571af389031e`、`iframeRun=run_85ed2d3a967a4926bae7de3727b9ca09`，`streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`、`streamEventsTypeFiltered=true`、`chatSendReturnedRun=true`、`eventsTypeFiltered=true`、`theme=#111827`，日志 `target/browser-acceptance-v0178.log`（脚本输出不含历史 PASSED 标题行，但退出码 0 且全部结果项为 true）。
- 无 Java 改动：Maven 沿用 v0.176 **326 run / 322 pass / 4 skipped**；Node/tsc 沿用 v0.177 **23/23**、tsc 0；PG 因 Docker Desktop 引擎不可用仍沿用最后成功 v0.175 **326/326**（端口 55505）。
