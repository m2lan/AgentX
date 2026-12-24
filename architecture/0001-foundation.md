# ADR 0001：平台基础与边界

- 状态：Accepted
- 日期：2026-12-23
- 范围：新建的独立 `agentx-platform`，不迁移旧实现

## 背景

目标产品是可嵌入任意系统、可连接业务系统的通用 Agent 平台，而不是 ERP 的一个功能模块。产品采用服务优先的形态，同一内核同时服务自托管与托管部署。

旧项目中的代码说明了业务可行性和若干风险，但本工程不引用其模块、数据模型或 Spring AI 装配。这里从公共协议、租户边界和运行生命周期开始。

## 决策

### 1. 服务优先，Starter 不是主形态

平台的主交付物是可独立运行的服务。宿主通过 iframe/Web Component 或 HTTP/事件 API 接入；JVM Starter 将来只能作为薄适配器，复用同一协议和内核，不能维护另一份 Agent 循环。

自托管与托管使用同一份服务和同一个内核。区别在于控制面、部署拓扑和运维配置，不是代码分支。租户和工作区因此从第一版就出现在令牌、会话和运行中，即使首期只有一组值。

### 2. 公共协议与实现分离

`agentx-protocol` 只包含 wire contract。不得把 Spring AI 的 `ChatResponse`、AgentScope 的事件类或某家模型 SDK 的对象放到这里。

`/v1` 下的 JSON 字段可以增加，删除或改变语义需要版本升级。错误响应使用稳定的 `code` 和可读的 `message`。运行时和连接器的内部事件要先转换，再进入公共事件。

当前对外的运行事件类型：

- `run.queued`
- `run.started`
- `message.delta`
- `run.completed`
- `run.failed`

事件序号在一个 run 内严格递增。事件日志是审计/恢复所需的数据，不等同于展示给人的聊天历史。

### 3. 授权不等于提示词

嵌入端只拿到宿主后端签发的短时、仅 `embed` 范围的 token。token 绑定租户、工作区、宿主中的外部用户 ID 和 Agent。当前管理员 API 用单独的服务器端密钥，只用于换取 token。

会话和运行属于签发时的主体。读取别人的会话或运行返回 `404`；即使拥有同一租户中的 Agent 使用权限，也不能读取另一个用户的会话。工具调用将来必须在执行前由服务端重新校验权限，模型返回的函数名和参数不构成授权。

这里的 token 是平台内部实现（HMAC-SHA256 签名的 v1 格式），不是 OAuth/OIDC。生产身份集成和密钥轮换必须在上线前实现。

### 4. 运行时是可替换引擎

`agentx-core` 定义 `AgentRuntime` 端口，只输出平台自己的 `RuntimeOutput`。AgentScope、Spring AI 或别的执行引擎通过独立适配模块接入。

默认是 `EchoAgentRuntime`，由 `agentx.runtime=echo` 激活，用于验证链路。它不声称是 Agent，也不模拟模型流式输出。可选的 `agentx.runtime=agentscope` 使用 `agentx-runtime-agentscope` 中的 AgentScope Java 2.0.5 ReActAgent 适配器，通过 DashScope 模型产生真实文本增量；详见 [ADR 0005](0005-agentscope-runtime-adapter.md)。

引入 AgentScope 时不得把它的状态模型、事件类型和权限对象直接扩散到 API。先验证真实流程，再决定适配器细节。运行时无法响应、超时或无输出时，run 进入失败状态并记录 `run.failed`，不让调用方得到伪成功。

### 5. 同步 v0 与异步目标

v0.2 的 `POST /v1/sessions/{id}/runs` 在请求线程内同步等待结果。v0.3 已把启动运行与订阅事件分开：启动只入队，worker 异步推进，SSE 回放并订阅事件，支持取消和幂等启动，详见 [ADR 0003](0003-async-runs-and-event-streams.md)。在具备真实增量事件之前，仍不把字符串切片当作流式输出。

