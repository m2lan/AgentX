# ADR 0025：OpenAPI 只读操作受控导入

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0007](0007-http-read-only-connector.md)、[ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)

## 背景

HTTP 只读连接器已有固定 host、路径模板、声明式 query、作用域、超时、响应上限与禁止重定向等边界，但手工把 OpenAPI 文档中的操作抄成 YAML 既容易出错，也容易出现“文档里有的操作被自动暴露给模型”的隐性扩大。需要一个显式白名单的导入路径：只注册管理员点名的操作，只读、只映射平台已经安全支持的子集，其余一律启动失败而不是静默忽略。

## 决策

### 1. 配置与显式白名单

在现有 `agentx.connectors.http` 下增加 `openapi` 列表：

```yaml
agentx:
  connectors:
    http:
      enabled: true
      openapi:
        - name: orders
          location: classpath:openapi/orders.json
          allowed-operation-ids: [getOrder]
          base-url: https://erp.internal.example.com   # 可选覆盖
          headers:
            X-Api-Key: "${ORDERS_API_KEY}"
          allowed-tenants: [tenant-a]
          allowed-roles: [finance]
```

- `location` 只接受 `classpath:` 或 `file:` 的 UTF-8 JSON 文档（最大 2 MiB），不远程抓取 spec，不支持 YAML 或 OpenAPI/Swagger 2.0。文档必须是 OpenAPI `3.0.x` 或 `3.1.x` 的 JSON object。
- `allowed-operation-ids` 必填且非空。每个 id 必须在文档的 `paths` 中唯一存在、对应的操作必须是 `get`、并且是合法工具名（`^[a-zA-Z][a-zA-Z0-9_-]{0,63}$`，与 `ToolDescriptor` 一致），否则启动失败。未列出的操作完全不会被注册，哪怕它们也是 GET。
- 注册后的工具名就是 `operationId`。导入工具与手写 `tools`、`write-tools`、其他导入工具按不区分大小写查重，冲突时启动失败。`allowed-tenants` 仍必须显式声明（与手写工具相同），其他 scope 列表为空表示不额外限制。

### 2. 只支持安全的只读子集

每个被允许的操作只接受：

- `path` 参数：必须 `required: true`，schema 的 `type` 是 `string`、`number`、`integer` 或 `boolean`；路径模板中的占位符集合必须与声明的 path 参数完全一致。
- `query` 参数：同样要求标量 type，可选 `required`；参数名直接作为上游 query 名和输入 schema 属性名。
- 参数级和文档内 `#/components/...` 的内部 `$ref`（解析参数和顶层 schema），以及路径级 `parameters` 被操作级 `parameters` 按 `(name, in)` 覆盖。

平台不解释或执行更复杂的 OpenAPI 语义，因此下列情况 fail-fast，而不是被静默丢弃或放宽校验：`header`/`cookie` 参数、`requestBody`、`content` 形式的参数、数组/对象/无 type/`type` 数组的 schema、外部或无法解析/循环的 `$ref`、不支持的 `style`（路径仅 `simple`、query 仅 `form`）、`allowReserved`、operation 或 path 级 `servers`、路径级 `$ref`、server URL variables。`security`/`components.securitySchemes` 不参与导入：header、共享 token、`credential-header` 委派、超时和 `max-response-bytes` 全部来自管理员配置。

生成结果直接复用现有的 `HttpReadOnlyToolConfig`：`inputSchema` 为 `{type: object, properties: <标量参数 schema>, required: [...]}`，`query` 为上游名到输入参数名（同名）的映射，description 取 `summary`/`description` 并在超过 2000 字符时截断，缺失时回退为 `OpenAPI operation <operationId>`。随后仍经过现有 `HttpReadOnlyTool` 的 schema、path、query、header 与 URI 校验；没有新增工具执行路径、没有新的 provider 端口，也没有放宽固定 host/GET/无重定向/响应大小边界。

### 3. base URL 与授权边界

- 工具 base URL 来自 `base-url` 覆盖，否则来自文档 `servers[0].url`。两者必须是具体的绝对 http(s) URL，不接受 userinfo、query、fragment 或 `{variable}` 模板；`HttpReadOnlyToolConfig` 继续执行同样的校验。不能由模型参数改变 host、path 模板、方法或 header。
- `allowed-tenants` 必填；`allowed-workspaces`/`agents`/`users`/`roles` 仅进一步收窄。导入不会自动采用 spec 的 security scheme，也不会放宽 v0.17 的 run 角色快照门；共享连接器 token 仍然不是用户级授权，上游资源级权限仍由宿主/业务系统负责。
- 导入只允许 GET；写操作仍需显式 `write-tools` 配置并走平台审批，v0.23 不改变审批与幂等路径。

### 4. 分层与实现

- `agentx-connector-http` 新增 `OpenApiReadOnlyImport`（不可变导入选项）与 `OpenApiReadOnlyToolImporter`（纯 JDK/Jackson，无 Spring）；它只产出已有 `HttpReadOnlyToolConfig`，不依赖核心以外的新模块。
- `agentx-server` 的 `HttpConnectorProperties.OpenApi` 绑定配置，`HttpConnectorConfiguration` 读取本地资源、解析 JSON、校验跨手写/导入工具的名字唯一性，并在读取 side 把导入结果与手写只读工具合并交给现有 `HttpReadOnlyToolProvider`。写工具 builder 不读取 spec；只有导入配置存在时也仍满足“至少配置一个工具”的启动校验。
- 没有新表、列、迁移、HTTP 路由或公共协议类型；schema 版本保持 5。

## 非目标与限制

- 不导入写操作、MCP、GraphQL、YAML、远程 spec URL、远程 `$ref`、OpenAPI callbacks/webhooks、文件上传、复杂 JSON Schema 组合/对象 query、header/cookie 参数、spec security schemes 或 operation-level servers。
- 不是完整的 OpenAPI 编译器：不解析响应 schema、`content`、示例、links、discriminator 或 `allOf/oneOf/anyOf`；只把明确的安全子集映射到现有 HTTP 只读连接器。
- 不增加 OpenAPI 管理 UI/动态加载 API；配置在启动时读取，修改需要重启。不进行真实业务系统在线验收，也不重新运行 PostgreSQL 实库验收（本机 Docker 引擎不可用；本次没有 JDBC/迁移改动）。

## 验证

- 新增 `OpenApiReadOnlyToolImporterTest`（7 个）：显式允许的 GET 才被导入，path/query 标量参数、路径级参数继承与操作级覆盖、内部 `$ref`、base URL、headers、scope/timeouts；非 GET/未知 id/空 allowlist 拒绝；header 参数、数组 schema、content、style、allowReserved、外部/循环 `$ref` 拒绝；path 必需性/占位符/重名、requestBody、operation servers 拒绝；版本/无 server/server variables/base-url 覆盖；无效工具名与缺少 tenant scope 拒绝。
- `HttpConnectorConfigurationTest` 从 7 个增至 9 个：从 classpath OpenAPI JSON 绑定并仅暴露指定 operationId、scope/role 生效且写工具列表保持为空；手写工具与导入 operationId 重名、空 allowlist、spec 中不存在的 operationId 均在启动配置阶段 fail-fast。
- 全量：**182 个测试，178 通过 / 0 failures / 0 errors / 4 skipped**；无数据库迁移，schema 版本保持 5。
