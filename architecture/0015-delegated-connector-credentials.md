# ADR 0015：按用户委派的连接器凭据

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0007](0007-http-read-only-connector.md)、[ADR 0013](0013-http-write-connectors-and-idempotency.md)

## 背景

v0.12 的 HTTP 连接器只支持配置中的静态 `headers`。这些 header 里的 token 是共享连接器身份，不是 run 所属用户的身份；把共享 token 当作用户授权，会让任何获准使用该工具的人都以同一个上游身份读取或写入数据。宿主要接入自己的 OAuth 令牌库时，也没有一个平台端口可以在“已认证的 run → 真实工具调用”之间解析当前用户的短时凭据。

本轮不实现 OAuth 授权码流程、令牌刷新/撤销/轮换、密钥管理 UI 或连接器级 RBAC。这一版解决的是平台与宿主之间的凭据边界：平台只负责在正确的主体上下文里取一次凭据，并安全地放进已经允许的 header。

## 决策

### 1. 核心端口，不把凭据放进模型参数或请求体

`agentx-core` 新增两个类型：

- `DelegatedCredential`：已校验的 header 值对象。只接受非空、无首尾空白、全部为可打印 ASCII（`0x20`–`0x7E`）、长度不超过 8192 的字符串；拒绝 CR/LF 和其他控制字符。它重写了 `toString()`，不输出值。将来其他连接器可以复用它。
- `DelegatedCredentialProvider`：函数式端口，`Optional<DelegatedCredential> credentialFor(ToolInvocationContext context, String toolName)`。`ToolInvocationContext` 只含服务端解析的 run/session/tenant/workspace/user/agent，不含模型参数；`toolName` 是配置/工具描述符中的平台定义名，不是模型参数。契约要求实现按完整上下文与工具名查找、线程安全、不串用凭据，没有凭据时返回空；不得回退到共享 token。

调用时只把 `invocation.context()` 与 `descriptor.name()` 交给 provider；模型参数、原始 `callId` 和 `idempotencyKey` 都不能用于查凭据。provider 每次调用都会被询问一次，平台不缓存、不持久化、不写日志、不放入任何公共事件或审批记录。`DelegatedCredential` 只在 `invoke` 的栈上短暂存在并直接写入请求 header。

### 2. 显式 `credential-header`，与共享静态 header 互斥

`HttpReadOnlyToolConfig` / `HttpWriteToolConfig` 新增可选的 `credentialHeader`（Spring 配置 `credential-header`）：

- 正常构造器保留，新增 15/18 参数构造器；旧调用方的 14/17 参数构造器继续可用，等价于不配置 `credential-header`。
- header 名必须通过既有 `HEADER_NAME` 校验，且不能是 `Host`、`Content-Type`、`Content-Length`、`Connection` 等禁止项；启动阶段校验，不等待第一次调用。
- 不能与静态 `headers` 中任何 header 重名（忽略大小写），写工具上也不能等于 `idempotency-header`。因此不会出现“同一个 header 既来自共享配置又来自用户”的歧义。
- 配置了 `credential-header` 但没有任何 `DelegatedCredentialProvider` Bean 时，`HttpConnectorConfiguration` 在启动阶段失败；不会把 `credential-header` 静默当成空 header 或退回静态 token。
- 非凭据 header 仍可由静态 `headers` 提供（例如 `X-Trace-Source`）。要发送用户凭据的 header 必须使用 `credential-header`，`headers` 中的 `Authorization` 仍是共享身份。

只读与写连接器都走同样的解析与校验；各自新增一个包含 provider 的构造器，旧构造器保留并在配置了 `credential-header` 时拒绝创建工具。

### 3. 失败关闭，不联系上游

在参数校验和 URI 构建之后、发送请求之前解析凭据：

- provider 缺失、`invocation.context()` 为空、provider 返回 `Optional.empty()` 或 provider 抛 `RuntimeException`：工具返回固定且安全的 `No delegated credential available`，不构造或发送 HTTP 请求，也不回退到任何静态 header。
- provider 异常只记录异常类名，不记录异常消息、堆栈、请求头、URL query 或模型参数；凭据值不出现在任何日志与错误文案中。
- `DelegatedCredential` 构造失败时同样按安全失败处理（在请求构建路径中被捕获）；如果 provider 直接返回不合法的值对象，说明宿主代码已绕过类型约束，按编程错误处理，不进入公共事件。
- 写工具仍在 `ToolApprovalGate` 返回 `APPROVED` 之后才进入 `invoke`，所以凭据也在审批通过后解析；被拒绝/过期/取消的写调用不会询问 provider，也不会联系上游。审批批准的是工具名和参数，不是某个具体凭据值；执行时若该用户已没有可用凭据，调用安全失败，由宿主重新发起。

