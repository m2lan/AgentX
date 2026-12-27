# ADR 0135：嵌入 SDK `renameSession`

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0074](0074-embed-sdk-session-list.md)、[ADR 0134](0134-session-rename.md)

## 背景

v0.134 新增拥有者会话重命名 HTTP API，但嵌入 SDK 尚无法调用。v0.135 增加最小的透明封装与声明。

## 决策

- `AgentXEmbedClient.renameSession(sessionId, title)` 只 `POST /v1/sessions/{encodeURIComponent(sessionId)}/rename`，body 原样 `{title}`，使用调用方 embed token，返回服务端 `SessionView`；不 trim/截断/替代任何服务端校验，不发送 admin key，不缓存 token，不新增路由/绕过授权。
- `agentx-embed.d.mts` 增加 `renameSession(sessionId: string, title: string): Promise<SessionView>`；`agentx-embed.test.mjs` 首个 SDK 测试扩展断言方法 POST/路径/bearer/Content-Type 与 `{title}` 原样转发，Node 仍 **23**（SDK 10）。

## 验证

- 全部 Node 测试 23/23：SDK 10、chat 7、iframe-config 4、iframe-host 2，日志 `target/node-v0135-*.log`。
- 临时 TypeScript 5.9.3 strict NodeNext `check.ts` 重新编译通过（exit 0）。
- 无服务端/API/DB 改动；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.134 生产代码，端口 55490）适用。
