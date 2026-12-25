# ADR 0048：浏览器嵌入 SDK

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0002](0002-persistence-and-run-state.md)、[ADR 0021](0021-cors-allowlist.md)

## 背景

平台已有公开 HTTP API、短时 embed token、SSE 事件流和 CORS 白名单，但宿主页面还需要自己实现请求/SSE/广播/轮询细节。v0.48 提供无依赖 ES module `embed-sdk/agentx-embed.mjs` + `.d.ts` + Node 测试，作为浏览器嵌入的客户端基础。

## 决策

- `AgentXEmbedClient({baseUrl, token, fetch?})` 只封装公开 API：`createSession`、`getSession`、`startRun`（自动或显式 `Idempotency-Key`）、`getRun`、`cancelRun`、`listEvents`、`streamRun`、`waitForRun`。baseUrl 必须 http(s)；token 必填；所有调用带 `Authorization: Bearer`，不接收/暴露 admin key，不做 admin API 调用。
- `streamRun` 用 `fetch` + `ReadableStream` 读取 `text/event-stream`：解析 `data:`（支持多行/分块 UTF-8）、忽略注释与其它字段；async iterator 返回默认 `message` 事件的 JSON。`after` 查询参数用于续传；没有自动重连、没有事件伪造。断线后调用方传最后 `sequence` 即可从服务端既有 SSE 游标恢复。
- `waitForRun` 以配置间隔/超时轮询 `GET /v1/runs/{runId}`，仅以 `succeeded`/`failed`/`cancelled` 为终态；超时抛 `AgentXEmbedError` 且 `code='wait_timeout'`。非 2xx 从 JSON 响应映射 `status/code/message`；非 JSON 2xx 报“非 JSON 响应”。请求/响应错误不包含 token，客户端不缓存 token/事件到存储。
- Chromeless 浏览器/Node 使用 native `fetch`、`ReadableStream`、`TextDecoder`；无第三方依赖、无打包步骤。跨 origin 仍必须配置 `agentx.cors.allowed-origins`，允许 `Authorization`/Content-Type/Idempotency-Key；SDK 不改变服务端鉴权/scope/审批/配额/事件字段。
- Node 内置测试覆盖 JSON/headers/幂等键、结构化错误、分块 SSE、`after` 续传、轮询终态与超时；通过 `node embed-sdk/test/agentx-embed.test.mjs` 直接运行（`node --test` 在本机沙箱会因 child process 受 EPERM；文档使用直接运行），不加入 Maven 计数。TypeScript 声明是手写的公开 API 类型，不做构建产物。

## 非目标

- 未实现 iframe、Web Component、UI 皮肤、审批面板、自动重连/游标持久化或第二个技术栈宿主验收。
- 不能绕过登录主体、run 归属、配额/角色/审批；`approval.requested` 的信息展示/决定仍需宿主按既有 API 和权限完成。
- 不实现 token 签发（必须由宿主后端用 admin key 调 `POST /v1/embed-tokens`）或 CORS 配置。

## 验证

- `node embed-sdk/test/agentx-embed.test.mjs`：**4 tests / 0 fail**（Node v22.17.1）。
- 默认 `mvn test` 仍为 **275 个测试，271 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 为 275/275 通过（SDK 是纯客户端，不改变服务端/测试计数）。
