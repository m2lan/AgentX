# AgentX Embed SDK（v0.48–v0.61）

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

## 取消与 AbortSignal（v0.230–v0.238）

所有公开网络方法都接受可选 `signal?: AbortSignal` 并通过 fetch 透传；`waitForRun` 的每次轮询 GET 使用同一 signal，`<agentx-chat>` 一次发送中的 `createSession`、`startRun`、`streamRun`、`waitForRun` 也共用同一个 controller.signal。opaque cursor 迭代器在每轮请求前检查 `throwIfAborted`，已取消的迭代不发起请求。AbortSignal 只取消客户端等待/传输，**不能撤销服务端已接受的动作**；不自动重试或重连。`<agentx-chat>` 新消息开始时清空旧 runId，当前 `startRun` 返回 runId 之前 Stop 按钮禁用；可用后的 Stop 调服务端 `cancelRun`。

## API

- `createSession({title?, context?})` / `getSession(sessionId)`
- `listSessions({limit?, cursor?} = {})`：列出当前 embed token 精确作用域的会话，返回 `{items, nextCursor}`；`nextCursor` 取自响应头 `X-AgentX-Session-Next-Cursor`（末页为 null），只发送已提供且非 null 的 query。服务端 limit 默认 50、范围 1..200 并校验 cursor；不会绕过作用域或自动翻页重试。
- `listRuns(sessionId, {limit?, cursor?} = {})`：列出该 owned session 的 run，返回 `{items, nextCursor}`；`nextCursor` 取自 `X-AgentX-Run-Next-Cursor`（末页为 null）。sessionId 会 URL 编码，只发送非 null 的 query；服务端仍执行 session owner/limit/cursor 校验，不自动翻页。
- `getCurrentLimits()`：读取 `GET /v1/limits/current`，返回当前 bearer 主体的 `{runStarts, tokens, cost}` 窗口限额/已用值（成本含 `currency`）；只读，不消费计数，不返回身份或 token。
- `listUserConnections()`：读取 `GET /v1/oauth/user-connections` 的当前主体连接状态（provider/connected/expiresAt/updatedAt，无 token）。
- `startUserAuthorization(provider)`：POST `/v1/oauth/user-connections/{provider}/authorize`，返回 `{provider, authorizationUrl, state, expiresAt}`。
- `completeUserAuthorization(provider, {state, code})`：POST `/v1/oauth/user-connections/{provider}/complete`，返回连接状态 View；state/code 由宿主回调后提供。
- `revokeUserConnection(provider)`：POST `/v1/oauth/user-connections/{provider}/revoke`，返回连接状态 View。provider 都经 URL 编码；服务端仍执行 state 绑定、PKCE、主体和 scope 检查，不返回 token 明文。
- `listAuditToolCalls({limit?, runId?, externalUserId?, toolName?, eventType?, from?, to?, cursor?})`：读取 `GET /v1/audit/tool-calls`，返回 `{items, nextCursor}`；`nextCursor` 来自 `X-AgentX-Audit-Next-Cursor`。需要使用带 `auditor` 角色的 embed token，服务端仍按 token scope 过滤。
- `summarizeAuditToolCalls({runId?, externalUserId?, toolName?, eventType?, from?, to?})`：读取 `GET /v1/audit/tool-calls/summary`，返回聚合计数（`totalEvents`/`startedEvents`/`completedEvents`/`failedEvents`/`tools`）；`from`/`to` 窗口校验仍由服务端执行，只返回元数据计数。
- `exportAuditToolCalls({format?, maxRows?, runId?, externalUserId?, toolName?, eventType?, from?, to?, cursor?})`：读取 `GET /v1/audit/tool-calls/export`，按原始文本返回 `{text, contentType, nextCursor}`（`nextCursor` 来自 `X-AgentX-Audit-Next-Cursor`，无则 null）；不强制把 CSV/JSONL 解析成 JSON，服务端仍执行 auditor/scope、CSV 公式中和与分页；无效响应按 `AgentXEmbedError` 抛安全错误。
- `deliverAuditToolCalls({runId?, externalUserId?, toolName?, eventType?, from?, to?, cursor?})`：POST `/v1/audit/tool-calls/deliver`（无 body，仅非 null query），返回 `{delivered, rows, nextCursor}`（`nextCursor` 来自 `X-AgentX-Audit-Next-Cursor`，无则 null）；只发 caller embed token，需要 auditor 角色与服务端 scope，不自动翻页/重试。
- `startRun(sessionId, message, {idempotencyKey?})`：默认生成随机幂等键
- `getRun(runId)` / `cancelRun(runId)`
- `listEvents(runId)`：`GET /v1/runs/{runId}/events` 的数组
- `streamRun(runId, {after?, signal?})`：异步迭代器；使用 `fetch` + `ReadableStream` 解析 SSE，带 `Authorization` 头（不需要把 token 放 URL）。断线后把最后收到事件的 `sequence` 作为 `after` 再次调用续传；不自动重连。
- `waitForRun(runId, {intervalMs?, timeoutMs?, signal?})`：轮询 `GET /v1/runs/{runId}` 直到 `succeeded`/`failed`/`cancelled`。
- `listApprovals(runId)`：读取 run 的审批记录（owner 或同 scope approver）。
- `listApprovalVotes(runId, approvalId)`：读取该审批的 quorum 投票历史 `{approverExternalUserId, decidedAt, reason}[]`；沿用 owner 或同 scope approver 可见性，未知/越权由服务端拒绝。
- `listPendingApprovals({limit?, toolName?, externalUserId?, cursor?})`：读取跨 run 待审批队列，返回 `{items, nextCursor}`；`nextCursor` 取自响应头 `X-AgentX-Approval-Next-Cursor`。必须使用带 `approver` 角色的 token。
- `approve(runId, approvalId, {reason?}?)` / `reject(runId, approvalId, {reason?}?)`：复用既有审批 API；v0.61 起可选 `reason`（省略时保持无 body 请求），v0.60 的 trim/500 字符规则由服务端执行。四眼/独立审批、RUNNING、quorum 门槛仍由服务端判定。v0.55 多审批门槛下未达门槛时返回 `status='pending'` 与 `approvalsReceived`/`requiredApprovals`，最终决定可读 `decisionReason`。
- `decideBatch([{runId, approvalId, decision, reason?}])`：`decision` 只能是 `approve`/`reject`；每项可选 `reason`；1–50 项、逐项非原子，语义同既有批量审批接口。