### 4. Spring 接线

`HttpConnectorConfiguration` 的只读/写 provider Bean 方法增加
`ObjectProvider<DelegatedCredentialProvider>` 参数，通过 `getIfAvailable()` 注入宿主 Bean：

- 没有 provider Bean 且没有工具声明 `credential-header`：行为与 v0.12 完全一致。
- 有 provider Bean 但没有任何工具使用 `credential-header`：provider 不会被调用。
- 定义了多个 provider Bean：Spring 的 `getIfAvailable()` 抛 `NoUniqueBeanDefinitionException`，启动失败，而不是任选一个。

宿主 Bean 示例：

```java
@Bean
DelegatedCredentialProvider delegatedCredentials(MyTokenStore tokens) {
    return (context, toolName) -> tokens.findAccessToken(
            context.tenantId(), context.workspaceId(), context.externalUserId(), toolName)
        .map(token -> new DelegatedCredential("Bearer " + token));
}
```

部署配置示例（只读工具；写工具把 `tools` 换成 `write-tools` 并按其规则声明 method/body）：

```yaml
agentx:
  connectors:
    http:
      enabled: true
      tools:
        - name: lookup_customer
          description: "Read-only customer lookup"
          base-url: https://erp.internal.example.com
          path: /api/customers/{customerId}
          input-schema:
            type: object
            properties:
              customerId: {type: string}
            required: [customerId]
          credential-header: Authorization
          allowed-tenants: [tenant-a]
```

## 边界与非目标

- 这是宿主 SPI，不是 OAuth 客户端：平台不发起授权、不存取 refresh token、不刷新/撤销/轮换凭据、不缓存 token，也不做背景刷新。宿主 `MyTokenStore` 负责这些生命周期与用户绑定。
- provider 是宿主代码，平台无法强制它真的按用户隔离；只能保证传入的是服务端主体上下文与平台工具名、每次调用解析一次、失败不回退、值不进入公共面。provider 必须线程安全，避免用静态字段保存“最近一次用户”。
- 凭据只能写入配置声明的单个 header；模型不能选择 header 名、值、host、method 或 URL。一次工具调用只发送一个凭据 header。
- 这仍不是连接器级 RBAC：`allowed-tenants/workspaces/agents/users` 过滤之外没有按角色/权限的细粒度工具授权；也没有密钥管理或轮换。
- 平台不验证上游是否按凭据做了资源级授权；宿主仍须保证上游接口使用该凭据并按业务资源鉴权，不能把“拿到了某用户 token”当作越权访问其他资源的许可。
- 审批仍由 run owner 决定，不是四眼审批；本轮不扩展审批角色。

## 验证

- `DelegatedCredentialTest`（3 个）：合法值、空/空白/CRLF/非 ASCII/超长/首尾空白拒绝、`toString()` 脱敏、`none()` 不发明凭据。
- `HttpDelegatedCredentialTest`（6 个）：按上下文逐次解析并发送不同用户凭据、静态 header 保留、缺凭据/provider 异常/无 context 不联系上游且错误文案不泄露 provider 异常消息、非法参数不触发凭据解析、`credential-header` 校验及与静态/幂等 header 冲突拒绝、写工具同时发送委派凭据/静态 header/审批幂等键、无凭据写调用不联系上游。
- `HttpConnectorConfigurationTest`（新增 2 个，共 6 个）：`credential-header` 绑定到只读/写配置；缺 provider Bean 启动失败；注入 provider 后作用域过滤不变。
- `HttpDelegatedCredentialEndToEndTest`（1 个）：脚本模型 → AgentScope → `HttpReadOnlyToolProvider` → 真实 loopback HTTP；provider 收到的 `ToolInvocationContext` 等于服务端解析的 run/session/tenant/workspace/user/agent，上游收到 `Bearer alice-delegated`，run 成功；持久化公共事件不含凭据值或工具原始响应正文。
