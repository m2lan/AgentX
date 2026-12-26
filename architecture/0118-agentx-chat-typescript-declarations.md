# ADR 0118：`<agentx-chat>` TypeScript 类型声明

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-web-component-theme.md)、[ADR 0075](0075-chat-session-id-resume.md)、[ADR 0117](0117-embed-d-mts-node-next.md)

## 背景

`agentx-chat.mjs` 导出 `AGENTX_CHAT_TAG`/`AgentXChatElement`/`registerAgentXChat` 并注册自定义元素，但 TypeScript 宿主没有组件类型或 `HTMLElementTagNameMap` 提示。v0.118 增加 `.d.mts`。

## 决策

- 新 `embed-sdk/agentx-chat.d.mts`：`AGENTX_CHAT_TAG: 'agentx-chat'`；`AgentXChatElement extends HTMLElement`（成员 `observedAttributes`、`newSession(): void`、`cancel(): Promise<void>`、`sendMessage(text?: string): Promise<void>`）；`registerAgentXChat(target?: {customElements: CustomElementRegistry; HTMLElement: typeof HTMLElement}): boolean`；`declare global interface HTMLElementTagNameMap { 'agentx-chat': AgentXChatElement }`。
- 仅类型声明，不修改运行时实现/事件/属性语义，无服务端/API/DB 改动。

## 验证

- 临时 TypeScript 5.9.3 对 `target/tscheck-v0116/check-chat.ts`（导入 `AGENTX_CHAT_TAG`/`AgentXChatElement`/`registerAgentXChat`，`document.createElement('agentx-chat')` 赋予元素类型，调用 send/cancel/newSession）运行 `tsc --noEmit --strict --target ES2022 --lib ES2022,DOM --module NodeNext --moduleResolution NodeNext --skipLibCheck` 退出 0。
- Node 仍 **23** 测试通过；Maven 仍 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**。