非 2xx 抛 `AgentXEmbedError`，含 `status` 与可选 `code`；超时使用 `code='wait_timeout'`。未知字段请以 [API.md](../architecture/API.md) 为准。跨 origin 使用时必须配置 `agentx.cors.allowed-origins` 且包含页面 origin；允许的请求头已包含 `Authorization`、`Content-Type`、`Idempotency-Key`。

## `<agentx-chat>` Web Component（v0.50）

```html
<script type="module" src="./agentx-chat.mjs"></script>
<agentx-chat base-url="https://agentx.example.com" token="…短时 embed token…"
  title="Support" placeholder="Ask AgentX…"></agentx-chat>
<script type="module">
  const chat = document.querySelector('agentx-chat');
  chat.addEventListener('agentx-approval-requested', (event) => {
    // 这里只收到公共事件的 data（approvalId/toolCallId/toolName/status）；
    // 参数仍须用有权主体的 token 从既有审批 API 读取，组件不会自动批准。
  });
  chat.addEventListener('agentx-run-complete', (event) => console.log(event.detail.reply));
</script>
```

- 属性：`base-url`、`token` 必填；`title`、`placeholder`、`session-title` 可选。`session-id`（v0.75）可选：trim 后非空时首条消息直接对该会话 `startRun`、不调用 `createSession`，适合从 `listSessions` 选中的会话续接；`newSession()` 会清除该属性并回到新建。发送中不接受 session-id 切换。`theme="light|dark|auto"`（v0.59）可选，默认 light；auto 跟随 `prefers-color-scheme`。全部颜色走 `--agentx-chat-*` CSS 变量，保留 `part` 挂点（root/header/title/new-session/messages/form/input/send/cancel/status）。
- 方法：`sendMessage(text?, {idempotencyKey?}?)`（成功时 resolve 最终 `RunView`，失败/取消/错误/忽略重复发送时为 `null`；可选 `idempotencyKey` 透传为 `POST /v1/sessions/{id}/runs` 的 `Idempotency-Key`，同 session 重试可复用已有 run；`agentx-run-complete` 事件仍照常触发）、`cancel()`（调用 `POST /v1/runs/{id}/cancel` 后 resolve 服务端返回的 `RunView`，无活跃 run/错误时为 `null`；SSE 终态事件仍照常触发）、`newSession()`（清空 DOM 与 session）。
- 键盘：消息 textarea 带 `aria-keyshortcuts="Escape"`，发送中按 `Escape` 调用既有 `cancel()`；Enter 发送、Shift+Enter 换行保持原样。不改变服务端取消/权限/SSE 语义。
- 事件：`agentx-event`（每个 RunEvent）、`agentx-run-started`、`agentx-run-complete`、`agentx-run-terminal`、`agentx-approval-requested`、`agentx-error`；均为 `CustomEvent`，`composed/bubbles`，detail 为对应公开视图/安全消息。
- 所有用户与模型输出用 `textContent` 写入 bubble；静态 shadow template 不含动态内容。无自动轮询重连、无 iframe、无审批面板/UI 皮肤；`qa`/可访问性仍需浏览器级验收。`jsdom` 只是开发测试依赖（devDependency），SDK 运行时无第三方依赖。

## iframe 嵌入页（v0.52）

把 `agentx-frame.html`、`agentx-frame.css`、`agentx-frame-main.mjs`、`agentx-frame-config.mjs`、`agentx-chat.mjs`、`agentx-embed.mjs` 一起由宿主静态托管（v0.302 起 iframe 页只使用外部 CSS 与外部模块，不再包含内联 `<style>`/`<script>`），然后：

```js
const frame = document.createElement('iframe');
frame.src = '/embed/agentx-frame.html#' + new URLSearchParams({
  'base-url': 'https://agentx.example.com',
  token: embedToken,
  title: 'Support',
}).toString();
frame.title = 'AgentX chat';
document.querySelector('#chat-slot').append(frame);
```

