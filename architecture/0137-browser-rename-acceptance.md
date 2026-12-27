# ADR 0137：真实浏览器会话重命名 smoke 扩展

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0114](0114-iframe-host-helper-browser-acceptance.md)、[ADR 0134](0134-session-rename.md)、[ADR 0136](0136-chat-rename-session.md)

## 背景

v0.134–v0.136 的会话重命名目前只有 JUnit/jsdom 测试；v0.137 把它加入真实 headless Edge/Chrome 验收页的现有临时服务流程，端到端验证 SDK 与 `<agentx-chat>` 调用可以真正持久化标题。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在 SDK `listSessions` 之后调用 `client.renameSession(session.sessionId,'  browser sdk renamed  ')` 并断言返回 trim 后标题、随后 `getSession` 读回持久化标题；在聊天组件首轮完成后调用 `chat.renameSession('  browser chat renamed  ')` 并断言返回 sessionId 与标题、随后用 SDK `getSession` 读回。
- 输出增加 `sdkRenamed=true`、`chatRenamed=true` 安全摘要；仍只走公开 embed API、临时 SQLite/随机 loopback/临时浏览器 profile，finally 清理；不改服务端/API/DB 或权限语义。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.136.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_c5c6a527904240c797c0a75f2ecab538`、`chatRun=run_c38af604bb4948c685aadee12367ebe0`、`iframeRun=run_6578d4ac4a4e4bdd8166dce7674a83ba`，`sdkRenamed=true`、`chatRenamed=true`、`a11ySemantics=true`、`hostHelperResize=true`、`theme=#111827`，日志 `target/browser-acceptance-v0137.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.134 生产代码），Node 仍 **23**。
