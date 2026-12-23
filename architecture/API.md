# AgentX Platform API v0

基础路径为 `/v1`。当前服务默认监听 `http://localhost:8080`。请求和响应为 JSON；错误响应统一为：

```json
{"code":"not_found","message":"Session not found"}
```

## 认证流程

1. 宿主后端持有 `X-AgentX-Admin-Key`，调用 `POST /v1/embed-tokens`。
2. 平台签发短时 token；响应包含 token 和 `expiresAt`。
3. 嵌入端用 `Authorization: Bearer <token>` 调会话和运行接口。
4. token 的租户、工作区、外部用户、Agent 由签名保护，请求体不能再改这些字段。

浏览器不能持有管理员密钥。当前管理员接口是引导能力；账户/角色/轮换属于后续身份系统。

## 持久化语义（v0.2）

会话、运行和事件现在由数据库保存；同一数据库重启服务后，原 token 在有效期内仍可读取所属资源。run 状态迁移和对应事件原子提交，事件 `sequence` 按 run 递增。当前 API 仍同步返回终态，不是实时事件流；数据库实现细节和并发语义见 [ADR 0002](0002-persistence-and-run-state.md)。

### POST /v1/embed-tokens

请求：

```json
{
  "tenantId": "tenant-a",
  "workspaceId": "workspace-1",
  "externalUserId": "alice",
  "agentId": "agent-1",
  "ttlSeconds": 900
}
```

`ttlSeconds` 可省略，默认 900，范围 30–3600。ID 允许字母数字开头，由字母数字及 `._:@+~-` 组成，最多 128 个字符。

响应：

```json
{
  "token": "<opaque-value>",
  "tokenType": "Bearer",
  "expiresAt": "2026-12-23T04:15:00Z"
}
```

### POST /v1/sessions

需要 embed bearer token。请求体可省略；也可传：

```json
{"title":"客户跟进","context":{"page":"customer:42"}}
```

`context` 是宿主提供的受信上下文（如页面/记录位置），不是权限声明。响应是 `SessionView`，包含会话 ID、租户、工作区、外部用户、Agent、标题、上下文和时间。

### GET /v1/sessions/{sessionId}

只有签发 token 所代表的同一用户、工作区、租户和 Agent 能读取。否则返回 `404`。

### POST /v1/sessions/{sessionId}/runs

```json
{"message":"hello"}
```

当前 v0 同步执行。响应：

```json
{
  "runId":"run_...",
  "sessionId":"sess_...",
  "status":"succeeded",
  "reply":"AgentX echo: hello",
  "error":null,
  "createdAt":"2026-12-23T04:00:00Z",
  "completedAt":"2026-12-23T04:00:00.010Z"
}
```

`status`：`queued`、`running`、`succeeded`、`failed`、`cancelled`。v0 正常返回终态；运行失败时返回 `failed` 和错误摘要，不抛 HTTP 500。空消息、过长消息和错误请求体返回 `400`。

### GET /v1/runs/{runId}

只对 run 所属用户返回运行视图，否则 `404`。

### GET /v1/runs/{runId}/events

只对 run 所属用户返回事件数组，否则 `404`。当前按发生顺序返回已记录事件，不提供 SSE：

```json
[
  {"runId":"run_...","sequence":1,"type":"run.queued","occurredAt":"...","text":null,"error":null},
  {"runId":"run_...","sequence":2,"type":"run.started","occurredAt":"...","text":null,"error":null},
  {"runId":"run_...","sequence":3,"type":"message.delta","occurredAt":"...","text":"hello","error":null},
  {"runId":"run_...","sequence":4,"type":"run.completed","occurredAt":"...","text":"hello","error":null}
]
```

`run.failed` 的 `error` 是给调用方的摘要；失败原因的内部细节不应直接暴露到公共事件。

## 错误语义

| HTTP | code | 含义 |
|---|---|---|
| 400 | `invalid_request` | 字段格式、长度、ttl 或请求体无效 |
| 401 | `unauthenticated` | 缺少/无效/过期 token，或管理员密钥不对 |
| 403 | `forbidden` | 身份有效但缺少动作权限（预留给工具/管理面） |
| 404 | `not_found` | 资源不存在或不属于 token 主体 |
| 409 | `conflict` | 并发状态冲突（预留） |
| 500 | `internal_error` | 未预期错误 |

对于会话和运行资源，不区分“不存在”和“不属于你”。

## 下一步协议扩展

- 异步启动 run；`GET /v1/runs/{id}/events/stream` 的 SSE（或等价事件通道），支持 `Last-Event-ID`/`fromSequence` 回放。
- 取消运行、幂等键、审批事件和恢复。
- 连接器、Agent 配置、模型配置与评测 API。
- CORS 白名单、OpenID Connect / 宿主令牌交换、配额。

扩展应保持 `/v1` 内已有字段和事件名的兼容性；破坏性变更必须引入新版本。