- 配置只从 URL fragment 读取（`base-url`、`token`、可选 `title`、`session-id` 与 `theme`）；fragment 不发送给静态文件服务器，页面读取成功后立即 `history.replaceState` 清理 URL 与当前历史条目，然后渲染 `<agentx-chat>`。v0.103 的 `session-id` trim 后非空时设置组件属性，首条消息复用该会话，不调用 `createSession`。v0.104 的 `theme` 仅接受 `light|dark|auto`，非法值安全报错，设置到组件同名属性。
- `agentx-frame-config.mjs` 的 `parseFrameConfig(hash)` 要求 http(s) base-url 与 1..8192 字符 token，可选 session-id 非空时≤160 字符，可选 theme 仅 `light|dark|auto`；错误消息不包含 token。`node test/iframe-config.test.mjs` 有 4 个测试（规范化、缺失/不安全输入/超长 token、session-id 解析与超长拒绝、theme 取值与非法拒绝）。
- v0.112：iframe 内 `agentx-frame.html` 用 `ResizeObserver` 监听内容高度，变化时向父页面 `postMessage({type: 'agentx-frame:resize', height}, '*')`；消息只含正整数高度，不含 token/内容。父页面应校验 `event.source`/`event.origin` 并自行设置 iframe 高度，组件不会自动调整父页面。
- v0.113：宿主可用 `agentx-frame-host.mjs` 的 `attachAgentXFrame(iframe, {baseUrl, token, title?, sessionId?, theme?, frameUrl?})` 设置经过 `parseFrameConfig` 校验的 iframe fragment，并自动应用通过 source/origin/type/正整数高度校验的 resize 消息到 `iframe.style.height`；返回 cleanup 函数。该模块不自动重试/改变 token 或隐藏错误。
- v0.114：真实 Edge/Chrome 浏览器验收通过 `attachAgentXFrame` 配置 iframe 并验证 resize 高度应用（含 foreign-origin 消息忽略），结果包含 `hostHelperResize=true`。
- v0.115：`attachAgentXFrame` 新增可选 `frameOrigin`（精确 http(s) origin，缺省为宿主当前 origin），仅接受该 origin 的 resize 消息，支持跨源静态托管 iframe；非法 frameOrigin 在设置 src 前抛安全配置错误。
- v0.116：新增 `agentx-frame-config.d.mts` 与 `agentx-frame-host.d.mts` TypeScript 声明（`AgentXFrameConfig`、`AgentXFrameTheme`、`AgentXFrameConfigError`、`parseFrameConfig`、`AttachAgentXFrameOptions`、`attachAgentXFrame`），对应 `.mjs` 同目录解析；仅类型声明，无运行时行为变化。
- v0.117：`agentx-embed.d.ts` 改名 `agentx-embed.d.mts` 以匹配 `agentx-embed.mjs`，修复 TypeScript NodeNext 下 `TS7016` 声明解析；运行时无变化。
- v0.118：新增 `agentx-chat.d.mts` 声明（`AGENTX_CHAT_TAG`、`AgentXChatElement`、`registerAgentXChat` 及 `HTMLElementTagNameMap['agentx-chat']` 全局类型），仅类型声明。
- v0.119：`agentx-chat.d.mts` 新增 `AgentXRunStartedDetail`、`AgentXChatErrorDetail`、`AgentXChatEventMap` 与 `addEventListener`/`removeEventListener` 重载，事件 detail 获得类型；仅 TypeScript 声明变化。
- v0.126：`<agentx-chat>` 消息输入框在输入法组合态（`event.isComposing || event.keyCode === 229`）忽略 Enter/Escape keydown，不发送也不 preventDefault；组合结束后 Enter 发送、Escape 取消保持原样。
- v0.128：`<agentx-chat>` 错误气泡增加 `role="alert"`，保留文本安全渲染与 `agentx-error` 公共事件。
- v0.130：`attachAgentXFrame` 新增可选 `maxHeight`（正整数，默认 100000），resize 高度按 `Math.min(height, maxHeight)` 夹取；非法值在设置 src 前抛 `AgentXFrameConfigError`，类型声明同步。
- v0.131：`<agentx-chat>` 每个 `message.delta` 追加后及最终回复写入后自动滚动消息区到底部；不改变事件、消息文本安全渲染或发送状态。
- v0.135：`AgentXEmbedClient.renameSession(sessionId, title)` POST `/v1/sessions/{sessionId}/rename`，发送 caller token 与 `{title}`，返回更新后的 `SessionView`；不校验/trim 标题（服务端约束不变）。
- v0.136：`<agentx-chat>.renameSession(title)` 使用组件当前会话（或 `session-id` 属性）调用 SDK 重命名；无活动会话时 reject `No active session`，成功返回更新后的 `SessionView`。
- v0.137：真实无头浏览器 smoke 新增 SDK 与 `<agentx-chat>` 重命名断言（trim 后标题、服务端 GET 持久化），并输出 `sdkRenamed=true` / `chatRenamed=true`。
- v0.143：真实无头浏览器 smoke 在发送前派发带 `isComposing: true` 的 Enter，验证不 preventDefault、不发送、保留输入且 aria-busy 保持 false，并输出 `imeEnterGuarded=true`。
- v0.148：`AgentXEmbedClient.listRuns(sessionId,{limit?,cursor?,status?})` 把可选 `status` 作为 query 传入；status 使用 `RunView['status']` 联合类型，服务端校验与 keyset 语义不变。
- v0.149：真实无头浏览器 smoke 验证 `listRuns(status='succeeded')` 包含已完成 run 且全为 succeeded、`status='failed'` 为空，并输出 `runsStatusFiltered=true`。
- v0.154：`AgentXEmbedClient.listEvents(runId,{after?})` 仅在 `after` 非 undefined/null 时附加 `after` query；省略时仍请求无 query 的既有路径，类型与 README 同步。
- v0.155：真实无头浏览器 smoke 验证 `listEvents({after:lastSequence-1})` 只返回最终 `run.completed`、`after:lastSequence` 为空，并输出 `eventsAfterFiltered=true`。
- v0.157：`AgentXEmbedClient.listSessions({limit?,cursor?,title?})` 把可选 `title` 作为 query 原样传入；服务端校验/收窄与 keyset 语义不变，`.d.mts` 同步。
- v0.158：真实无头浏览器 smoke 验证 `listSessions` title 不区分大小写匹配与无匹配空数组，输出 `sessionsTitleFiltered=true`。
- v0.160：真实无头浏览器 smoke 验证空白 `title` 被服务端以 400 `invalid_request` 拒绝，并输出 `sessionsTitleInvalidRejected=true`。
- v0.161：`AgentXEmbedClient.listApprovals(runId,{status?})` 仅在 status 非 undefined/null 时附加 `status` query；服务端校验/授权/字段不变，`.d.mts` 同步。
- v0.162：真实无头浏览器 smoke 验证 `listApprovals` 空结果过滤与 `status=bogus` 的 400 `invalid_request`，输出 `approvalStatusFiltered=true`。
- v0.167：`AgentXEmbedClient.listApprovals(runId,{status?,toolName?})` 仅在 `toolName` 非 undefined/null 时附加 query；服务端校验/授权/字段不变，`.d.mts` 同步 `toolName?: string`。
- v0.168：真实无头浏览器 smoke 验证 `listApprovals` 的 status+toolName 组合空结果及空白 toolName 的 400 `invalid_request`，输出 `approvalToolNameFiltered=true`。
- v0.169：SDK `listSessions({limit?,cursor?,title?,updatedAfter?})` 仅在 `updatedAfter` 非 undefined/null 时附加 query；服务端校验/授权/字段不变，`.d.mts` 同步 `updatedAfter?: string`。
- v0.170：真实无头浏览器 smoke 验证 `listSessions` 的 title+updatedAfter 过去下界、未来下界空数组与非法 instant 400，输出 `sessionsUpdatedAfterFiltered=true`。
- v0.171：SDK `listRuns(sessionId,{limit?,cursor?,status?,createdAfter?})` 仅在 `createdAfter` 非 undefined/null 时附加 query；服务端校验/授权/字段不变，`.d.mts` 同步 `createdAfter?: string`。
- v0.172：真实无头浏览器 smoke 验证 `listRuns` 的 status+createdAfter 过去下界、未来下界空数组与非法 instant 400，输出 `runsCreatedAfterFiltered=true`。
- v0.173：SDK `listEvents(runId,{after?,type?})` 仅在 `type` 非 undefined/null 时附加 query；服务端校验/授权/字段不变，`.d.mts` 同步 `type?: string`。
- v0.174：真实无头浏览器 smoke 验证 `listEvents` type 过滤、after+type 终态、未知类型空与空白 type 400，输出 `eventsTypeFiltered=true`。
- v0.175：SDK `streamRun(runId,{after,signal,type})` 在 type 非 undefined/null 时把编码后的 type 追加到 SSE URL query；服务端校验/授权/事件不变，`.d.mts` 同步 `type?: string`。
- v0.176：真实无头浏览器 smoke 验证 `streamRun({type:'message.delta'})` 回放与空白 type 的 400 `invalid_request`（服务端固定 JSON 错误协商），输出 `streamEventsTypeFiltered=true`。
- v0.177：`<agentx-chat>.sendMessage(text?)` 成功 resolve 最终 `RunView`，失败/取消/错误/重复发送 resolve `null`；事件与 DOM 行为不变，`.d.mts` 同步；真实浏览器验证 `chatSendReturnedRun=true`。
- v0.178：真实无头浏览器 smoke 验证未知 streamRun type 无 data 并正常结束、无效 token 的 SSE 请求收到 401 `unauthenticated`，输出 `streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`。
- v0.179：`<agentx-chat>.cancel()` 返回 `POST /v1/runs/{id}/cancel` 的 `RunView`；无活跃 run 或请求错误返回 `null`，`.d.mts` 同步 `Promise<RunView | null>`。
- v0.180：`<agentx-chat>` 增加公开只读 `sessionId`/`runId` getter，反映当前会话/运行 ID（无则为 `null`），`.d.mts` 同步；无服务端改动。
- v0.183：SDK `listEvents(runId,{after?,type?,limit?})` 仅在 `limit` 非 undefined/null 时附加 query（after→type→limit）；服务端校验/授权/字段不变，`.d.mts` 同步 `limit?: number`。
- v0.184：真实无头浏览器 smoke 验证 `listEvents` 的 type+limit=1 后以末条 sequence 续取、`limit=0` 400，输出 `eventsLimitFiltered=true`。
- v0.186：SDK `listApprovals(runId,{status?,toolName?,limit?})` 仅在 `limit` 非 undefined/null 时附加 query（status→toolName→limit）；`.d.mts` 同步 `limit?: number`。
- v0.187：真实无头浏览器 smoke 验证 Echo run 的 `listApprovals({limit:1})` 为空数组、`limit=0` 400，输出 `approvalLimitFiltered=true`。
- v0.188：`<agentx-chat>.sendMessage(text?,{idempotencyKey?}?)` 可选值透传为 `POST /v1/sessions/{id}/runs` 的 `Idempotency-Key`；无/空值沿用 SDK 默认行为，`.d.mts` 同步。
- v0.189：真实无头浏览器 smoke 用显式幂等键发送聊天消息，并用同键重放 `startRun` 验证返回同一 runId，输出 `chatIdempotencyReplayed=true`。
- v0.190：SDK `listApprovalVotes(runId,approvalId,{limit?})` 仅在 `limit` 非 undefined/null 时附加 query；`.d.mts` 同步 options。
- v0.193：Node 第二宿主 Echo 验收补充 `listEvents({limit:1})`（一条）与 `listApprovals({limit:1})`（空数组）检查，输出 `listLimits=true`。
- v0.194：v0.190 服务端审批/投票 limit 变更后重跑真实无头浏览器 smoke，全部检查通过（含 `chatIdempotencyReplayed=true`、`eventsLimitFiltered=true`、`approvalLimitFiltered=true`）。
- v0.195：SDK `listRuns(sessionId,{...,createdBefore?})` 仅在 `createdBefore` 非 undefined/null 时附加 query（位于 createdAfter 之后），`.d.mts` 同步 `createdBefore?: string`。
- v0.196：SDK `listSessions({...,updatedBefore?})` 仅在 `updatedBefore` 非 undefined/null 时附加 query（位于 updatedAfter 之后），`.d.mts` 同步 `updatedBefore?: string`。
- v0.197：真实无头浏览器 smoke 覆盖 session `updatedBefore` 与 run `createdBefore` 的正向窗口、严格排除和非法值 400，输出 `sessionsUpdatedBeforeFiltered=true`、`runsCreatedBeforeFiltered=true`。
- v0.198：`<agentx-chat>` 增加只读 `isSending` getter（发送/取消处理期间为 true，结束后恢复 false），`.d.mts` 同步。
- v0.199：真实无头浏览器 smoke 验证聊天发送期间 `chat.isSending===true`、完成后 `false`，输出 `chatIsSendingState=true`。
- v0.200：chat 测试补充错误/完成后 `isSending===false` 的复位断言。
- v0.202：新增 `AgentXEmbedClient.listOwnedRuns({limit?,cursor?,status?,createdAfter?,createdBefore?})`，只调用公开 `GET /v1/runs`，返回 `{items,nextCursor}`（`X-AgentX-Run-Next-Cursor`），其余 query 按既有 listRuns 顺序附加；`.d.mts` 同步。
- v0.203：真实无头浏览器 smoke 调 `listOwnedRuns` 的真实服务窗口过滤与非法 `createdBefore` 400，输出 `ownedRunsListed=true`。
- v0.204：新增 `AgentXEmbedClient.listEventsPage(runId,{after?,type?,limit?})`，返回 `{items,nextAfter}`；`nextAfter` 来自 `X-AgentX-Run-Event-Next-After`（无则 null），可直接作下一次 `after`；既有 `listEvents` 不变。
- v0.205：真实无头浏览器 smoke 验证 `listEventsPage` 截断页 `nextAfter`、按 `nextAfter` 续取与末页 `null`，并确认 CORS 可读该响应头。
- v0.206：新增 `AgentXEmbedClient.listApprovalsPage(runId,{status?,toolName?,limit?,cursor?})` → `{items,nextCursor}`，使用 `X-AgentX-Approval-Next-Cursor`（无则 null）；`listApprovals` 仍返回数组但可选透传 `cursor`；`.d.mts` 同步。
- v0.207：新增 `AgentXEmbedClient.listApprovalVotesPage(runId,approvalId,{limit?,cursor?})` → `{items,nextCursor}`，使用 `X-AgentX-Approval-Vote-Next-Cursor`（无则 null）；`listApprovalVotes` 仍返回数组但可透传 `cursor`；`.d.mts` 同步。
- v0.209：真实无头浏览器 smoke 验证 run approvals `listApprovalsPage` 空页 `{items:[],nextCursor:null}` 与非法 cursor 400。
- v0.211：新增 `AgentXEmbedClient.getApproval(runId, approvalId)`，调用公开 `GET /v1/runs/{runId}/approvals/{approvalId}` 返回单个 `ToolApprovalView`，不绕过 owner/approver 可见性或 run 归属。
- v0.215：真实无头浏览器 smoke 验证 `getApproval` 对不存在的 approvalId 返回安全 404 `not_found`。
- v0.217：新增 `AgentXEmbedClient.iterateEvents(runId,{after?,type?,pageSize?=100})` async generator。内部循环调用 `listEventsPage`，逐条 yield 事件，`nextAfter===null` 停止；当后续 cursor 未前进时抛 `Event pagination cursor did not advance`。不自动重试，不绕过服务端 scope/limit/cursor 校验。
- v0.218：真实无头浏览器 smoke 用 `iterateEvents(runId,{pageSize:2})` 跨页读取真实 run 事件，并与 `listEvents` 结果比较序列/类型一致。
- v0.219：新增 `iterateApprovals(runId,{status?,toolName?,cursor?,pageSize?=100})` 与 `iterateApprovalVotes(runId,approvalId,{cursor?,pageSize?=100})` async generator。逐页调用对应 Page 方法并 yield，`nextCursor===null` 停止；cursor 未前进时抛错；不自动重试，不绕过服务端校验。
- v0.220：新增 `iterateSessions({title?,updatedAfter?,updatedBefore?,cursor?,pageSize?=50})`、`iterateRuns(sessionId,{status?,createdAfter?,createdBefore?,cursor?,pageSize?=50})`、`iterateOwnedRuns({status?,createdAfter?,createdBefore?,cursor?,pageSize?=50})` async generator。逐页 yield，nextCursor=null 停止；cursor 未前进时抛错；不自动重试。
- v0.221：新增 `iteratePendingApprovals({toolName?,externalUserId?,cursor?,pageSize?=50})` 与 `iterateAuditToolCalls({runId?,externalUserId?,toolName?,eventType?,from?,to?,cursor?,pageSize?=100})` async generator。逐页 yield，nextCursor=null 停止；cursor 未前进时抛错；不自动重试。
- v0.222：Node 测试覆盖全部 8 个分页迭代器的未前进 cursor 保护，确认抛出固定错误且不死循环。
- v0.223：真实无头浏览器 smoke 用 pageSize=1 的 `iterateSessions`/`iterateRuns`/`iterateOwnedRuns` 跨页读取，并断言 id 顺序与完整 list 结果一致。
- v0.224：7 个 opaque cursor 迭代器共享 `iterateCursorPages` 保护，记录已见 cursor 并拒绝任意重复（包括 a→b→a 循环）；事件迭代器继续使用严格递增 `nextAfter` 校验。错误文案不变。
- v0.226：`iterateEvents` 同时要求 `nextAfter` 为非负安全整数且严格大于当前 after；畸形响应头（如 `not-a-number`）抛 `Event pagination cursor did not advance`，不发第二次请求。
- v0.227：上述数值校验下沉到 `listEventsPage`，直接使用 page 方法的 host 也不会收到 NaN cursor；`iterateEvents` 仍负责严格递增校验。
- v0.228：浏览器验收脚本输出实际 `browserName`；Windows Edge 159 与 Chrome 159 分别通过完整 SDK/chat/iframe smoke，仍未覆盖 Firefox/Safari/移动端。
- v0.230：`getRun(runId,{signal?})` 支持 AbortSignal；`waitForRun` 轮询 `getRun` 时传递同一 signal，可中止在途 GET 请求。
- v0.231：`listEvents(runId,{signal?})`、`listEventsPage(runId,{signal?})`、`iterateEvents(runId,{signal?})` 支持 AbortSignal；已中止的迭代器不发起请求，在途请求可被中止。
- v0.232：其余 list/page/迭代方法（sessions、runs、owned runs、approvals、votes、audit、pending approvals）也接受 `signal?: AbortSignal` 并透传；共享 cursor 迭代 helper 每轮请求前 `throwIfAborted`。
- v0.234：`getSession`、`getApproval`、`getCurrentLimits`、`listUserConnections`、`summarizeAuditToolCalls`、`exportAuditToolCalls` 接受可选 `signal?: AbortSignal` 并透传到 fetch。
- v0.235：写请求方法 `createSession`、`renameSession`、`startRun`、`cancelRun`、`startUserAuthorization`、`completeUserAuthorization`、`revokeUserConnection`、`deliverAuditToolCalls`、`approve`、`reject`、`decideBatch` 接受可选 `signal?: AbortSignal` 并透传到 fetch。
- v0.237：`<agentx-chat>.sendMessage` 将同一 AbortSignal 同时传给 `createSession`、`startRun`、`streamRun` 和 `waitForRun`，组件 abort 可中止初始网络等待。
- v0.238：`<agentx-chat>` 新消息开始时清空 `runId`，在 `startRun` 返回前 Stop 按钮保持禁用，返回并设置当前 runId 后才允许取消，避免误取消上一条 run。
- v0.242：opaque cursor 迭代器收到空字符串 next cursor 时立即抛既有 `pagination cursor did not advance`，不会发出空 `cursor=` 的第二页请求；`null` 仍是唯一正常末页标记。
- v0.243：事件 `X-AgentX-Run-Event-Next-After` 必须是全 ASCII 数字组成的字符串，再通过非负 safe integer 校验；空/空白、负数、小数、指数/十六进制表示和超出 safe integer 的值均按 `Event pagination cursor did not advance` 拒绝。
- v0.244：直接 page/list 方法（及 export/deliver 返回的 audit nextCursor）遇到空 opaque next-cursor 响应头时，通过共享 helper 直接抛既有 cursor-stalled 错误；`null`/缺失头仍表示无更多页。
- v0.246：`streamRun` 按 SSE 规范记录 `event` 字段，只 yield 默认/`message` 事件；其它命名事件被忽略且不解析其 data，空行后事件类型重置。
- v0.247：`streamRun` 要求成功响应（忽略参数/大小写）的媒体类型为 `text/event-stream`；200 JSON 等其它类型抛固定 `AgentX stream did not return text/event-stream`，避免把错误响应误当空流。
- v0.250：`AgentXEmbedClient` 的 `baseUrl` 必须是绝对 http(s) URL，且不得包含 URL userinfo 或 `?query`/`#fragment`（允许路径前缀）；违反时抛固定 `TypeError`，不回显 URL 中的敏感内容。
- v0.251：iframe `parseFrameConfig` 的 `base-url` 同样拒绝 URL userinfo、query 与 fragment（允许路径前缀）；固定 `AgentXFrameConfigError`，不回显 token 或 URL 中的值。
- v0.252：SDK 与 iframe 配置拒绝空白 token 和包含 CR/LF 的 token；`token` 不得被用来注入额外 HTTP 头，错误文案不回显 token。
- v0.256：测试锁定仅含 userinfo 密码的 baseUrl（username 为空）也被 SDK 与 iframe 配置拒绝；运行时行为同 v0.251。
- v0.257：`waitForRun` 的 `timeoutMs` 现在也约束单次 `getRun` 挂起；无 caller signal 时会在 deadline 中止该次 fetch 并抛 `wait_timeout`，有 caller signal 时保持原 signal 传递且超时仅 reject 等待（不 abort caller signal）。
- iframe 页面所在 origin 仍必须在 `agentx.cors.allowed-origins` 中，宿主只传短时 embed token；不要通过 URL 放 admin key。`attachAgentXFrame` 自 v0.302 起默认使用 `sandbox="allow-scripts allow-same-origin allow-forms"`（可用 `sandbox` 选项覆盖，`null` 关闭）；浏览器验收新增严格 CSP（响应头无 `unsafe-inline`/`unsafe-eval`）场景，宿主页与 iframe 均断言 `securitypolicyviolation` 为 0，并补充键盘/焦点/Escape/IME 与 ARIA 断言。`<agentx-chat>` 在现代浏览器中通过 Constructable Stylesheets 注入样式，仅对不支持 `replaceSync` 的旧浏览器保留 `<style>` 回退。真实浏览器矩阵支持 Edge/Chrome/Firefox：Firefox 可用本机 `-FirefoxPath`、自动发现或 v0.303 的 `-UseDockerFirefox`（默认镜像 `agentx-firefox-esr:bookworm`，由 `acceptance/firefox/Dockerfile` 构建；容器经 `host.docker.internal` 访问宿主验收服务）；缺失且未启用 Docker 时显式标记 `blocked`，矩阵摘要写入 `target/browser-acceptance-matrix-summary.json`。

