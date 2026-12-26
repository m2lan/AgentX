# ADR 0119：`<agentx-chat>` 类型化事件

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0118](0118-agentx-chat-typescript-declarations.md)

## 背景

v0.118 的 `AgentXChatElement` 事件仍使用通用 `Event`；宿主监听 `agentx-run-complete`/`agentx-error` 时需要手动断言 detail。v0.119 在 `.d.mts` 中加入事件映射与重载，仅增强 TypeScript 类型。

## 决策

- `agentx-chat.d.mts` 新增 `AgentXRunStartedDetail{runId,sessionId}`、`AgentXChatErrorDetail{message,status,code}`、`AgentXChatEventMap`：`agentx-run-started`、`agentx-run-complete`(RunView)、`agentx-run-terminal`(RunEvent)、`agentx-event`(RunEvent)、`agentx-approval-requested`(Record<string,unknown>)、`agentx-error`；为 `AgentXChatElement` 声明泛型 `addEventListener`/`removeEventListener` 重载并保留通用重载。
- 仅类型声明，不改变运行时事件名/detail/时序、服务端/API/DB。

## 验证

- 临时 TypeScript 5.9.3 对更新后的 `target/tscheck-v0116/check-chat.ts` 断言监听器 `event.detail` 的字段类型（run-started sessionId、run-complete status/reply、agentx-event sequence/type、agentx-error status/code）运行 strict NodeNext tsc：退出 0。
- Node 仍 **23** 测试通过；Maven 仍 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**。
