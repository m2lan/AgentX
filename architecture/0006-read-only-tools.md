# ADR 0006：只读工具契约与 AgentScope 工具调用桥

- 状态：Accepted
- 日期：2026-12-23
- 前置：[ADR 0001](0001-foundation.md)、[ADR 0005](0005-agentscope-runtime-adapter.md)

> v0.7 补充：已有配置化的 HTTP GET 只读连接器实现，见 [ADR 0007](0007-http-read-only-connector.md)。下文“没有内置连接器”保留为 v0.6 当时的状态；仍没有 OpenAPI/MCP、写工具或委托凭据。

## 背景

v0.5 的 AgentScope 运行时只能产生文本，模型无法读取业务系统。要“打通系统”，模型需要能调用工具；但写操作涉及人工确认、业务影响、幂等和补偿。在没有这些治理前直接开放任意工具，会把模型输出变成未授权业务操作。

本轮先把工具调用链建立成平台自己的、可审计的只读路径。

## 决策

### 1. 只读能力由核心端口定义

`agentx-core` 新增：

- `ReadOnlyTool`：`descriptor()` 与 `invoke(ToolInvocation)`；
- `ToolDescriptor`：稳定的工具名、说明和 JSON Schema 输入；
- `ToolInvocation`：`callId`、工具名、参数副本、`ToolInvocationContext`；
- `ToolInvocationContext`：run、session、tenant、workspace、external user、agent；
- `ToolResult`：成功/失败及给模型的文本；
- `ReadOnlyToolProvider`：按已经认证的 `RuntimeRequest` 返回本次可用的工具。

工具名必须匹配 `[a-zA-Z][a-zA-Z0-9_-]{0,63}`，输入 Schema 必须是 JSON object。名称设计为模型提供方也可接受，不做运行时的有损改名。工具参数和结果不写入公共事件，工具输出传给模型；目前不需要把结果额外持久化。

### 2. 授权边界是每次 run 的 provider

`agentx-server` 的 `ObjectProvider<ReadOnlyToolProvider>` 在 `agentx.runtime=agentscope` 时注入；宿主可以提供恰好一个 provider Bean，没有时默认空工具集。Echo 运行时永远不调用工具。

provider **必须**基于认证后的 tenant/workspace/user/agent 过滤；模型不能通过参数、提示或工具名扩大工具集。工具自身还要做资源级归属校验：provider 允许“这个人能使用订单查询工具”，不等于“这个人能读任意订单”。

不提供“自动注册所有 Spring Bean 的工具”捷径；那会把某个系统的可调用能力自动暴露给所有主体。宿主若提供多个 provider 应自行聚合，Spring 不会猜测优先级。

### 3. AgentScope Toolkit 每个 run 单独组装

适配器为每次订阅重新创建 `ReActAgent` 和 `Toolkit`，只把 `toolsFor(request)` 返回的 `ReadOnlyTool` 包装为 AgentScope `AgentTool`：

- `isReadOnly()` 恒为 true；
- 名称、说明、输入 Schema 来自平台 `ToolDescriptor`；
- 工具执行在 `boundedElastic` 调度器上调用，避免阻塞 Reactor 事件线程；
- 调用上下文从认证后的 `RuntimeRequest` 构造，参数只从本次模型 tool-call 输入取得。

模型即使臆造未授权的工具名，也不会被执行；适配器只对白名单中的工具发出平台工具事件。AgentScope 的工具参数校验、工具结果消息和模型循环留在适配器内部。每个 run 的 Toolkit 不跨请求共享。

### 4. 工具异常和结果边界

- 工具抛出的运行时异常被适配器吸收为错误 `ToolResultBlock`，模型看到固定文本 `"Tool execution failed"`；日志只记录工具名、run id 和异常类名，不写参数、原始结果或异常 message。
- `ToolResult` 失败内容由工具作者提供，面向模型，不能包含密钥、堆栈或内部 URL；平台只保证长度上限 200,000 字符（超限按执行失败处理）。
- 工具失败不会直接把 run 置为失败。模型仍可解释失败、换用其他只读工具或给出最终回复；若最终没有回答文本，现有状态机仍使 run 失败。
- 不提供写工具。`ReadOnlyTool` 是接口契约，不是沙箱；平台无法证明一个实现没有副作用，代码审查和调用方的业务约束仍是必需。

### 5. 工具调用写入公开事件，但不泄露参数和结果

`RuntimeOutput` 新增 `ToolCallStarted`、`ToolCallCompleted`、`ToolCallFailed`。AgentScope 的 `ToolCallStartEvent` 与 `ToolResultEndEvent` 只对这些映射并过滤为已授权工具；`ToolResultState.SUCCESS` 映射 completed，其余状态映射 failed。未知工具或框架内部工具不进入公开事件。

`RunEvent` 增加 `Map<String,Object> data`，JDBC 新增 `agentx_run_event.data_json`。工具事件 `data` 只包含：

```json
{"toolCallId":"call_1","toolName":"lookup_customer"}
```

事件类型为 `tool.call.started`、`tool.call.completed`、`tool.call.failed`；失败事件公共 `error` 固定为 `"Tool call failed"`。参数和模型看到的原始工具结果从不进入事件表、SSE 或错误文案。

`RunService` 像处理文本 delta 一样，通过 `RunStore.appendToolEvent` 在租约 fencing 下逐条追加工具事件，递增 `version`，与租约写入处于同一事务。失去租约或已取消的 worker 不能继续追加工具生命周期事件。

## 验证

- 核心：工具 started/completed/failed 输出进入带 `data` 的事件，不污染 `reply`；工具失败可被模型解释后正常完成 run。
- JDBC：工具事件 JSON 往返、错误文案和工具名持久化、错误 worker 被租约拒绝。
- AgentScope 适配器 4 个新测试：真实 `ReActAgent` 的假模型工具循环、实际调用参数与认证上下文、工具异常脱敏、provider 按用户拒绝工具、重复工具名在执行前失败。
- HTTP/SSE：使用测试用 `AgentRuntime` 产出工具事件，验证 JSON 查询与 SSE 都输出公共 `data`，流在终态关闭。
- 全量 **56 tests / 0 failures / 0 errors**。

## 已知限制

1. **没有内置连接器**：本轮没有 HTTP、OpenAPI、MCP 或业务系统实现；宿主必须自行提供只读工具。
2. **没有写工具与审批**：没有人工确认、风险分级、幂等、补偿或过期审批。
3. **没有独立权限引擎**：授权依赖宿主 provider 和工具内部检查，没有可视化管理、审计角色或策略版本。
4. **没有强制取消或超时工具**：`RunService` 的总超时能取消事件订阅，但已经开始的同步只读工具请求可能继续完成；工具自身要设置连接/读取超时并保持只读。
5. **每个工具事件仍是一次数据库事务**；高频工具/大结果下的吞吐和审计扩展未验证。
6. **没有版本化数据库迁移**：`data_json` 是新列，旧本地 SQLite 文件必须重建；真实 PostgreSQL 上线前必须补迁移体系。
7. 没有 token/工具耗时、失败分类、调用计数、结果大小等运营指标；工具结果对模型是可信数据，防提示注入和最小化返回仍需由工具作者处理。
