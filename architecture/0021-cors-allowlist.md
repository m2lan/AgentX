# ADR 0021：浏览器 CORS 白名单

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0016](0016-embed-token-signing-key-rotation.md)、[ADR 0018](0018-approver-pending-queue.md)

## 背景

embed token 的设计目标是让浏览器或嵌入组件直接调用 `/v1` API，但此前没有任何 CORS 配置；不同 origin 的宿主页面无法发起预检请求。直接放开 `*` 又会让任意网页利用宿主页面的 token 调用 API，管理员接口尤其不能被浏览器跨域访问。

## 决策

### 1. 显式精确 origin 白名单

新增 `agentx.cors.allowed-origins`（`CorsProperties`，前缀 `agentx.cors`）：

```yaml
agentx:
  cors:
    allowed-origins:
      - https://embed.example.com
      - http://localhost:3000
```

也支持环境变量 / properties 的逗号列表形式 `AGENTX_CORS_ALLOWED_ORIGINS=https://embed.example.com,http://localhost:3000`。

- 列表为空或只含空白（包括默认环境变量占位符）表示**不配置 CORS**，行为与之前相同。
- 每项必须是精确的 `http(s)` origin：scheme + authority，不能带路径、query、fragment 或 userinfo。拒绝 `*`、`https://*.example.com` 等通配符（启动时 `IllegalArgumentException`）；scheme 和 authority 统一小写；重复项去重，末尾 `/` 可接受。
- 白名单在启动时读取，修改需要重启。没有热加载。

### 2. 只对浏览器必要的请求头和路径开放

`WebCorsConfiguration` 仅对 `/v1/**` 注册 CORS：

- 方法：`GET`、`POST`、`DELETE`、`OPTIONS`。
- 请求头：`Authorization`、`Content-Type`、`Idempotency-Key`、`Accept`、`Last-Event-ID`。
- `allowCredentials(false)`：使用 `Authorization: Bearer`，不使用 cookie；响应不会授予浏览器凭据共享。
- 预检缓存 `maxAge(600)` 秒。
- **不**允许 `X-AgentX-Admin-Key`；管理员接口应继续由宿主后端调用。即使浏览器发送该 header 预检，也会被 CORS 拒绝。
- 响应头：v0.20 起只额外暴露 `X-AgentX-Audit-Next-Cursor`，v0.22 增加 `X-AgentX-Approval-Next-Cursor`，让白名单 origin 的浏览器能读取审计与待审批队列的翻页游标；不使用 `*`，也不暴露 `Authorization`。

`/v1/**` 中现有控制器的认证和 scope 校验完全不变：CORS 允许的是浏览器读取响应的前提，不是授权；没有有效 embed token 仍返回 `401`，资源归属仍按 token 主体校验（跨租户/用户 `404` 或审批场景的既有规则）。

### 3. 配置模型与实现边界

- `CorsProperties.normalizedAllowedOrigins()` 是唯一规范化/校验入口，启动创建 `WebMvcConfigurer` 时调用，因此非法配置 fail-fast。
- `WebCorsConfiguration` 仅提供 Spring MVC `CorsRegistry` 映射；不使用 `*`，不覆盖 Spring 默认的安全机制，也不引入外部依赖。
- 仅支持 `/v1/**` 的单一白名单；没有按路径/租户区分的 origin 策略、iframe `frame-ancestors`、CSP 或 Web Component SDK。

## 非目标与限制

- 只设置了 CORS；没有 iframe 嵌入头、CSP、Web Component、CORS 动态管理 API 或每个租户的 origin 配置。
- 不支持通配符/子域匹配；每个实际使用的浏览器 origin 必须显式列出。
- 不使用 cookie/session；如果宿主把 token 放进可被跨站脚本读取的位置，CORS 不能防止 XSS；仍需按前端安全实践处理 token。
- 没有跨域 credential 模式；管理员密钥 header 永远不在允许列表内。
- SSE 仍由 `fetch`/EventSource 集成处理；`Last-Event-ID` 已在允许头中，但没有新增浏览器 SDK。

## 验证

- `CorsPropertiesTest`（3 个）：规范化/小写/去重/忽略空白；拒绝 `*`、子域通配符、路径、非 http、userinfo、query；逗号分隔属性形式的绑定。
- `CorsApiTest`（1 个，真实 Spring HTTP）：允许的 origin 的 OPTIONS 预检返回 `Access-Control-Allow-Origin`，允许 POST 和 `Authorization`/`Content-Type`/`Idempotency-Key`；非白名单 origin 与请求 `X-AgentX-Admin-Key` 的预检返回 `403`；不返回 `Access-Control-Allow-Credentials`。
- v0.20 为 `CorsApiTest` 增加 1 个用例：白名单 origin 携带 auditor token 的 GET 响应只暴露审计/审批游标响应头（`X-AgentX-Audit-Next-Cursor` 与 v0.22 的 `X-AgentX-Approval-Next-Cursor`），不暴露 `Authorization` 或 `*`。
- 全量：**159 个测试，155 通过 / 0 失败 / 4 skipped**；本改动无数据库迁移，不影响之前的 V5 schema。
