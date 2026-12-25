# AgentX Embed SDK（v0.48）

无依赖的 ES module，用于浏览器或任意支持 `fetch`/Web Streams 的宿主。

```js
import { AgentXEmbedClient } from './agentx-embed.mjs';

// 这个 token 由宿主后端用 admin key 调 POST /v1/embed-tokens 签发后传给页面。
// 永远不要把 admin key 放进浏览器。
const client = new AgentXEmbedClient({
  baseUrl: 'https://agentx.example.com',
  token: embedToken,
});

const session = await client.createSession({ title: 'Support chat' });
const run = await client.startRun(session.sessionId, '你好', {
  idempotencyKey: crypto.randomUUID(),
});

for await (const event of client.streamRun(run.runId, { after: 0 })) {
  if (event.type === 'message.delta') appendText(event.text);
  if (event.type === 'approval.requested') showApproval(event.data?.approvalId);
}
```

## API

- `createSession({title?, context?})` / `getSession(sessionId)`
- `startRun(sessionId, message, {idempotencyKey?})`：默认生成随机幂等键
- `getRun(runId)` / `cancelRun(runId)`
- `listEvents(runId)`：`GET /v1/runs/{runId}/events` 的数组
- `streamRun(runId, {after?, signal?})`：异步迭代器；使用 `fetch` + `ReadableStream` 解析 SSE，带 `Authorization` 头（不需要把 token 放 URL）。断线后把最后收到事件的 `sequence` 作为 `after` 再次调用续传；不自动重连。
- `waitForRun(runId, {intervalMs?, timeoutMs?, signal?})`：轮询 `GET /v1/runs/{runId}` 直到 `succeeded`/`failed`/`cancelled`。

非 2xx 抛 `AgentXEmbedError`，含 `status` 与可选 `code`；超时使用 `code='wait_timeout'`。未知字段请以 [API.md](../architecture/API.md) 为准。跨 origin 使用时必须配置 `agentx.cors.allowed-origins` 且包含页面 origin；允许的请求头已包含 `Authorization`、`Content-Type`、`Idempotency-Key`。

## 测试

```powershell
cd agentx-platform
node embed-sdk/test/agentx-embed.test.mjs
```

Node 内置测试覆盖请求头/JSON/幂等键、结构化错误、分块 SSE 解析、`after` 续传、轮询终态与超时。无第三方依赖，不进入 Maven 测试计数。当前只提供客户端 SDK，未提供 iframe/Web Component 或 UI 皮肤。

## 第二宿主（Node 22）无头验收

先构建服务端 jar，然后启动一次性 Echo 服务并运行 Node 宿主脚本：

```powershell
cd agentx-platform
mvn -s target\local-build-settings.xml -pl agentx-server -am package -DskipTests
./scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.49.0-SNAPSHOT.jar
```

脚本生成临时 admin key/signing secret、临时 SQLite 文件和随机端口，服务端日志与数据库在结束后清理。`acceptance/node-host.mjs` 用 admin key 只签发一次短时 embed token（不打印/不落盘），之后仅用 `AgentXEmbedClient` 完成 `createSession → startRun → streamRun → waitForRun → listEvents`。通过输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`。本次实测：run `run_a03d8c558eb846eaaaf9809f2afaac80`，`message.delta=4`，`run.completed=1`，回复 `AgentX echo: hello embed sdk`。