- v0.258：`waitForRun` 超时修复后 Node 第二宿主再次完成真实 SDK 验收（`run.completed`）。
- v0.259：`waitForRun` 超时修复后 Chrome 真实浏览器完整 smoke 再次通过。

- v0.261：官方 MCP SDK 本地协议验收在当前树复验通过（与嵌入 SDK 代码路径无改动无关）。

- v0.262：`.d.mts` 的构造函数/`waitForRun` JSDoc 与当前 baseUrl/token 校验和超时/信号语义同步（运行时无改动）。

- v0.265：`<agentx-chat>` 的 `sendMessage` finally 清理当前 `AbortController` 并 `abort()`，避免成功结束后仍持有信号，并取消 `waitForRun` 超时后遗留的在途 getRun fetch。
- v0.266：Chat controller 清理后 Chrome 真实浏览器完整 smoke 再次通过。
- v0.268：SDK 普通请求与 SSE 请求显式使用 `cache:'no-store'`、`redirect:'error'`；不缓存敏感 API 响应，不自动跟随重定向。
- v0.269：SDK fetch 加固后 Chrome 真实浏览器完整 smoke 再次通过。
- v0.270：服务端对 `/v1/**` 响应统一设置 `Cache-Control: no-store`，与 SDK 的 fetch `cache:'no-store'` 形成双保险。
- v0.271：服务端 no-store 策略生效后的 0.269 JAR 双浏览器回归通过。
- v0.272：SSE 测试补充断言，显式覆盖 `streamRun` fetch init 的 `cache:'no-store'`、`redirect:'error'`。
- v0.274：SDK 首测增加真实 302 重定向拒绝断言：`listSessions()` reject 且重定向目标未被访问。
- v0.276：含 API no-store 策略的 0.274 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.277：0.274 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。
- v0.281：0.279 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.282：0.279 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。
- v0.284：0.282 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.285：0.282 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。
- v0.287：0.285 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.288：0.285 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。
- v0.290：0.288 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.291：0.288 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。
- v0.293：0.291 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.294：0.291 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。
- v0.296：0.294 JAR 与当前 SDK 的 Node 第二宿主完整验收再次通过。
- v0.297：0.294 JAR 与当前 SDK 的 Edge、Chrome 完整真实浏览器 smoke 均通过。

