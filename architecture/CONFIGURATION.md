# AgentX Platform 配置与运维参考（v0.303）

本文档收录自根目录 `README.md` 拆出的详细部署配置与运维说明。快速开始与当前能力概览见 [README](../README.md)，完整接口语义见 [API.md](API.md)，版本变更历史见 [CHANGELOG.md](../CHANGELOG.md)。

## 目录

1. [真实模型与多模型路由](#1-真实模型与多模型路由)
2. [会话历史与单 Run 预算](#2-会话历史与单-run-预算)
3. [运行限流、token 配额与成本配额](#3-运行限流token-配额与成本配额)
4. [模型成本估算与对账](#4-模型成本估算与对账)
5. [管理运维指标、Prometheus 与告警](#5-管理运维指标prometheus-与告警)
6. [只读工具与 HTTP/OpenAPI 连接器](#6-只读工具与-httpopenapi-连接器)
7. [HTTP/OpenAPI 写连接器](#7-httpopenapi-写连接器)
8. [受控 MCP 服务器](#8-受控-mcp-服务器)
9. [按用户委派凭据与 OAuth](#9-按用户委派凭据与-oauth)
10. [角色目录、连接器角色门与访问策略](#10-角色目录连接器角色门与访问策略)
11. [工具调用审计与 SIEM 投递](#11-工具调用审计与-siem-投递)
12. [写工具审批、多人门槛、批量决策与 durable 原型](#12-写工具审批多人门槛批量决策与-durable-原型)
13. [签名密钥与 admin key 轮换](#13-签名密钥与-admin-key-轮换)
14. [浏览器 CORS 与嵌入 SDK / Web Component / iframe](#14-浏览器-cors-与嵌入-sdk--web-component--iframe)
15. [管理控制台（多账号、角色与持久会话）](#15-管理控制台多账号角色与持久会话)
16. [数据库迁移与 PostgreSQL 备份/恢复演练](#16-数据库迁移与-postgresql-备份恢复演练)
17. [企业知识库、Embedding / Rerank 与异步摄取](#17-企业知识库embedding--rerank-与异步摄取)
18. [生产部署：容器、双实例与反向代理](#18-生产部署容器双实例与反向代理)
19. [控制台 OIDC/SSO 登录与运维概览](#19-控制台-oidcsso-登录与运维概览)
20. [PostgreSQL LISTEN/NOTIFY SSE 唤醒与嵌入严格 CSP](#20-postgresql-listennotify-sse-唤醒与嵌入严格-csp)

---

## 1. 真实模型与多模型路由

默认 `agentx.runtime=echo`（仅回显，不产生模型费用）。启用 AgentScope Java 2.0.5 ReAct 运行时需设置 `agentx.runtime=agentscope`：

```powershell
$env:AGENTX_RUNTIME = "agentscope"
$env:DASHSCOPE_API_KEY = "<your-dashscope-api-key>"
$env:AGENTX_AGENTSCOPE_MODEL = "qwen-plus"
$env:AGENTX_AGENTSCOPE_SYSTEM_PROMPT = "You are a helpful enterprise assistant. Be concise and accurate."
$env:AGENTX_AGENTSCOPE_MAX_ITERS = "4"
$env:AGENTX_AGENTSCOPE_MAX_RETRIES = "1"
```

v0.300+ 支持服务端多模型注册表（支持 `provider=dashscope` 与 `provider=openai-compatible`）：

```yaml
agentx:
  agents:
    model-refs: default,fast,gateway
    models:
      default:
        display-name: Default model
        description: General purpose model
        provider: dashscope
        model: qwen-plus
        api-key-env: DASHSCOPE_API_KEY
        max-iters: 4
        max-retries: 1
      fast:
        display-name: Fast model
        description: Low latency model
        provider: dashscope
        model: qwen-turbo
        api-key-env: FAST_MODEL_API_KEY
        max-iters: 2
        max-retries: 1
      gateway:
        display-name: OpenAI compatible gateway
        description: OpenAI, vLLM or Ollama compatible endpoint
        provider: openai-compatible
        model: gpt-4o-mini
        base-url: https://api.example.com/v1
        api-key-env: OPENAI_COMPAT_API_KEY
        max-iters: 4
        max-retries: 1
```

- `openai-compatible` 适配器禁用 HTTP 重定向、限制响应体大小（2 MiB）并屏蔽上游错误正文；`base-url` 必填且仅服务端持有。

- `model-refs` 与 `models` 启动时双向校验：缺引用、多出未声明引用、缺 API Key 或未知 provider 均 fail-fast。
- 未在 `models` 中显式声明 `default` 时沿用 `agentx.agentscope.*` 旧配置兼容。
- 托管 Run 按入队时固定的 `modelRef` 真实路由；未托管 Run 使用 `default`；缺失引用直接失败不回退。`model.usage` / `model.cost` 记录实际命中模型名。端点与 Key 绝不下发浏览器。详见 [ADR 0005](0005-agentscope-runtime-adapter.md)、[ADR 0301](0301-multi-model-routing.md)。

## 2. 会话历史与单 Run 预算

- `AGENTX_HISTORY_MAX_RUNS`（默认 `10`）、`AGENTX_HISTORY_MAX_CHARS`（默认 `32000`）：仅取同一 session、当前 run 创建前已成功的 run 的用户输入和助手最终回复；按字符预算从最新轮向前连续选取，不含工具参数/结果/思考块。设为 `0` 可关闭。详见 [ADR 0008](0008-controlled-conversation-history.md)。
- `AGENTX_RUN_MAX_TOTAL_TOKENS`（默认 `0` 不限）：每次 `model.usage` 写入后检查当前 run 累计 `totalTokens`，超限以 `Run token budget exceeded` 失败（保留用量事件与部分回复）。
- `AGENTX_RUN_TIMEOUT_MS`（默认 `300000`）、`AGENTX_RUN_CANCEL_CHECK_INTERVAL_MS`（默认 `250`）。

## 3. 运行限流、token 配额与成本配额

按服务端解析主体（`tenant/workspace/agent/externalUserId`）的 epoch 对齐固定窗口在数据库跨实例原子累计，默认均为 `0`（关闭）：

```yaml
agentx:
  limits:
    run-starts:
      max: 20
      window-seconds: 60
    tokens:
      max: 100000
      window-hours: 24
    cost:
      max: 1.50
      window-hours: 24
    overrides:
      - tenant-id: tenant-a
        max-run-starts: 5
        max-tokens: 10000
      - tenant-id: tenant-a
        external-user-id: alice
        max-tokens: 500
```

- 对应环境变量：`AGENTX_LIMITS_RUN_STARTS_MAX`、`AGENTX_LIMITS_RUN_STARTS_WINDOW_SECONDS`、`AGENTX_LIMITS_TOKENS_MAX`、`AGENTX_LIMITS_TOKENS_WINDOW_HOURS`、`AGENTX_LIMITS_COST_MAX`、`AGENTX_LIMITS_COST_WINDOW_HOURS`。
- `overrides[]` 只覆盖上限不覆盖窗口（`null` 继承、`0` 关闭），约束维度 AND 匹配，维度最多者优先。
- 起始检查 `>= max` 返回 `429 too_many_requests`；每次 `model.usage`/`model.cost` 写入后严格 `> max` 时当前 run 以固定错误失败。并发 run 之间不做预留，属事后控制。
- 当前主体可通过 `GET /v1/limits/current` 查询用量（不消耗额度）；管理员只读配置查询为 `GET /v1/admin/limits`。

## 4. 模型成本估算与对账

```yaml
agentx:
  cost:
    currency: USD
    models:
      qwen-plus:
        input-per-million-tokens: 0.8
        output-per-million-tokens: 2.0
```

- 仅按 `inputTokens` / `outputTokens` 计算并写入 `model.cost` 事件（12 位小数 `HALF_UP`），未配置价格的模型不产生事件。详见 [ADR 0036](0036-model-cost-estimation.md)。
- 管理员汇总查询：`GET /v1/admin/costs/summary?from=<ISO>&to=<ISO>`（窗口最长 31 天，上限 100,000 条）。
- 离线/在线 CSV 对账：`scripts/reconcile-model-costs.ps1 -BaseUrl <https://...> -From <ISO> -To <ISO> -InvoiceCsv <path>`（或 `-SummaryFile`；`modelName,currency,totalCost` 表头，默认容差 `0.000001`）。

## 5. 管理运维指标、Prometheus 与告警

全部 `/v1/admin/**` 仅接受 `X-AgentX-Admin-Key`，不开放浏览器 CORS：

- `GET /v1/admin/metrics`：即时聚合快照（run/审批/工具事件/会话/配额累计/OAuth 计数）。
- `GET /v1/admin/metrics/prometheus`：Prometheus text 0.0.4 即时抓取（含 `agentx_app_info`、`uptime`、JVM heap/threads/classes/GC 及业务 gauge/counter）。
- `GET /v1/admin/health`、`GET /v1/admin/health/database`、`GET /v1/admin/info`。
- `GET /v1/admin/metrics/alerts`：拉取式阈值评估（`agentx.alerts.failed-runs-threshold` / `failed-tool-events-threshold` / `pending-approvals-threshold`，严格 `value > threshold`）。
- 可选告警 webhook：`agentx.alerts.webhook.enabled=true` + 固定 `url` / 可选 `bearer-token` / `request-timeout-ms`（100..60000）；支持手动 `POST /v1/admin/metrics/alerts/deliver` 或定时 `schedule.enabled=true`（`interval-ms` 1000..86400000，无去重/历史/持久队列）。
- 运维配置与运行态只读端点：`GET /v1/admin/metrics/alerts/config`、`/runtime`、`/v1/admin/audit/siem`、`/schedule`、`/runtime`、`/v1/admin/connectors/mcp/status`、`/tools`、`/schedule`、`/v1/admin/connectors/http/catalog`、`/v1/admin/oauth/configuration`、`/token-cache`、`/user-connections/summary`、`/v1/admin/embed-keys`、`/v1/admin/admin-keys`、`/v1/admin/roles`。

## 6. 只读工具与 HTTP/OpenAPI 连接器

宿主可通过 `ReadOnlyToolProvider` Bean 提供自定义 `ReadOnlyTool`（参见 [ADR 0006](0006-read-only-tools.md)），也可启用配置驱动的 HTTP GET 连接器：

```yaml
agentx:
  connectors:
    http:
      enabled: ${AGENTX_HTTP_CONNECTOR_ENABLED:false}
      tools:
        - name: lookup_customer
          description: "Read-only customer lookup. Returns JSON."
          base-url: https://erp.internal.example.com
          path: /api/customers/{customerId}
          input-schema:
            type: object
            properties:
              customerId: {type: string}
              status: {type: string}
            required: [customerId]
          query:
            status: status
          headers:
            Authorization: "Bearer ${ORDERS_API_TOKEN}"
          allowed-tenants: [tenant-a]
          allowed-workspaces: [workspace-1]
          allowed-agents: [agent-1]
          allowed-users: [alice]
          allowed-roles: [finance]
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
      openapi:
        - name: orders
          location: classpath:openapi/orders.json
          allowed-operation-ids: [getOrder]
          base-url: https://erp.internal.example.com
          headers:
            X-Api-Key: "${ORDERS_API_KEY}"
          allowed-tenants: [tenant-a]
          allowed-roles: [finance]
```

- `allowed-tenants` 必填，禁止通配/全局可见性、禁止跟随重定向、禁止向模型回传上游错误正文。
- OpenAPI 仅读本地 `classpath:`/`file:` 的 OpenAPI 3.0/3.1 JSON，仅导入显式 `allowed-operation-ids` 的 `GET` 标量 path/query 参数，忽略 spec security schemes，拒绝外部/循环 `$ref` 与 operation 级 `servers`。详见 [ADR 0007](0007-http-read-only-connector.md)、[ADR 0025](0025-openapi-readonly-import.md)。

## 7. HTTP/OpenAPI 写连接器

写工具与只读工具配置完全分离，执行前强制经过审批门禁，批准后以 `approvalId` 透传幂等请求头：

```yaml
agentx:
  connectors:
    http:
      enabled: ${AGENTX_HTTP_CONNECTOR_ENABLED:true}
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
      openapi-write:
        - name: orders-write
          location: classpath:openapi/orders-write.json
          allowed-operation-ids: [createOrderNote, deleteOrderNote]
          headers:
            X-Api-Key: "${ORDERS_API_KEY}"
          idempotency-header: X-Idempotency-Key
          allowed-tenants: [tenant-a]
          allowed-roles: [finance]
```

- `openapi-write` 仅导入显式 `POST`/`PUT`/`PATCH`/`DELETE` 操作；`POST`/`PUT`/`PATCH` 只支持顶层标量 `application/json` 对象体，`DELETE` 禁止 requestBody。详见 [ADR 0013](0013-http-write-connectors-and-idempotency.md)、[ADR 0026](0026-openapi-write-import.md)。

## 8. 受控 MCP 服务器

```yaml
agentx:
  connectors:
    mcp:
      enabled: true
      refresh:
        enabled: false
        interval-ms: 60000
      servers:
        - name: crm
          url: https://mcp.internal.example.com/mcp
          headers:
            Authorization: "Bearer ${CRM_MCP_TOKEN}"
          allowed-tools: [lookup_customer, create_note]
          read-only-tools: [lookup_customer]
          allowed-tenants: [tenant-a]
          allowed-roles: [sales]
          credential-header: Authorization
          connect-timeout-ms: 3000
          request-timeout-ms: 5000
          max-response-bytes: 65536
```

- 仅支持 Streamable HTTP JSON-RPC 2.0，仅注册 `allowed-tools` 白名单；只有 `read-only-tools` 注册为只读工具，其余一律按写工具处理（忽略服务器 `annotations.readOnlyHint`）。
- 写工具 `approvalId` 透传至 `params._meta["agentx/idempotencyKey"]`。
- 支持手动刷新 `POST /v1/admin/connectors/mcp/refresh` 与可选定时刷新，失败保留旧快照；不支持 `tools/list_changed` 推送或 stdio。详见 [ADR 0027](0027-mcp-client.md)、[ADR 0029](0029-mcp-delegated-credentials.md)、[ADR 0087](0087-mcp-explicit-refresh.md)、[ADR 0088](0088-mcp-scheduled-refresh.md)。

## 9. 按用户委派凭据与 OAuth

- **宿主委派凭据**：在 HTTP/MCP 工具配置 `credential-header` 并注册 `DelegatedCredentialProvider` Bean；每次调用按 `ToolInvocationContext` 解析一次，缺失/为空/异常时返回固定 `No delegated credential available`，不联系上游且不回退静态 header。详见 [ADR 0015](0015-delegated-connector-credentials.md)。
- **OAuth client-credentials（连接器共享身份）**：

```yaml
agentx:
  oauth:
    enabled: true
    clients:
      - name: crm
        token-uri: https://crm.example.com/oauth/token
        revocation-uri: https://crm.example.com/oauth/revoke
        client-id: ${CRM_CLIENT_ID}
        client-secret: ${CRM_CLIENT_SECRET}
        scopes: [crm.read, crm.write]
        allowed-tools: [lookup_customer, create_note]
        expiry-skew-seconds: 30
        request-timeout-ms: 5000
```

  Token 响应 64 KiB 有界流式读取、内存缓存，管理员撤销 `POST /v1/oauth/clients/{name}/revoke`。详见 [ADR 0034](0034-oauth-client-credentials-connector-credentials.md)。

- **OAuth 授权码 + PKCE(S256)（按用户独立连接，schema V8）**：

```yaml
agentx:
  oauth:
    authorization-code:
      enabled: true
      encryption-key: ${AGENTX_OAUTH_ENCRYPTION_KEY}   # >= 32 UTF-8 bytes
      providers:
        - name: crm-user
          authorization-uri: https://crm.example.com/oauth/authorize
          token-uri: https://crm.example.com/oauth/token
          revocation-uri: https://crm.example.com/oauth/revoke
          client-id: ${CRM_OAUTH_CLIENT_ID}
          client-secret: ${CRM_OAUTH_CLIENT_SECRET}
          redirect-uri: https://host.example.com/oauth/callback
          scopes: [crm.read]
          allowed-tools: [lookup_customer]
          expiry-skew-seconds: 30
          request-timeout-ms: 5000
```

  Host-mediated 流程：`/v1/oauth/user-connections/{provider}/{authorize,complete,revoke}` 与 `GET /v1/oauth/user-connections`；token 使用 AES-256-GCM 加密存库。两种 OAuth 模式的 `allowed-tools` 不得重叠。详见 [ADR 0038](0038-user-oauth-authorization-code.md)。

## 10. 角色目录、连接器角色门与访问策略

- **角色目录**：`agentx.security.allowed-roles`（最多 64 个唯一角色，空=不限制）。非空时同时校验新签发 embed token、静态 HTTP/OpenAPI/MCP `allowed-roles`、静态与动态访问策略规则 `roles` 及控制台审批人配置（须含 `approver`）。只读查询：`GET /v1/admin/roles`。详见 [ADR 0058](0058-embed-token-role-catalog.md)。
- **连接器角色门**：run 创建时快照 token 角色至 `agentx_run.roles_json`（V5），与工具 `allowed-roles` 取交集。详见 [ADR 0019](0019-connector-role-gating-and-run-role-snapshot.md)。
- **分层访问策略**（静态基线 + V17 按 tenant/workspace 版本化动态策略，`deny` 优先，静态 `DENY` 永不突破，动态读取异常 fail-closed）：

```yaml
agentx:
  connectors:
    access-policy:
      default-effect: allow
      rules:
        - tool: create_refund
          access: write
          effect: deny
          tenants: [tenant-a]
          workspaces: [workspace-1]
          agents: [agent-1]
          users: [alice]
          roles: [finance]
```

  策略在 `toolsFor` 与每次 `invoke` 前检查，拒绝返回固定 `Tool access denied by policy`。静态快照与模拟为 `GET /v1/connectors/access-policy`、`POST /v1/connectors/access-policy/simulate`；控制台版本化管理见 `/console/api/connector-access-policy`。详见 [ADR 0033](0033-connector-access-policy.md)、[ADR 0303](0303-policy-versioning-and-agent-lifecycle.md)。

## 11. 工具调用审计与 SIEM 投递

- 角色 `auditor` 访问 `/v1/audit/tool-calls`（keyset 游标 `X-AgentX-Audit-Next-Cursor`）、`/export`（`csv`/`jsonl`，CSV 中和公式注入）与 `/summary`（窗口 ≤ 31 天）。仅返回 7 个生命周期元数据字段。
- admin-key 全局审计：`/v1/admin/audit/tool-calls`、`/summary`、`/export`、`/timeline`（UTC hour/day 桶）。
- 可选 SIEM webhook（`POST /v1/audit/tool-calls/deliver` 手动推送，或 V9 租约游标自动调度，至少一次投递）：

```yaml
agentx:
  audit:
    siem:
      enabled: true
      url: https://siem.example.com/audit-hook
      bearer-token: ${SIEM_BEARER_TOKEN}
      request-timeout-ms: 5000
      max-rows: 1000
      schedule:
        enabled: false
        tenant-id: tenant-a
        workspace-id: workspace-1
        agent-id: agent-1
        interval-ms: 60000
```

  运维查询/重放：`GET /v1/admin/audit/siem`、`POST /v1/admin/audit/siem/replay`（无活跃租约时清空游标）。详见 [ADR 0020](0020-tool-call-audit-api.md)、[ADR 0022](0022-audit-query-filters-and-cursor.md)、[ADR 0023](0023-audit-metadata-export.md)、[ADR 0030](0030-tool-call-audit-summary.md)。

## 12. 写工具审批、多人门槛、批量决策与 durable 原型

- 默认配置：`AGENTX_APPROVAL_TTL_MS=120000`、`AGENTX_APPROVAL_POLL_INTERVAL_MS=100`、`AGENTX_APPROVAL_REQUIRE_INDEPENDENT_APPROVER=false`、`AGENTX_APPROVAL_REQUIRED_APPROVALS=1`（1..10）、`AGENTX_APPROVAL_RETENTION_ENABLED=true`、`AGENTX_APPROVAL_RETENTION_MS=86400000`、`AGENTX_APPROVAL_RETENTION_CHECK_INTERVAL_MS=60000`。
- `POST /v1/runs/{runId}/approvals/{approvalId}/{approve,reject}` 支持可选 `{"reason":"..."}`（≤500 字符，V12）；`GET .../votes` 查询投票历史（V10）；`GET /v1/approvals/pending` 提供跨 run 待办队列（keyset 游标 `X-AgentX-Approval-Next-Cursor`）。
- `POST /v1/approvals/batch-decide` 支持 1–50 项非原子逐项决定，不放宽四眼/quorum。
- **写执行台账与核销（V14，默认生效）**：`GET /v1/approvals/executions`（`approver`/`auditor`）、`POST /v1/approvals/executions/{executionId}/resolve`（仅 `approver`，核销 `UNKNOWN_OUTCOME`，绝不重调写工具）。
- **跨重启审批恢复原型（V15，默认关闭）**：`agentx.approval.durable-resume=false`；开启后启用 `ApprovalExpiryWorker`（`agentx.approval.expiry-check-interval-ms`，默认 `5000`，最小 `50`）定期按条件 UPDATE 过期超期 `PENDING` 审批并清理终态 Run 遗留的 `WAITING_APPROVAL` checkpoint。详见 [ADR 0011](0011-write-tool-approvals.md)、[ADR 0014](0014-approval-events-and-argument-retention.md)、[ADR 0017](0017-independent-approver-role-and-four-eyes.md)、[ADR 0028](0028-batch-approval-decisions.md)、[ADR 0031](0031-approval-wait-worker-slot-release.md)、[ADR 0055](0055-multi-approver-quorum.md)、[ADR 0300](0300-durable-approval-resume.md)。

## 13. 签名密钥与 admin key 轮换

- **embed token 签名密钥**：`agentx.security.signing-secret` + `signing-key-id`（默认 `k1`）唯一签发；旧密钥放入 `verification-keys` 仅用于验证。详见 [ADR 0016](0016-embed-token-signing-key-rotation.md)。
- **admin key 轮换**：`AGENTX_ADMIN_KEY` 为当前 key，`AGENTX_ADMIN_VERIFICATION_KEYS`（逗号分隔，每项 ≥24 字符且不重复）为旧验证 key。

## 14. 浏览器 CORS 与嵌入 SDK / Web Component / iframe

- **CORS**：`agentx.cors.allowed-origins`（或 `AGENTX_CORS_ALLOWED_ORIGINS`），精确 http(s) origin，默认关闭、禁止通配符、不开放 `X-AgentX-Admin-Key`，仅暴露分页游标头。详见 [ADR 0021](0021-cors-allowlist.md)。
- **SDK 与组件**：零运行时依赖的 `embed-sdk/agentx-embed.mjs`、`<agentx-chat>` Web Component（`theme="light|dark|auto"`、`session-id`、IME/Escape 保护、基础 AX 语义）、`embed-sdk/agentx-frame.html` + `attachAgentXFrame` host helper（fragment 读取后即清除、`frameOrigin` 校验、`maxHeight`）。详见 [embed-sdk/README.md](../embed-sdk/README.md)。

## 15. 管理控制台（多账号、角色与持久会话）

默认 `agentx.console.enabled=false`。支持旧单管理员环境变量（缺省角色 `platform_admin`）或多账号列表 `agentx.console.admins[]`（角色：`platform_admin`、`workspace_admin`、`auditor`、`approver`）；独立审批人配置在 `agentx.console.approvers[]`。

- 会话存储于 V16 `agentx_console_session`（`session_id` 存 Cookie 随机值的 `sha256:<hex>` 摘要），支持多实例共享与注销全局失效。
- 会话 TTL：`AGENTX_CONSOLE_SESSION_TTL_MINUTES`（默认 30，1–480）；调试/审批人 token TTL：`AGENTX_CONSOLE_DEBUG_TOKEN_TTL_SECONDS` / `AGENTX_CONSOLE_APPROVER_TOKEN_TTL_SECONDS`（默认 900，30–3600）。
- Cookie 属性：`HttpOnly`、`SameSite=Strict`、`Path=/console`，HTTPS 或 `AGENTX_CONSOLE_COOKIE_SECURE=true` 时 `Secure`；写请求校验 `X-AgentX-CSRF-Token` 与同源 `Origin`。
- 管理操作审计写入 V16 `agentx_console_admin_audit`（不存口令、Cookie、CSRF、API Key、提示词或正文）。
- 登录失败限流由 V21 `agentx_console_login_rate_limit` 跨实例共享：默认 5 次/5 分钟固定窗口，第 6 次 `429`；`bucket_key` 为登录类型 + 归一化用户名的 SHA-256，成功登录清除本桶，过期桶单批有界清理（≤50）。可用 OIDC 与企业 SSO 登录见第 19 节。
- 验收开关 `agentx.runtime=contract` 与 `agentx.console.acceptance.enabled=true` 仅供本地浏览器验收。详见 [agentx-console/README.md](../agentx-console/README.md)、[ADR 0299](0299-agent-configuration-and-console.md)、[ADR 0302](0302-console-rbac-sessions-audit.md)。

## 16. 数据库迁移与 PostgreSQL 备份/恢复演练

- 启动由 `JdbcSchemaMigrator` 自动执行向前迁移（当前 schema **V24**），V11 `agentx_schema_migration_history` 校验规范化（LF）SHA-256，不匹配拒绝启动；无 down migration。V23 新增 `agentx_oidc_auth_state`（共享 OIDC 一次性事务），V24 为 `agentx_knowledge_chunk_index` 追加 `search_tokens` 并支持可选 `pgvector` 表。详见 [ADR 0010](0010-versioned-schema-migrations.md)、[ADR 0056](0056-migration-checksum-history.md)、[ADR 0306](0306-stateless-oidc-and-pgvector-hybrid-search.md)。
- 备份/恢复演练脚本（一次性 PostgreSQL 16 容器执行 `pg_dump -Fc` → `pg_restore`；从 `pg_tables` 动态发现全部 `public.agentx_*` 表，核对源/恢复库表集合、schema 版本与每表行数，并断言覆盖 V1–V24 必需的 **29** 张核心表，含 `agentx_oidc_auth_state`）。`agentx_knowledge_chunk_pgvector` 只在 `agentx.knowledge.index.mode=pgvector` 时存在，属于可选表：发现查询会一并列出它，存在时其行数同样与恢复库核对，`jdbc` 模式下不存在不视为缺失。

```powershell
./scripts/verify-postgres-backup-restore.ps1
```

## 17. 企业知识库、Embedding / Rerank 与异步摄取

默认 `agentx.knowledge.enabled=false`。开启后启用 V18–V20 知识库、文档解析、父子分块、混合检索索引、Agent 绑定与控制台治理接口：

```yaml
agentx:
  knowledge:
    enabled: true
    embedding:
      provider: contract        # 生产使用 openai-compatible
      model: contract-embedding
      base-url: https://api.example.com/v1
      api-key-env: EMBEDDING_API_KEY
      dimensions: 128
      timeout-ms: 30000
    rerank:
      enabled: false
      provider: contract        # 可选 openai-compatible
      model: contract-rerank
      base-url: https://api.example.com/v1
      api-key-env: RERANK_API_KEY
      timeout-ms: 30000
    ingestion:
      enabled: true
      batch-size: 4
      poll-interval-ms: 500
      lease-ttl-ms: 60000
      max-file-bytes: 10485760
      max-pages: 500
      max-lines: 100000
      max-chunks: 2000
      max-zip-ratio-percent: 100
      max-zip-uncompressed-bytes: 104857600
      max-text-chars: 5000000
    index:
      mode: jdbc              # 默认；可选 pgvector（仅 PostgreSQL + vector 扩展）
      dimensions: 128         # pgvector 模式必填，且必须等于 Embedding 客户端维度
      hnsw-m: 16              # 2..100
      hnsw-ef-construction: 64 # 4..1000
      ef-search: 100          # 1..1000
      iterative-scan: true    # pgvector >= 0.8 时启用 relaxed_order 迭代扫描
      max-scan-tuples: 20000  # 正整数
      exact-fallback: true
```

- 远程 Embedding / Rerank 客户端禁止 HTTP 重定向、限制响应体大小（8 MiB）且屏蔽上游错误正文；凭据仅服务端持有，绝不下发浏览器。
- `ingestion` 支持 PDF/DOCX/MD/TXT/CSV/JSON 六类格式，解析与写入分块全程受租约围栏与批次续租保护，失败仅落固定错误码。详见 [ADR 0304](0304-knowledge-base-and-hybrid-rag.md)。
- **检索索引模式（V24）**：`agentx.knowledge.index.mode` 默认 `jdbc`，保持原有跨方言候选扫描与 SQL Pre-Filter；`pgvector` 为显式可选模式。`agentx_knowledge_chunk_index.search_tokens` 是 V24 追加的跨库空格分词列（与 `KnowledgeTokenizer` 一致，覆盖中英文），写入与重索引同步回填，`jdbc` 模式不依赖它。
- **`pgvector` 模式语义**：仅 PostgreSQL，启动时校验 `vector` 扩展可用、`index.dimensions` 为正且等于当前 Embedding 客户端维度、既有 `agentx_knowledge_chunk_pgvector.embedding` 列类型一致，任一不满足 fail-fast，绝不静默回退 `jdbc`。初始化创建 `agentx_knowledge_chunk_pgvector(chunk_id 主键, embedding vector(N) NOT NULL)`、HNSW 余弦索引（`m`/`ef_construction`）与 `to_tsvector('simple', COALESCE(search_tokens, ''))` 的 GIN 索引，并回填历史 `search_tokens`/向量行。
- **预过滤与召回**：向量 Top-K（`<=>` 余弦）与全文 Top-K（`ts_rank_cd` + `@@`）各自在**单条 SQL** 中强制全部安全谓词（租户、工作区、角色表、`kbIds`、`ACTIVE` 知识库、`READY` 文档、父子启用、`embedding_model`、`dimensions`、`content_sha256`），只把候选并集交给 `KnowledgeHybridSearcher` 做 RRF/Rerank/父块预算。`iterative-scan`（pgvector 0.8+）配置 `hnsw.iterative_scan`/`max_scan_tuples`/`ef_search`；近似结果不足 Top-K 且 `exact-fallback=true` 时在事务内禁用索引扫描按精确余弦距离补齐。`to_tsvector` 只作用于 `search_tokens`，错误与日志不输出查询正文或分块内容。详见 [ADR 0306](0306-stateless-oidc-and-pgvector-hybrid-search.md)。

## 18. 生产部署：容器、双实例与反向代理

- 根 `Dockerfile`：Node 22 构建控制台 → Maven/JDK 17 构建 `agentx-server` fat JAR → `eclipse-temurin:17-jre-jammy` 运行镜像；非 root UID/GID `10001`，仅复制 JAR 与 `agentx-console/dist`，安装 `curl` 供 `/healthz` 健康检查使用。
- `deploy/docker-compose.prod.yml`：PostgreSQL 16 + `agentx-a`/`agentx-b` 双实例 + Caddy 反代。实例仅在 `internal: true` 的 `backend` 网络可达，反代单独发布 HTTP/HTTPS；`cap_drop: ALL`、`no-new-privileges: true`、`stop_grace_period: 30s`。
- `deploy/Caddyfile`：`tls internal` 仅供本地演练，生产必须替换正式证书；显式 `X-Forwarded-Proto: https`，SSE 不缓冲（`flush_interval -1`），两实例轮询。Compose 设置 `SERVER_FORWARD_HEADERS_STRATEGY=framework` 保证反代后的同源校验与 `Secure` Cookie 判定。
- 环境变量模板 `deploy/.env.prod.example` 必填项（DB 用户/口令、`AGENTX_SIGNING_SECRET`、`AGENTX_ADMIN_KEY`、控制台管理员口令等）全部留空；Compose 使用 `${VAR:?...}` 缺失即 fail-fast。
- 部署/滚动升级/回滚/安全基线检查清单见 [deploy/README.md](../deploy/README.md)；拓扑验收：

```powershell
./scripts/verify-docker-compose.ps1
```

## 19. 控制台 OIDC/SSO 登录与运维概览

OIDC 默认关闭；配置（YAML 或等价 `AGENTX_CONSOLE_OIDC_*` 环境变量）：

```yaml
agentx:
  console:
    oidc:
      enabled: true
      exclusive: false              # true 时关闭本地管理员口令登录；独立审批人不受影响
      display-name: 企业 SSO
      issuer-uri: https://idp.example.com
      client-id: agentx-console
      client-secret: ${OIDC_CLIENT_SECRET}
      redirect-uri: https://agentx.example.com/console/api/auth/oidc/callback
      scopes: openid profile email
      username-claim: preferred_username
      tenant-claim: tenant_id
      workspace-claim: workspace_id
      roles-claim: roles
      role-mappings:                # 可选：IdP 角色值 → 平台控制台角色
        agentx-admins: platform_admin
        agentx-auditors: auditor
      state-ttl-seconds: 300
      max-pending-states: 1024
      jwks-cache-ttl-seconds: 300
      jwks-min-refresh-seconds: 30
      clock-skew-seconds: 60
      connect-timeout-ms: 3000
      request-timeout-ms: 5000
      max-response-bytes: 65536
```

- 端点：`GET /console/api/auth/config`（公开，仅 `{localEnabled, oidcEnabled, oidcDisplayName}`）、`GET /console/api/auth/oidc/login`（302 到 IdP，Authorization Code + PKCE S256）、`GET /console/api/auth/oidc/callback`（校验 `state`/`nonce`/`code_verifier`、ID Token 签名与 claim 后签发 V16 会话 Cookie，302 到 `/console/`）。
- ID Token 仅接受 `RS256`/`ES256`；`iss`/`aud`/`exp`/`iat`/`nbf`/`nonce`/`sub` 全部校验；discovery/JWKS/token 客户端禁重定向、连接/读取超时、响应体上限；JWKS 短时缓存，未知 `kid` 仅在 `jwks-min-refresh-seconds` 冷却后强制刷新一次。token 不落库、不写日志、不下发浏览器；上游错误正文不进入错误文案。
- **连接超时**：`agentx.console.oidc.connect-timeout-ms`（默认 3000）自 v0.303 起真正接到 HTTP 客户端的连接超时（此前误接到请求超时）；`request-timeout-ms`（默认 5000）独立控制请求超时，二者都不可绕过且响应体仍有 `max-response-bytes` 上限。对应环境变量 `AGENTX_CONSOLE_OIDC_CONNECT_TIMEOUT_MS`。
- **共享一次性事务（V23）**：`state`/`nonce`/`code_verifier` 保存于 `agentx_oidc_auth_state`（`state_sha256` 主键；`state` 与浏览器绑定只存 SHA-256 摘要，表内不存明文 `state`、ID Token 或 Access Token），由 `OidcAuthStateStore` 抽象，生产为 `JdbcOidcAuthStateStore`。保存时执行有界过期清理与数量上限内的最旧记录驱逐；回调在任何上游网络调用前按条件 `DELETE` 原子消费，并发回调只成功一次、无 `SELECT ... FOR UPDATE`；过期或重放一律 `401`。多实例无需粘滞会话（实例 A 发起、实例 B 回调可成功）。
- **Login-CSRF 绑定 Cookie**：登录端点下发 `agentx_oidc_binding`（`HttpOnly`、`SameSite=Lax`、`Path=/console/api/auth/oidc`，HTTPS/强制时 `Secure`，有效期等于 `state-ttl-seconds`）；回调要求 Cookie 值的 SHA-256 等于 `browser_binding_sha256`，缺失/错误即拒绝且不泄露上游信息，并在**每次回调结果**后下发 `Max-Age=0` 清除。`SameSite=Lax` 是为了让跨站 IdP 顶层 GET 回调携带 Cookie；Cookie 路径已限定在 OIDC 端点。
- **`aud`/`azp`**：多受众 `aud` 数组要求 `azp` 存在且等于配置的 `client-id`（OIDC Core §3.1.3.7），缺失/不等即拒绝；单受众保持原有行为。OIDC 只建立 `ADMIN` 会话，不能访问审批人路由或签发 `approver` token。
- 角色：`role-mappings` 的值或直接 claim 值必须属于 `platform_admin`/`workspace_admin`/`auditor`/`approver`；启动时校验映射值，登录时校验最终角色并通过非空 `RoleCatalog`（`agentx.security.allowed-roles`），不通过返回 `403`。
- 运维概览：`GET /console/api/operations/overview`（所有已认证控制台管理员角色可读，`Cache-Control: no-store`）。返回数据库健康、当前会话 `(tenant_id, workspace_id)` 作用域内 Run/审批/知识库文档状态计数、Worker 租约（活跃/过期/排队，本实例并发）、当前告警评估、SIEM 游标是否存在/租约状态、`siem` 与全局 `alert_webhook` 最近投递健康、最近 24 小时成本汇总；不返回 API Key/端点 URL/提示词/参数/回复正文。查询参数不能覆盖作用域。
- V22 `agentx_delivery_status`：主键 `(channel, tenant_id, workspace_id)`；`channel IN ('siem','alert_webhook')`、`last_status IN ('SUCCESS','FAILURE')`、`last_error_code` 仅允许 `HTTP_4XX`/`HTTP_5XX`/`TIMEOUT`/`NETWORK_ERROR`/`REDIRECT_BLOCKED`/`INTERNAL_ERROR`。SIEM 手动投递按 actor 作用域、调度按固定 schedule 作用域；告警 webhook 为全局通道，以固定 `*/*` 系统作用域记录并在概览标记 `systemScoped=true`。

## 20. PostgreSQL LISTEN/NOTIFY SSE 唤醒与嵌入严格 CSP

- 可选低延迟唤醒：`agentx.events.pg-notify.enabled`（默认 `false`；环境变量 `AGENTX_EVENTS_PG_NOTIFY_ENABLED`）。开启且底层为 PostgreSQL 时，事件与 `SELECT pg_notify('agentx_run_event', '<run_id>')` 在同一事务中提交（仅传 `run_id`，不传事件正文/增量/提示词）；监听端自 v0.303 起使用**独立非池化直连**与专用守护线程，不长期借用业务 HikariCP 连接，停机先显式 `UNLISTEN` 再关闭连接，断连按有界退避重连并恢复 `LISTEN`，通过进程内代际唤醒总线唤醒 SSE 泵。SSE 仍先读状态、再读持久事件，通知只作延迟提示；SQLite/H2、断连或监听失败自动回退既有轮询，零事件丢失。多实例间仅 PostgreSQL 事件提交产生跨进程通知；同进程其他 worker 的写入由进程内唤醒总线覆盖。
- 严格 CSP 与 iframe sandbox 嵌入：`embed-sdk/agentx-frame.html` 引用外部 `agentx-frame.css` 与模块 `agentx-frame-main.mjs`（hosting iframe 时必须一并提供这两个静态文件）；`<agentx-chat>` 使用 Constructable Stylesheets，不依赖内联 `<script>`/`<style>`、内联事件处理器或 `eval`。严格场景由验收静态服务器下发真实 `Content-Security-Policy`（无 `unsafe-inline`/`unsafe-eval`），iframe 使用 `sandbox="allow-scripts allow-same-origin allow-forms"`，宿主页与 iframe 分别断言 `securitypolicyviolation` 计数为 0。
- 浏览器矩阵：`./scripts/verify-browser-embed-acceptance-matrix.ps1 -ServerJar <jar> [-EdgePath ... -ChromePath ...] [-FirefoxPath 'C:\Program Files\Mozilla Firefox\firefox.exe'] [-UseDockerFirefox] [-FirefoxImage agentx-firefox-esr:bookworm]`。Edge/Chrome 必须 `passed`；Firefox 缺失且未请求 Docker 时明确输出 `blocked` 与安装/传参提示（不静默跳过），检测到但运行失败则 `failed` 并使矩阵非零退出。Firefox 解析优先级为显式 `-FirefoxPath` > `-UseDockerFirefox` > 本机自动发现 > `blocked`：显式 `-FirefoxPath` 缺失仍是 `blocked`，不会被 Docker 静默替换；开启 `-UseDockerFirefox` 但 Docker 引擎/镜像不可用为 `failed`。
- Docker Firefox：`-UseDockerFirefox` 使用 `embed-sdk/acceptance/firefox/Dockerfile`（`debian:bookworm-slim` + `firefox-esr` + `socat`）构建的默认镜像；镜像缺失时脚本自动 `docker build`（首次需要网络访问 Debian 仓库），非默认 `-FirefoxImage` 要求本地已有或可从镜像仓库拉取。容器由 `verify-browser-embed-acceptance.ps1 -UseDockerFirefox`（或矩阵）通过 Node 验收器以 `docker run --rm` 启动：临时 profile 挂载到 `/profile`，随机宿主端口映射到容器 `2828` 的 socat，再转发到 Firefox `127.0.0.1:2829` 的 Marionette；`--add-host=host.docker.internal:host-gateway` 保证 Docker Desktop 与 Linux 引擎均能解析宿主。页面与 API 使用 `http://host.docker.internal:<port>`，CORS 同时允许 `127.0.0.1` 与该精确 origin，严格 CSP 的 `connect-src` 使用容器可见 API origin；宿主 token 签发仍走 `127.0.0.1`。Firefox 仍用 Marionette + 页面 DOM ARIA 断言（`a11ySemantics=true`；不冒充 CDP AX 树）。失败/超时也会在 `finally` 中 `docker rm -f` 并删除临时 profile；docker 参数/环境/镜像不含 admin key、token 或签名密钥。
- 矩阵摘要写入 `target/browser-acceptance-matrix-summary.json`，每个浏览器包含 `mode`（`local`/`docker`）与 `image`，顶层含 `dockerFirefox`、`firefoxMode`、`firefoxImage`；`requiredBrowsers` 为 `edge`、`chrome`，当 Firefox 实际 `passed` 或请求 Docker Firefox 时追加 `firefox`。`verify-all.ps1 -Profile Full -UseDockerFirefox [-FirefoxImage ...]` 将开关透传给矩阵（无本机 Firefox 也可得到真实 `firefox=passed`）；未启用且无本机 Firefox 时 Firefox 仍是信息性 `blocked`，Edge/Chrome 保持必需。
- 双实例压测基准：`./scripts/verify-load-benchmark.ps1 [-IndexMode jdbc|pgvector] [-PostgresImage <image>] [-KnowledgeDocuments <n>] [-KnowledgeTailTargetDocuments <n>]`（`agentx.runtime=contract` + `ContractEmbeddingClient` + PostgreSQL 16 容器 + 双实例 + 合成语料；默认 `jdbc`，`pgvector` 模式默认使用 `pgvector/pgvector:pg16` 镜像，可用 `-PostgresImage` 覆盖；`-KnowledgeDocuments` 控制语料规模（默认 7 文档、约 10k+ 子块），`-KnowledgeTailTargetDocuments` 控制植入的尾部目标文档数（默认 12）；10,000+ 子块混合检索、并发 Run/双 Worker 租约、SSE 延迟/DB 轮询 QPS、写审批并发与写台账至多一次）；`pgvector` 模式额外带 `chunk_id` 哈希排序 5000 之后的尾部目标召回探针，对比截断覆盖与 100% 尾部召回。报告写入 `target/verification/<run>/benchmark.md` 与 `benchmark.json`，硬门禁错误率 0、重复执行 0、越权命中 0、`pgvector` 尾部目标召回率 100%。
