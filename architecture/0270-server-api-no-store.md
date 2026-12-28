# ADR 0270：服务端 API 响应统一 no-store

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0268](0268-sdk-fetch-cache-redirect-hardening.md)

## 背景与决策

v0.268 在 SDK 侧设置 fetch `cache:'no-store'`；但服务端 `/v1/**` 的多数 JSON 响应此前未显式设置 Cache-Control，非 SDK 客户端或缓存层仍可能按默认规则处理敏感会话/运行/审批读取。现于 `WebCorsConfiguration` 新增独立的 `WebMvcConfigurer`，注册只作用于 `/v1/**` 的 `HandlerInterceptor`，在 `preHandle` 设置 `Cache-Control: no-store`。流式 SSE 在响应提交前同样设置该头。保持既有 CORS 白名单/暴露头/鉴权/业务语义不变，不影响非 `/v1` 路径；导出等已设置 no-store 的控制器结果保持一致。

`CorsApiTest.exposesOnlyTheCursorResponseHeadersToAllowedOrigins` 的 `/v1/audit/tool-calls` 真实 HTTP 响应新增断言 `Cache-Control` 含 `no-store`。

## 验证

- `mvn -s target\local-build-settings.xml package`：**329 run / 0 failures / 0 errors / 4 skipped**，BUILD SUCCESS，生成 `agentx-server/target/agentx-server-0.269.0-SNAPSHOT.jar`（58,623,476 bytes）；日志 `target/maven-package-v0270.log`。
- 本轮不改嵌入 SDK；Node 沿用 v0.268 **25/25**/tsc 0、Node 第二宿主与 Edge/Chrome 日志；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