## 测试

```powershell
cd agentx-platform
node embed-sdk/test/agentx-embed.test.mjs
node embed-sdk/test/agentx-chat.test.mjs
node embed-sdk/test/iframe-config.test.mjs
node embed-sdk/test/iframe-host.test.mjs
```

Node 内置测试覆盖请求头/JSON/幂等键、结构化错误、会话/运行列表 cursor、分块 SSE 解析、`after` 续传、轮询终态与超时、当前配额查询、用户 OAuth 连接辅助、审计查询/汇总/导出/SIEM 投递，以及 10 个 SDK 测试中的审批/投票辅助方法（含待办响应头和批量体）；`agentx-chat.test.mjs` 用 jsdom 覆盖组件流式气泡/公共事件、429 安全错误、主题变量/观察属性、session-id 续接与 newSession 清理、region/log/status/aria-busy/focus-visible 基础语义、Escape 键盘取消与输入法组合态 Enter 保护（7 个）；`iframe-config.test.mjs` 覆盖 fragment 配置（含 session-id 与 theme，4 个）；`iframe-host.test.mjs` 覆盖 host helper 的 fragment/resize/cleanup 与无效配置（2 个）；当前 Node 共 23 个测试。它们不进入 Maven 测试计数；`jsdom` 仅 devDependency。仍没有审批面板或完整 UI 皮肤。

