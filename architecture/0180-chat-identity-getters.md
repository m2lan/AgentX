# ADR 0180：Web Component sessionId/runId 只读 getter

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0179](0179-chat-cancel-return-run-view.md)、[ADR 0075](../architecture/0075-embed-chat-session-resume.md)

## 背景

宿主通常需要读取 `<agentx-chat>` 当前绑定的 sessionId/runId 来关联自己的页面状态；此前只能监听 `agentx-run-started`/`agentx-run-complete` 事件自行保存。

## 决策

- `AgentXChatElement` 增加公开只读 getter：
  - `sessionId`：优先 `_sessionId`，其次 trim 后的 `session-id` 属性；两者均空返回 null（因此恢复的 `session-id` 属性在首条 run 前也能读取）。
  - `runId`：返回 `_runId` 或 null；`newSession()` 清空后为 null。
- 不暴露 token/client、不新增 setter 或服务器 API；既有 `sendMessage`/`cancel` 返回值、事件、DOM 行为不变。`agentx-chat.d.mts` 添加 `readonly sessionId: string | null; readonly runId: string | null;`。
- 测试：`agentx-chat.test.mjs` 恢复 session-id 的流程断言 `element.sessionId==='sess_resume'`、`element.runId===run.runId`，`newSession()` 后两者 null；`browser-host.html` 在聊天完成后断言 getter 与 `chatRun` 一致并输出 `chatIdentityGetters=true`。

## 验证

- Node 仍 **23/23**（`target/node-v0180-*.log`）；tsc strict NodeNext exit 0。
- 真实浏览器（0.175 JAR 含 v0.176 修复）exit 0：`chatRun=run_18421521010a4aaba55d38ddd2342583`、`iframeRun=run_38533e3536444afd8830b3a1f4c95f7d`，`chatIdentityGetters=true`、`chatSendReturnedRun=true`、`streamEventsTypeUnknownClosed=true`、`sseErrorNegotiation=true`、`theme=#111827`，日志 `target/browser-acceptance-v0180.log`（日志首行由验收脚本精简，未记录 sdkRun/sdkRun=…；退出 0 与结果字段为准）。无 Java 改动：Maven 沿用 v0.176 **326/322/4 skipped**；PG 因 Docker Desktop 引擎不可用沿用最后成功 v0.175 **326/326**（端口 55505）。
