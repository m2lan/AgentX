# ADR 0007：配置驱动的 HTTP GET 只读连接器

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0006](0006-read-only-tools.md)

## 背景

v0.6 已定义平台自有 `ReadOnlyTool` 与 AgentScope 桥接，但每个宿主都要自己写 HTTP 客户端、校验参数、拼 URL 和处理鉴权。需要一个能立即接入只读业务接口、同时不把任意 URL 或写方法交给模型的最小连接器。

## 决策

### 1. 独立连接器模块，只依赖核心

新增 `agentx-connector-http`，只依赖 `agentx-core`。它不依赖 Spring、AgentScope 或服务层；Spring 配置绑定在 `agentx-server` 的 `HttpConnectorConfiguration`。默认 `agentx.connectors.http.enabled=false`，没有任何预置工具。

每个工具显式配置：

- `name` / `description` / `input-schema`；
- `base-url` / `path` / `query` 映射；
- `headers`；
- `allowed-tenants`（必填）、可选的 workspace/agent/user allowlist；
- `connect-timeout-ms` / `request-timeout-ms` / `max-response-bytes`。

开启连接器但无工具、工具名重复、占位符/Schema/作用域不合法时启动失败，不静默忽略。

### 2. 只有固定 GET，模型不能决定目标

连接器只创建 HTTP GET。`base-url`、scheme、host、端口、方法、路径模板和请求头都是宿主配置，模型只能通过 `arguments` 填充已声明的路径参数和 query 参数：

- 输入 Schema 之外的参数一律拒绝；
- 必填项、基础类型（string/number/integer/boolean/array/object）和可选 enum 在平台校验；
- 路径占位符必须引用必填标量 Schema 参数；
- 路径参数拒绝空值、`.`、`..`、`/`、`\` 和控制字符，然后做 UTF-8 百分号编码；
- query 名和值同样按组件编码，不允许模型拼 URL；
- 重定向显式禁止（`HttpClient.Redirect.NEVER`）。

配置模型没有 `method`、任意 header 透传或请求体入口。后续写连接器需要另行走审批/确认和幂等设计，不能在这个 GET 工具上加方法开关。

### 3. 每工具显式作用域

`HttpReadOnlyToolProvider` 只对匹配的已认证 `RuntimeRequest` 返回工具：

- `allowed-tenants` 必须非空且精确匹配；
- `allowed-workspaces` / `allowed-agents` / `allowed-users` 为空时不额外限制，非空时精确匹配；
- 同一个配置中重复的工具名（忽略大小写）导致启动失败。

这仍是粗粒度工具可见性，不是业务资源级授权。共享静态 token 会以连接器身份访问上游；远端系统必须按业务资源和调用者继续授权。若需要用户级委派，应实现自己的 `ReadOnlyToolProvider`/连接器并使用每用户 OAuth 或其他凭据。

### 4. 凭据只来自配置和环境变量

Header 值由宿主配置，推荐用 `${ENV_VAR}` 占位符；令牌不进入源码、默认配置、公共事件或异常。工具配置的 `toString()` 不包含 headers，日志只记工具名、run id 和异常类名。

这些是静态共享凭据：没有 OAuth 刷新、轮换、密钥库集成、代理授权或用户级 token 传递。上游 URL 也可以配置为内网 HTTP；连接器不会替部署方强制 HTTPS，生产应由网络和配置策略约束。

### 5. 响应和错误的边界

- 2xx：读取最多 `max-response-bytes` 字节（默认 64 KiB，上限 200,000），以 UTF-8 返回给模型；空响应允许。
- 非 2xx：只返回 `"HTTP tool returned status <code>"`，不把上游正文交给模型或公共事件。
- 超过大小上限：返回固定大小错误，不保留截断正文。
- 超时：固定超时错误；网络异常：固定请求失败错误。日志不含 URL、参数、结果或异常 message。
- 响应不跟随重定向，所以不会把 Authorization 发到另一个主机。

连接器仍通过 AgentScope 适配器在 `boundedElastic` 上执行，并产生既有的 `tool.call.*` 公共事件。参数和响应正文不进入事件表。

### 6. 与宿主 provider 组合

`AgentScopeRuntimeConfiguration` 现在收集所有 `ReadOnlyToolProvider` Bean，并在 run 级拼合工具列表。HTTP 连接器的 provider 可以与宿主自定义 provider 共存；重复工具名会在该 run 组装 Toolkit 时失败，不会默默覆盖。

### 7. 配置绑定的数组归一化

Spring Boot 将泛型 `Map<String,Object>` 中的嵌套数组（例如 `input-schema.required`）绑定为数字键 map 时，连接器同时接受普通 List 和数字键 map；这样 YAML、properties 和直接 Java 构造都一致。真正执行前仍转换为平台校验使用的 required 列表。

## 验证

- 9 个连接器测试，使用本机 `HttpServer`（不访问外网）：
  - 配置 header、路径参数和 query 编码（含 `&`/空格）正确发送；
  - 未知参数、缺失必填、错误类型、`..`、斜杠和 URL 形式的值在发请求前被拒绝；
  - 302 不跟随，目标路径未收到请求；
  - 404 不泄漏上游正文；超限响应不返回截断内容；请求超时返回固定错误；
  - provider 按 tenant/workspace/agent/user 精确过滤；
  - 重复工具名和缺失 tenant scope 启动前失败。
- 2 个 Spring 配置测试：用 `Binder` 验证规则化的配置绑定、provider 过滤及开启但无工具时快速失败；`AgentScopeRuntimeConfiguration` 组合多个 provider 的测试。
- 既有 56 个测试继续通过，共 **68 tests / 0 failures / 0 errors**。
- 未对真实业务系统或真实模型做在线验收；连接器只对本机测试 HTTP 服务验证。

## 已知限制

1. 只有 GET；没有写方法、审批、幂等、补偿；不支持请求体或 GraphQL。
2. 只有配置化连接器，没有 OpenAPI 自动导入、MCP 客户端或业务连接器 SDK 动态发现。
3. 静态共享 header 凭据不是每用户委派，没有 OAuth 流程、令牌刷新/轮换或密钥库。
4. 无重试、熔断、速率限制、连接池专门调优、证书固定、显式代理配置或指标。
5. 响应固定按 UTF-8 解释，不解析 Content-Type/字符集；无 JSON Schema 的完整校验器，只实现本连接器需要的类型、必填和 enum 子集。
6. 取消或超时不会强制中断已经开始的阻塞 HTTP 请求；工具作者需依赖配置的连接/读取超时。
7. 没有版本化数据库迁移或真实 PostgreSQL 验收；本轮无 schema 变更。
