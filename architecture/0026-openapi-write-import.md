# ADR 0026：OpenAPI 写操作受控导入

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0007](0007-http-read-only-connector.md)、[ADR 0013](0013-http-write-connectors-and-idempotency.md)、[ADR 0025](0025-openapi-readonly-import.md)

## 背景

v0.23 已能把 OpenAPI 3.0/3.1 JSON 文档中显式点名的 `GET` 操作导入为只读工具，但写操作仍只能手工抄成 `write-tools` 配置。手工抄写既容易在生产环境出现字段映射偏差，也容易让人想用“把 operation 全量导入”来省事。写操作还必须保留只读导入之后的全部安全边界：固定 host 与 method、显式作用域、platform 审批、幂等请求头和按用户委派凭据，不能因为来源是 OpenAPI 文档就放宽。

## 决策

### 1. 独立配置与显式白名单

在 `agentx.connectors.http` 下增加独立的 `openapi-write` 列表，与只读导入的 `openapi` 列表并存：

```yaml
agentx:
  connectors:
    http:
      enabled: true
      openapi-write:
        - name: orders-write
          location: classpath:openapi/orders-write.json
          allowed-operation-ids: [createOrderNote, deleteOrderNote]
          base-url: https://erp.internal.example.com   # 可选覆盖
          headers:
            X-Api-Key: "${ORDERS_API_KEY}"
          idempotency-header: X-Idempotency-Key
          credential-header: Authorization              # 可选，按用户委派时使用
          allowed-tenants: [tenant-a]
          allowed-roles: [finance]
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

- `location` 与只读导入一致：只接受 `classpath:` 或 `file:` 的 UTF-8 JSON 文档（最大 2 MiB），不远程抓取，不支持 YAML 或 Swagger 2.0；文档必须是 OpenAPI `3.0.x` 或 `3.1.x` 的 JSON object。
- `allowed-operation-ids` 必填且非空；每个 id 必须在文档 `paths` 中唯一存在，对应操作必须是 `POST`、`PUT`、`PATCH` 或 `DELETE`，并且是合法工具名（`^[a-zA-Z][a-zA-Z0-9_-]{0,63}$`）。未列出的操作不会注册；`GET`/`HEAD`/`OPTIONS`/`TRACE` 出现在写白名单中会启动失败，而不是被静默当成只读或写工具。
- 写导入与手写 `tools`、`write-tools`、只读 `openapi`、其他写导入共享不区分大小写的工具名空间，冲突即启动失败。`allowed-tenants` 仍必须显式声明，其他 scope 列表为空表示不额外限制。
- `openapi-write` 不会让 `openapi` 只读导入读取 `requestBody` 或注册写操作；两个列表各自渲染成不同类型的配置，不能通过给只读配置增加字段切换成写工具。

### 2. 支持的写操作子集

每个被允许的写操作：

- `path` 参数必须 `required: true`，schema `type` 为 `string`/`number`/`integer`/`boolean`；路径占位符集合必须与声明的 path 参数完全一致。
- `query` 参数同样要求标量 type，可选 `required`；参数名就是上游 query 名和输入 schema 属性名。路径级 `parameters` 可被操作级按 `(name, in)` 覆盖；参数级和 `#/components/...` 内部 `$ref` 按与只读导入相同的规则解析。
- `POST`/`PUT`/`PATCH` 必须声明 `requestBody.content["application/json"].schema`，不能同时声明其他 media type。schema 必须是 `type: object`，且至少有一个顶层属性；所有顶层属性都必须是 `string`/`number`/`integer`/`boolean` 标量。属性的上游 JSON 字段名与模型输入参数同名，并自动成为 body 映射（`bodyParameters`）；`required` 中的 body 字段进入输入 schema 必填项。`requestBody` 本身可以是内部 `$ref`，属性 schema 也可以解析内部 `$ref`。
- `DELETE` 不接受 `requestBody`，只使用 path/query 参数。`POST`/`PUT`/`PATCH` 没有 `requestBody` 或 body properties 为空会在启动时失败，因为现有 `HttpWriteToolConfig` 要求这些方法有显式 body 映射。
- body schema 的 `additionalProperties` 只允许缺省或 `false`；`allOf`/`oneOf`/`anyOf`/`not`/`if`/`then`/`else`/`patternProperties`/`unevaluatedProperties`/`dependentSchemas` 等未支持组合会使启动失败。数组/对象/无 type 的属性、与其他参数重名的 body 属性、`required` 引用未声明属性也都会失败。
- `header`/`cookie` 参数、参数 `content`、不支持的参数 `style`（路径仅 `simple`，query 仅 `form`）、`allowReserved`、operation/path 级 `servers`、外部/循环/无法解析的 `$ref`、server URL variables 一律拒绝。`security`/`components.securitySchemes` 不参与导入，不从 spec 自动构造 header 或凭据。
- description 取 `summary`/`description`，超过 2000 字符截断；缺失时回退为 `OpenAPI operation <operationId>`。