## 第二宿主（Node 22）无头验收

先构建服务端 jar，然后启动一次性 Echo 服务并运行 Node 宿主脚本：

```powershell
cd agentx-platform
mvn -s target\local-build-settings.xml -pl agentx-server -am package -DskipTests
./scripts/verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.298.0-SNAPSHOT.jar
```

脚本生成临时 admin key/signing secret、临时 SQLite 文件和随机端口，服务端日志与数据库在结束后清理。`acceptance/node-host.mjs` 用 admin key 只签发一次短时 embed token（不打印/不落盘），之后仅用 `AgentXEmbedClient` 完成 `createSession → startRun → streamRun → waitForRun → listEvents`。通过输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`。本次实测：run `run_a03d8c558eb846eaaaf9809f2afaac80`，`message.delta=4`，`run.completed=1`，回复 `AgentX echo: hello embed sdk`。

## 真实无头浏览器验收（v0.62–v0.63）

需要已构建 server jar、Node 22+ 和本机 Edge/Chrome；Windows 下须给无头浏览器 wider sandbox：

```powershell
./scripts/verify-browser-embed-acceptance.ps1
```

脚本用临时 Echo 服务、临时 SQLite、只允许随机静态 origin 的 CORS 和一次性浏览器 profile。页面只从 URL fragment 读取短时 token 并立即 `history.replaceState` 清除。真实 headless Edge/Chrome 中验证：`AgentXEmbedClient` 的 session→run→SSE→waitForRun→events；`<agentx-chat theme="dark">` 的发送、`agentx-run-complete`、用户/助手气泡、reply 及 computed `--agentx-chat-bg=#111827`；v0.63 还加载 `agentx-frame.html#base-url&token&title` iframe，验证 fragment 被清除、title、iframe 内聊天完成与 reply；v0.76 在 listEvents 后调用 `listSessions({limit:50})` 并确认返回刚创建的会话（输出 `sessionsListed=true`，验证 CORS exposed cursor）。v0.76 实测 SDK run `run_1fd3a5caf88044f39fb6f60c161fd750`、chat run `run_e8efc104e0be4843b19eb84b7a169e1e`、iframe run `run_e87d9dda05f44380b6def74c405ce297`，`lastSequence=7`；v0.79 在同一真实浏览器 chat 中检查 region/title、log/live/relevant、status/actions/textarea label 与发送期 aria-busy true→false（输出 `a11ySemantics=true`），实测 SDK run `run_4a4f08d7d2d64612bcf734b1580d6dbb`、chat run `run_2b731a3b7bcb44ada147d5ac4f14916c`、iframe run `run_309b2750ff5e44dfb3dcb1a6c90719fe`，`sessionsListed=true`、`lastSequence=7`；v0.82 在 listSessions 后调用 `listRuns(session.sessionId,{limit:50})` 并确认返回刚创建的 runId，输出 `runsListed=true`，实测 SDK run `run_6807049e50664a76b859cae9f0779b36`、chat run `run_809e7325435d4456af93d42e968f24f5`、iframe run `run_e203c7c59dd44dfa87d6c812a3bcb57c`，`sessionsListed=true`、`a11ySemantics=true`。该验收还发现并修复了把 `window.fetch` 存为实例方法后在真实浏览器触发 `Illegal invocation` 的 bug（v0.62 改为箭头函数调用）。这是 smoke，不是跨浏览器矩阵、严格 iframe 沙箱/CSP、可访问性或完整 UI 验收。
