# ADR 0013：HTTP 写连接器与平台写幂等键

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0007](0007-http-read-only-connector.md)、[ADR 0011](0011-write-tool-approvals.md)

## 背景

v0.11 已有 `WriteTool` / `WriteToolProvider` 和强制审批门禁，但内置 HTTP 连接器只有 GET，宿主每接一个写接口都要手写 Java 类。同时 `WriteTool.invoke` 只收到模型参数和调用上下文，宿主难以拿到一个稳定的平台级幂等键来透传给上游。

## 决策

### 1. 独立的写配置与工具类型，不给 GET 加 method 开关

新增 `HttpWriteToolConfig`、`HttpWriteTool`（实现 `WriteTool`）和 `HttpWriteToolProvider`（实现 `WriteToolProvider`），与只读的 `HttpReadOnlyTool*` 完全并列：

- `method` 仅允许 `POST`、`PUT`、`PATCH`、`DELETE`；模型永远看不到、也不能修改方法。
- `baseUri` 限制为无凭据/无 query/无 fragment 的绝对 `http(s)` URI；`pathTemplate` 为 `/` 开头的相对路径，禁止 `.`/`..` 段、反斜杠、`?`/`#`。
- 路径 `{name}` 只能引用 `inputSchema` 中声明的**必填标量**属性，值拒绝空串、`.`、`..`、`/`、`\` 和控制字符并做 UTF-8 百分号编码；`query` 映射同样只引用已声明标量属性并做组件编码。
- **显式 `body` 映射**：`bodyParameters` 把“上游 JSON 字段名 → 已声明输入属性名”一一对应。只有映射中声明的字段会进入请求体 JSON；即使某个参数在 `inputSchema` 中声明但只用于 query/path，也不会混进 body。`POST/PUT/PATCH` 要求 `bodyParameters` 非空；`DELETE` 必须无 `bodyParameters`（发送 `noBody`）。
- 请求体上限 256 KiB，超限不发请求；响应大小上限、连接/请求超时、禁止重定向（`HttpClient.Redirect.NEVER`）、禁止静态 `Content-Type`/`Host` 等不安全 header 与只读连接器一致。
- `idempotencyHeader`（默认 `"Idempotency-Key"`）不能与静态 `headers` 重名（忽略大小写），且校验 header 名合法性；`headers` 中的凭据通过 `${ENV_VAR}` 注入，`toString()` 不输出 headers，日志与异常不回显 URL query、参数或上游正文。
- 所有校验（包括 body 映射和 header 冲突）前移到 `HttpWriteToolConfig` 紧凑构造器，Spring 启动绑定阶段即失败；写工具与只读工具名（忽略大小写）重复时启动失败。

### 2. 以审批 ID 作为平台幂等键

不新增数据库列、不需要 V5 迁移：

- `ToolInvocation` 增加可选第 5 个字段 `idempotencyKey`（保留原 4 参数构造器与新增 `withIdempotencyKey`）。
- `AgentScopeRuntime.invokeWrite` 在 `ToolApprovalGate` 返回 `APPROVED` 后，用 `approval.approvalId()`（形如 `apr_` + 32 位十六进制）作为 `idempotencyKey` 构造批准后的 `ToolInvocation` 再调用 `WriteTool.invoke`。这使任何宿主 Java `WriteTool` 都能拿到与持久审批记录绑定的稳定幂等键。
- `HttpWriteTool` 将该键放入配置的 `idempotencyHeader`：若键不符合 `[A-Za-z0-9._:-]{1,128}`（例如非审批路径直接调用工具、键为空或含模型控制的特殊字符），退回计算 `"axw-" + sha256(runId|toolName|callId)`，保证 header 值严格无注入风险且同一 run 的同一 toolCall 可重现。
- 上游收到的是稳定的 `Idempotency-Key`（如 `Idempotency-Key: apr_...`），上游业务系统据此做唯一约束或去重表实现幂等。

### 3. 与既有授权和审批规则组合

- `HttpWriteToolProvider` 与只读 provider 一样按 `RuntimeRequest` 的 tenant/workspace/agent/user 精确匹配，`allowed-tenants` 强制非空。
- `HttpConnectorConfiguration` 增加 `WriteToolProvider httpWriteToolProvider` Bean。`agentx.connectors.http.enabled=true` 时只配置 `write-tools` 也可启动（只读 provider 返回空），但两者全空仍启动失败。`agentx.runtime=echo` 下仍不会使用任何工具。
- HTTP 写工具仍只是 `WriteTool` 端口实现：必须经过平台 `ToolApprovalGate` 返回 `APPROVED` 才会被调用；幂等键只能帮助上游去重，**不替代上游资源级权限校验，也不保证跨系统 exactly-once**。

### 4. 配置示例

```yaml
agentx:
  connectors:
    http:
      enabled: true
      write-tools:
        - name: create_order_note
          description: "Create an order note. Requires confirmation."
          method: POST
          base-url: https://erp.internal.example.com
          path: /api/orders/{orderId}/notes
          input-schema:
            type: object
            properties:
              orderId: {type: string}
              text: {type: string}
            required: [orderId, text]
          body:
            note_text: text
          headers:
            Authorization: "Bearer ${ORDERS_API_TOKEN}"
          idempotency-header: Idempotency-Key
          allowed-tenants: [tenant-a]
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

## 验证

- `HttpWriteToolTest`（7 个）+ `HttpReadOnlyToolTest`（9 个既有测试无改动全过）：精确路径/query/body/header/幂等头验证、未映射 schema 字段不进入 body、路径穿越和未知参数发请求前拒绝、302 不跟随、500 正文不外泄、线程中断取消底层 HTTP 交换、非审批路径 fallback 幂等键防 CRLF 注入且确定重现、不安全配置拒绝与 `toString()` 脱敏、provider 作用域过滤。
- `HttpConnectorConfigurationTest`（新增 2 个，共 4 个）：YAML/properties 绑定 `write-tools`、只配写工具可启动、GET method/缺 `allowed-tenants`/读写跨表重名启动失败。
- `HttpWriteEndToEndTest`（1 个，跨模块端到端）：脚本模型请求写工具 → 未批准时上游 0 调用 → `decide(approve)` 后真实 loopback HTTP POST 恰好 1 次、`Idempotency-Key` 等于 `approvalId`、审批落 `EXECUTED`、run `SUCCEEDED`，公共事件含 `approval.requested`/`approval.decided`/`tool.call.*` 但不含参数或上游响应正文。