### 3. 授权、审批与幂等边界

- 导入结果直接复用 `HttpWriteToolConfig`，由 `HttpConnectorConfiguration` 合并进既有 `HttpWriteToolProvider`；没有新的执行路径。任何写调用仍必须经过 `ToolApprovalGate` 的 APPROVED 状态，审批、取消和租约 fencing 语义不变；导入配置不提供跳过审批的开关。
- 工具仍按导入配置的 tenant/workspace/agent/user/角色快照过滤；角色仍只能来自管理员签发的 embed token。静态 `headers`、`credential-header`、`idempotency-header`、超时、`max-response-bytes` 和安全 scope 全部来自管理员配置。`Idempotency-Key` 仍只在审批通过后由平台以 `approvalId` 生成并写入，不采用 spec 的 security 定义。
- base URL 来自 `base-url` 覆盖，否则来自文档 `servers[0].url`；必须是具体绝对 http(s) URL，不接受 userinfo、query、fragment 或 `{variable}`。host、path 模板、HTTP method 和 header 均不可由模型参数更改；沿用现有 `HttpWriteTool` 的无重定向、请求体上限和响应上限。
- 启动时 fail-fast；错误文案带来源标签/operation id/字段名等定位信息，但不包含 header 值或 spec 原文。导入失败不会回退为手写工具或放宽校验。

### 4. 分层与实现

- `agentx-connector-http` 新增不可变的 `OpenApiWriteImport` 与纯 JDK/Jackson 的 `OpenApiWriteToolImporter`；后者只产出既有 `HttpWriteToolConfig`，不依赖 Spring、AgentScope 或核心以外的新模块。
- `agentx-server` 的 `HttpConnectorProperties` 新增 `openapi-write` 绑定（独立 `OpenApiWrite` 类型，含 `idempotency-header`）。`HttpConnectorConfiguration.buildWriteToolProvider` 读取本地文档、解析导入配置并与手写 `write-tools` 合并；工具名在读取任何工具前统一查重，`buildReadOnlyToolProvider` 不会读取写导入。
- 没有新表、列、迁移、HTTP 路由、公共协议字段或事件；schema 版本保持 **5**。审批与幂等路径复用现有 v0.11–v0.13 实现。

## 非目标与限制

- 不导入 MCP、GraphQL、YAML、远程 spec URL、外部 `$ref`、OpenAPI callbacks/webhooks、multipart/form-data 或 application/x-www-form-urlencoded body、嵌套对象/数组 body、字段重命名映射、响应 schema、links 或 examples。
- 不是完整 OpenAPI 编译器；不解释 `allOf`/`oneOf`/`anyOf` 等组合 schema，也不把 spec 的 security schemes 变成平台授权。
- 不提供 OpenAPI 管理 UI/动态刷新；配置启动时读取，修改需要重启。不新增上游幂等/补偿保证；宿主与上游仍需按幂等键落实去重。
- 没有 JDBC/迁移改动，未重跑 PostgreSQL 实库验收（本机 Docker 引擎不可用）。

## 验证

- 新增 `OpenApiWriteToolImporterTest`（7 个）：显式允许的 POST/PUT/DELETE 才导入，path/query 标量参数、路径级参数继承与操作级覆盖、requestBody 内部 `$ref`、body 标量字段与 required 映射、enum 属性解析、默认及自定义幂等头；非写方法/未知 id/空白名单/重复 operationId 拒绝；缺失/非 JSON/多 media type requestBody、嵌套或数组属性、additionalProperties、组合 schema、未知 required、DELETE 带 body 拒绝；header/cookie、参数 content/style/allowReserved、servers 覆盖、path 必需性与占位符拒绝；外部/循环/未解析 `$ref` 拒绝；无效工具名、缺 tenant、非法/与静态 header 冲突的幂等头、旧 OpenAPI 版本拒绝。
- `HttpConnectorConfigurationTest` 从 9 个增至 11 个：从 classpath OpenAPI 绑定 `openapi-write`，只通过 `WriteToolProvider` 暴露指定操作并检查 tenant/role 过滤，`ReadOnlyToolProvider` 无泄露，`idempotency-header` 正确绑定；手写写工具与导入 operationId 重名、空 allowlist、把 GET 列进写白名单、文档中不存在的 operationId 均在启动配置阶段 fail-fast。
- 全量：**191 个测试，187 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收因未设置 `AGENTX_PG_TEST_URL` 跳过）；无数据库迁移，schema 版本保持 5。
