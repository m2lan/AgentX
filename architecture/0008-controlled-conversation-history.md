# ADR 0008：受控的会话历史上下文

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0005](0005-agentscope-runtime-adapter.md)

## 背景

v0.7 每轮 run 只把当前输入交给运行时，AgentScope 每次创建新 `ReActAgent`，所以模型看不到同一会话之前的对话。把 Agent 实例或 AgentScope 的会话状态常驻在内存，既会带来多实例一致性问题，也可能让租户之间串状态。需要一种可持久化、可审计、可预算的上下文入口。

## 决策

### 1. 平台自有历史消息类型

核心新增 `ConversationRole`（`USER`、`ASSISTANT`）和 `ConversationTurn(role, text)`。`RuntimeRequest` 增加不可变的 `history` 列表，旧构造器保持兼容（空历史）。历史只包含平台类型，AgentScope `Msg` 只在适配器内构造。

历史是每轮 run 开始时**快照**放入请求，不依赖运行时读取数据库，也不修改先前存下的事件。

### 2. 历史只取当前会话的已成功 run

`RunStore.recentSucceededRuns(sessionId, excludeRunId, completedBefore, limit)` 只返回：

- 与当前 run 属于同一 session；
- 排除当前 run；
- `status=SUCCEEDED` 且 `reply` 非空；
- `completed_at` 严格早于当前 run 的 `created_at`。

最后一条规则使并发时后创建、后来完成的 run 不会倒灌进当前 run 的历史。当前 run 在创建时仍是 queued，之前已完成的成功 run 才符合条件；失败、已取消、租约过期、正在运行的 run 不贡献历史。

查询按 `created_at DESC, completed_at DESC, run_id DESC` 返回，最多取策略允许的轮数；服务再反转成从旧到新的消息顺序。JSON 里每个成功 run 只贡献两条：用户原输入和助手最终回复。

### 3. 有界窗口

`ConversationHistoryPolicy` 默认：

```text
maxRuns  = 10        # 成功 run（交换）数，不是消息数
maxChars = 32000     # 每个交换只计算 input.length() + reply.length()
```

通过 `agentx.history.max-runs` / `agentx.history.max-chars`（环境变量 `AGENTX_HISTORY_MAX_RUNS` / `AGENTX_HISTORY_MAX_CHARS`）配置。两个值均可为 0 以关闭历史；服务校验范围为 runs 0..1000、chars 0..1,000,000。

从最新成功交换开始向旧取。若下一个交换会超过剩余字符预算，立即停止：**不跳过该交换去拿更旧的，不截断单条消息**。因此历史始终是连续的最新区间；最新一轮过大时可能没有历史。字符预算不是 token 计数，也不包含 system prompt、工具 Schema 或当前输入。

### 4. AgentScope 映射但不保留 Agent 状态

AgentScope 适配器把历史 `USER` / `ASSISTANT` 文本转换为 `UserMessage` / `AssistantMessage`，然后追加当前 `UserMessage`，通过 `streamEvents(List<Msg>, context)` 传入。每个 run 仍然创建新 `ReActAgent`；不向 AgentScope 持久化内存状态，不跨租户、跨用户或跨 run 共享 Agent。

历史不包含当前 run 的文本 delta、工具调用、工具参数/结果、思考块、系统提示或失败回复。多轮对话的可见最终回复足够作为下一轮上下文；未来若需重放工具轨迹，必须另行设计事件到模型的适配与权限。

### 5. 隔离与信任边界

- 历史查询限定为当前 run 的 session，session 归属仍由 token 主体校验；当前 run 的租户、用户、agent 快照不变。
- 历史文本来自用户输入和模型输出，仍然不可信；它不携带新的执行权限，工具 provider 与工具参数校验不因历史而放宽。
- `RuntimeRequest.history` 是内部端口数据，不新增公共 HTTP 字段；run 事件与回复仍只通过既有 API 返回。
- 这是会话内上下文，不是长期用户记忆、RAG 或跨会话知识库。

## 验证

- 核心新增 5 个测试：成功历史按时间顺序；失败/取消 run 被排除；历史按 session 隔离；max runs 截断；max chars 连续窗口；当前 run 创建后完成的并发 run 不倒灌。核心测试总数 31。
- JDBC 新增“最近成功 run”测试：会话/状态过滤、倒序、排除当前 run、limit、completedBefore 边界；同时更新的查询覆盖 H2 内存实测。
- AgentScope 新增假模型测试：历史被映射为 USER/ASSISTANT 消息并置于当前输入之前；同一 runtime 的下一轮没有旧历史被隐式保留。
- 全量 **75 tests / 0 failures / 0 errors**。

## 已知限制

1. 只有最近文本窗口；无 tokenizer/token 预算、摘要、压缩、RAG 或长期记忆，历史较长时可能触发模型上下文超限。
2. 没有历史删除/编辑 API、会话分支或每用户策略；只有全局配置。敏感内容会随历史再次发送给模型供应商。
3. 每轮最多 1,000 个成功 run、1,000,000 字符的硬上限；容量与多租户成本仍需运营控制。
4. 没有工具调用轨迹重放；上一轮的只读工具结果不进入下一轮历史。
5. 只包含同一会话；用户跨会话或跨 Agent 不共享历史，这是有意的隔离。
6. 历史按应用时钟中的 `created_at` / `completed_at` 判断先后；在多实例严重时钟漂移时顺序不可靠，仍建议时钟同步。
7. 本轮没有 schema 变更；版本化数据库迁移仍未实现。
