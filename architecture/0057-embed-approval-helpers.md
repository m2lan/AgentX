# ADR 0057：嵌入 SDK 审批辅助方法

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0048](0048-embed-sdk.md)、[ADR 0055](0055-multi-approver-quorum.md)

## 背景

SDK 已覆盖会话、run、SSE 和轮询，但宿主渲染审批面板时仍需自行处理 fetch、待办游标头与批量决定。v0.57 只把这些常见公开审批调用封装进 `AgentXEmbedClient`，不改变服务端授权或引入自动批准。

## 决策

- `requestWithMeta()` 内部返回 `{body,headers,status}`，`request()` 保持返回 body；既有方法和错误语义（AgentXEmbedError status/code/message，非 JSON 2xx 拒绝）不变。
- 新方法：
  - `listApprovals(runId)` → `GET /v1/runs/{runId}/approvals`（owner 或同 scope approver）。
  - `listPendingApprovals({limit,toolName,externalUserId,cursor})` → `GET /v1/approvals/pending`，仅添加非空 query 参数，返回 `{items, nextCursor}`；`nextCursor` 来自 `X-AgentX-Approval-Next-Cursor`，无头为 null。
  - `approve(runId,approvalId)` / `reject(runId,approvalId)` → 对应 POST，无请求体。
  - `decideBatch(decisions)` → `POST /v1/approvals/batch-decide`，body `{decisions}`，每项 `{runId,approvalId,decision}`；返回服务端批量结果。
- 只使用调用方 token 的 Bearer；不接触 admin key。approver 角色、scope、四眼、quorum、RUNNING/租约、审批参数保密与事件语义全部由服务端既有实现判定；客户端不自动批准，不缓存/持久化 token，不改变失败码或重试策略。`ToolApprovalView` 类型声明加入 v0.55 的 `approvalsReceived`/`requiredApprovals`。
- 无服务端/协议/DB/schema 改动，无新 HTTP 路由；不提供审批 UI/Web Component 面板或可访问性验收。

## 验证

- `node embed-sdk/test/agentx-embed.test.mjs`：**5 tests / 0 fail**（新增审批测试验证 5 个 endpoint、Bearer、待办 query、`nextCursor` 解包、approve/reject 无 body、批量 JSON）。
- Node 总测试 9（SDK 5 + jsdom chat 2 + iframe 2），不进入 Maven 计数；默认 Maven **289 run / 285 pass / 4 skipped**，Docker PostgreSQL 16 **289/289** 未变（本轮仅客户端改动）。
