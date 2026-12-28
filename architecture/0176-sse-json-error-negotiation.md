# ADR 0176：SSE 错误响应 JSON 协商修复与浏览器 type 过滤验收

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0175](0175-sse-run-event-type-filter.md)

## 背景

v0.175 新增 SSE `type` 过滤后，默认 Maven 测试用不带 `Accept` 的请求断言空白 type 为 400；真实浏览器 smoke 使用 SDK `Accept: text/event-stream`，发现 `ApiExceptionHandler` 返回的 `ErrorView` 被内容协商成 500（SDK 收到 `status=500, code=''`）。需要保证 SSE 路由的参数/授权错误仍返回 JSON `ErrorView` 和正确状态码。

## 决策

- `ApiExceptionHandler.handle(PlatformException)` 与 `malformedBody(HttpMessageNotReadableException)` 的 `ResponseEntity` 显式设置 `Content-Type: application/json`；错误码映射、安全文案与 `WWW-Authenticate` 不变。无生产 schema/迁移/事件。
- 真实浏览器 smoke 扩展：`streamRun(runId,{after:0,type:'message.delta'})` 断言回放数量等于 SSE delta 统计且每项 type 正确；空白 `type:'   '` 捕获错误断言 400/`invalid_request`；报告新增 `streamEventsTypeFiltered=true`。
- `PlatformApiTest` SSE 测试增加带 `Accept: text/event-stream` 的空白 type 请求，断言 400 且响应体含 `"code":"invalid_request"`；SDK 单元测试继续验证 streaming type query。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0176.log`。
- 真实浏览器：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_fb3bc2e16d534c9eaff9fc72fe62e2a7`、`chatRun=run_97fc3566f3434ffeb0702d813e32a9c3`、`iframeRun=run_edc90fb6e66f43eb98f27fd116453c9b`，`streamEventsTypeFiltered=true`、`eventsTypeFiltered=true`、`eventsAfterFiltered=true`，日志 `target/browser-acceptance-v0176c.log`。
- Node 仍 **23/23**、TypeScript strict NodeNext exit 0（v0.175 已跑，SDK 自那以后未改）。Docker PostgreSQL 16 v0.176 未能重跑：Docker Desktop 引擎在启动尝试后仍不可用（无运行中 Docker 进程，`docker version` 连接失败）；最后成功 PG 验收是 v0.175 的 **326/326**（端口 55505，`target/postgres-acceptance-v0175.log`），本次仅改 HTTP 错误响应 `Content-Type`，由默认 Maven 与真实浏览器覆盖。