### 6. 存储通过端口，JDBC 是当前实现

`SessionRepository`、`RunStore` 是可替换端口。`agentx-persistence-jdbc` 提供 JDBC 实现：本地默认用 SQLite 文件数据库（H2 只用于内存测试），PostgreSQL 驱动与配置入口已接入。内存实现只用于核心单元测试。

run 状态迁移与对应事件在同一事务中提交，带 version 的条件更新保护并发迁移，事件序号由该 run 的写锁保护，详见 [ADR 0002](0002-persistence-and-run-state.md)。启动 schema 由 [ADR 0010](0010-versioned-schema-migrations.md) 的版本化迁移管理。仍需在真实 PostgreSQL 实例上验收，并补备份/恢复演练与审批存储。Redis 可作为缓存、锁或分发，不作为唯一真相；进程内 `ThreadLocal` 不作为请求上下文的唯一来源。

### 7. 连接器是平台的一等功能，但不在第一刀里假装完成

后续连接器 SDK 要声明稳定能力 ID、版本、输入输出 schema、权限、数据范围、动作影响、是否需确认和幂等语义。OpenAPI 与 MCP 是接入通道，不是无条件信任来源：不能把所有端点自动暴露给模型。

内网连接器需要“主动出站”部署模式；这会影响任务协议和租户级连接器实例的数据模型。该能力可以后置实现，但设计不能假设所有系统都在公网可达。

## 当前实现约束

| 约束 | 当前选择 | 生产前处理 |
|---|---|---|
| 运行时 | Echo 默认；AgentScope 2.0.5 适配器可选（假模型已验证，未在线验收） | 真实模型评测、工具、预算与可观测性 |
| 状态存储 | JDBC；SQLite 已验证，启动时版本化迁移到 schema v4；PostgreSQL 配置已接入但未实测 | 真实 PostgreSQL 验收、备份恢复与迁移回滚演练 |
| 事件交付 | SSE 回放/轮询订阅、取消；租约/心跳与过期回收 | 分发优化、吞吐、显式重试 |
| 凭证 | 静态签发密钥/管理员密钥 | 密钥管理、轮换、OIDC、备份 |
| 工具 | 平台只读/写工具契约 + 每 run 授权 provider + AgentScope 桥接 + HTTP GET 连接器 + 写调用持久化审批门禁（默认无工具） | OpenAPI/MCP、写连接器、独立审批人/角色、委托凭据、幂等/补偿、取消 |
| 会话上下文 | 同一会话最近成功 run 的文本窗口；默认 10 轮 / 32,000 字符，按字符预算 | token 预算、摘要/长期记忆、历史管理 API |
| 运行用量 | 每次模型调用的 `model.usage` token 事件；可选每 run 总 token 上限，超限失败 | 价格/成本、租户配额、监控告警、调用前 token 预算 |
| 嵌入端 | 无 | iframe/Web Component/JS SDK、CORS |
| 多实例 | 共享数据库下的领取/幂等/租约已支持 | 重试策略、时钟基准、分发优化 |

## 明确不做

- 不复制旧的 `AgentChatServiceImpl`，也不让新核心依赖 RuoYi 或 `agent-standalone`。
- 不在测试或公共接口中直接暴露 Spring AI / AgentScope 类型。
- 不先做多 Agent、代码沙箱、语音、计费或连接器市场。
- 不承诺“所有系统零配置接入”；承诺新增系统不需要修改运行时或公共协议。

## 后续 ADR

1. 连接器扩展（OpenAPI/MCP）、凭据委托与权限、写操作强治理（独立审批人、幂等、补偿）。
2. 事件写入吞吐、工具取消与运行时中断、成本/配额/监控、上下文 token 预算。
3. 生产 PostgreSQL 验收、备份/回滚与可观测性。
4. 嵌入协议与宿主 SDK。
