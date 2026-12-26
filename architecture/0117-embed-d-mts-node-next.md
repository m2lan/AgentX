# ADR 0117：主 embed SDK 的 NodeNext 类型声明兼容

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0116](0116-iframe-typescript-declarations.md)

## 背景

v0.116 验证 `.mjs` 配 `.d.mts` 才能被 TypeScript NodeNext 解析；主 `agentx-embed.d.ts` 与 `agentx-embed.mjs` 不匹配，导入时报 TS7016。v0.117 将其改名 `agentx-embed.d.mts`。

## 决策

- 仅把 `embed-sdk/agentx-embed.d.ts` 改名为 `embed-sdk/agentx-embed.d.mts`，内容保持不变；不修改任何运行时 `AgentXEmbedClient`/错误/类型字段、服务端/API/DB/Node 测试。

## 验证

- 临时 TypeScript 5.9.3：`target/tscheck-v0116/check-embed.ts` 从 `agentx-embed.mjs` 导入 `AgentXEmbedClient` 并构造、导入 `AgentXEmbedError`；`tsc --noEmit --strict --target ES2022 --lib ES2022,DOM --module NodeNext --moduleResolution NodeNext --skipLibCheck` 退出 0。
- Node 23 测试仍通过；Maven 仍 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**。
