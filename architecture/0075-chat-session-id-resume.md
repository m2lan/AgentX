# ADR 0075：Web Component 会话续接

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-embed-chat-web-component.md)、[ADR 0073](0073-session-list-pagination.md)

## 背景

宿主可以用 v0.73/0.74 的会话列表找到历史会话，但 `<agentx-chat>` 总是新建 session，无法从选中的会话继续。v0.75 添加可选 `session-id` 属性，仅影响客户端选择哪个会话；权限/所有权仍由服务端按 token 校验。

## 决策

- `<agentx-chat session-id="...">` 加入 observedAttributes；首个消息前若 `_sessionId` 为空，读取 `session-id.trim()`：非空则直接 `startRun(sessionId, message)`、不调用 `createSession`；空白视作未设置。属性变化（非 sending）会清空消息/状态并切换 `_sessionId`；sending 中属性变化不生效。
- `newSession()` 清除 `_sessionId`、`_runId` 并移除 `session-id` 属性（随后首条消息重新 createSession）；不改变 token/scope/cursor 校验或服务端 API。sessionId 不是鉴权凭据；跨主体/不存在会话由服务端 404/公开错误处理。
- 文档注明 `session-id` 适合配合 `listSessions` 选中项；没有移除/重命名会话 UI，不提供历史回填或消息持久化/重放。

## 验证

- `agentx-chat.test.mjs` 新增 `session-id` 测试：trim 后直接 `POST /v1/sessions/sess_resume/runs`，无 `POST /v1/sessions`，`agentx-run-started.sessionId` 正确，newSession 清除属性；chat 4 个，Node 总 12。
- 本轮无 Java/DB 改动，Maven 仍 **304 run / 300 pass / 4 skipped**，PostgreSQL 16 仍 **304/304**。
