# AgentX Platform 项目评估与开发路线图

评估日期 2026-12-28（更新 2026-12-29）· 阶段一、阶段三 MVP 与阶段四核心（v0.300 + P2 加固）已完成

**阶段一（工程验收）、阶段三（Agent 管理控制台 MVP）与阶段四核心（写执行台账与核销、跨重启恢复原型、多模型路由、多账号角色/持久会话审计、策略版本与 Agent 归档）已交付并通过 Full 验收。** 历史归档：[v0.299](iterations/v0.299-engineering-and-console.md) · [v0.300](iterations/v0.300-phase4-governance.md)。因 `wl95` 测试环境尚未就绪，阶段二暂跳过；下一轮主线推进 **M0（OpenAI 兼容模型/Embedding/Rerank + Durable 审批 TTL 过期调度）与阶段五（借鉴 WeKnora 思路的权限隔离知识库与混合检索 RAG）**。正式可指派任务清单见 [下一轮开发计划](NEXT_ITERATION.md)。

## 1. 项目定位与架构

AgentX Platform 是可独立部署的通用 Agent 服务。宿主通过 HTTP、SSE、JS SDK、Web Component 或 iframe 接入，自托管和托管部署共用内核。`wl95` 和 `wl95-admin-ui` 可作为未来的首个业务试点。平台与工作区的 `agent-standalone`、Spring AI、RuoYi 保持独立，不复制宿主的类、表或装配逻辑。

当前技术基线为 Java 17、Spring Boot 4.1.0、AgentScope 2.0.5。本地默认 Echo 和 SQLite，真实模型按配置启用，生产数据库目标为 PostgreSQL。

| 模块 | 已有职责 | 后续开发应保持的边界 |
| --- | --- | --- |
| [agentx-protocol](../agentx-protocol/) | 对外请求、响应、事件 | 保持 `/v1` 兼容，公共类型不含框架对象 |
| [agentx-core](../agentx-core/) | 会话、Run、工具、审批、配额、审计等领域服务和端口 | 业务规则集中在核心，不依赖 Spring、HTTP 或模型 SDK |
| [agentx-server](../agentx-server/) | 认证、REST、SSE、Worker、配置装配 | 从认证主体解析作用域，提交 Run 只入队 |
| [agentx-persistence-jdbc](../agentx-persistence-jdbc/) | JDBC 存储、迁移、租约与事件 | 状态迁移和对应事件同事务提交，执行写入校验 Worker 与有效租约 |
| [agentx-runtime-agentscope](../agentx-runtime-agentscope/) | 每轮新建 ReActAgent，转换模型及工具事件 | 不跨 Run 复用会话状态，不公开模型内部消息 |
| [agentx-connector-http](../agentx-connector-http/) / [agentx-connector-mcp](../agentx-connector-mcp/) | HTTP、OpenAPI、MCP 工具映射 | 保留显式白名单、身份委派、资源级授权和写审批 |
| [embed-sdk](../embed-sdk/) | JS 客户端、聊天组件、iframe、类型声明 | 宿主只使用短时、受限身份，长期管理员凭据留在服务端 |

一次请求从宿主身份换取短时令牌开始。创建会话后，服务端将 Run 入队。Worker 领取并续租，运行时按主体取得工具，写调用先申请审批。平台将增量、工具生命周期和终态写入事件日志，客户端通过 SSE 订阅或按序号回放。设计依据见[架构起点](../architecture/0001-foundation.md)、[异步运行](../architecture/0003-async-runs-and-event-streams.md)和[租约恢复](../architecture/0004-run-leases-and-recovery.md)。

## 2. 能力与缺口

| 领域 | 当前可用 | 下一项需要验证的能力 |
| --- | --- | --- |
| 运行与会话 | 异步执行、流式输出、取消、幂等启动、查询与分页 | 同一部署中不同 Agent 独立配置，排队后版本稳定 |
| 模型与上下文 | Echo、AgentScope、最近成功轮次的有界文本历史 | 模型配置引用、知识检索、引用来源和上下文预算 |
| 工具与凭据 | HTTP 读写、OpenAPI 导入、MCP 白名单与刷新、OAuth 与凭据委派 | 外部系统按资源授权、真实 OAuth 和 MCP 对端验证 |
| 权限 | 多租户作用域、角色目录、规则过滤、策略模拟 | 管理员身份、角色绑定、策略版本与变更记录 |
| 审批与执行 | 独立审批、多人票数、批量决定、历史、幂等键传递 | 跨重启挂起、执行结果核对、业务端去重 |
| 运营与交付 | 健康检查、指标、审计、告警、成本估算、备份恢复脚本 | 管理控制台、统一验收报告、压测和迁移演练 |
| 嵌入体验 | SDK、组件、iframe、Edge 和 Chrome 冒烟验证 | 审批交互、跨浏览器引擎、严格 CSP 与可访问性 |

### 当前证据

| 验证 | 结果 | 适用范围 |
| --- | --- | --- |
| 2026-12-28 本地 Maven 离线测试 | 329 项，325 通过，0 失败，4 跳过 | 未设置 PostgreSQL 测试 URL，跳过两个实库测试类的 4 个用例 |
| 同次 Node 22.13.1 测试 | 25/25 通过 | SDK、聊天组件、iframe 配置与宿主辅助方法，使用本机回环服务 |
| 仓库历史验证 | PostgreSQL 16 全量 329/329、备份恢复、真实 qwen-plus 与本地官方 MCP SDK 工具调用、Edge 和 Chrome 冒烟通过 | 各项来自不同批次，两个浏览器同属 Chromium。详见[验收手册](../architecture/0035-acceptance-runbook.md) |
| 外部依赖 | 真实业务系统、外部 MCP 和真实 OAuth 提供商尚待验收 | 需要测试端点、最小权限账号和可核对的测试资源 |

## 3. 优先级依据

1. **重复验收消耗开发时间。** 从 `1a58a9e` 之后到评估基线的 24 次提交主要更新记录和 POM。比如 [0298](../architecture/0298-current-tree-package.md) 记录的打包产物是 0.297，浏览器证据来自 0.294。统一验收需要同时标识提交、构建产物和测试范围。
2. **管理 API 缺少操作入口。** 已有健康、指标、工具目录和审批接口，可先复用。当前[运行时装配](../agentx-server/src/main/java/com/agentx/platform/server/config/AgentScopeRuntimeConfiguration.java)在启动时读取模型与系统提示词。[运行请求](../agentx-core/src/main/java/com/agentx/platform/core/runtime/RuntimeRequest.java)携带 Agent 身份，尚缺已发布配置版本。控制台必须证明配置真正影响执行。
3. **权限模拟无法替代真实授权。** [策略模拟接口](../agentx-server/src/main/java/com/agentx/platform/server/web/ConnectorAccessPolicyAdminController.java)只评估策略规则。实际工具还受连接器白名单、主体范围、审批和上游资源权限约束。控制台不得通过绑定工具扩大权限。
4. **审批和外部写入有两种不同的恢复问题。** [审批服务](../agentx-core/src/main/java/com/agentx/platform/core/approval/ToolApprovalService.java)等待期间释放执行槽位，仍依赖进程内轮询，默认期限为 120 秒。[运行时](../agentx-runtime-agentscope/src/main/java/com/agentx/platform/runtime/agentscope/AgentScopeRuntime.java)在批准后以 `approvalId` 作为幂等键。上游可能已写入而回执丢失。两种情况分别需要持久化续执行设计与业务对账，不能自动重跑失联 Run。
5. **真实接入需要独立证据。** 本地协议测试能够验证接口兼容性。业务侧还需验证数据隔离、权限、正确性及重复请求的实际效果。

## 4. 六阶段路线图

阶段编号沿用原规划，表格按建议推进顺序排列。工作量为初步人日估计，按可用环境和接口已就绪估算，不含外部等待时间。里程碑编号与 Maven 版本分开管理。

| 阶段 | 优先级与估算 | 核心交付 | 退出条件 |
| --- | --- | --- | --- |
| **一 · 工程整理与自动化验收** | P0，2～3 人日 | 单一入口、可分层运行的测试、构建标识、发布与文档规则 | 同一提交可复验，失败、跳过、阻塞可区分，复验无需改版本 |
| **三 · Agent 管理与控制台 MVP** | P0，10～15 人日 | 管理员访问、Agent 配置发布、工作台、工具目录、调试与运行、审批入口 | 可创建、发布并验证两个不同配置的 Agent，权限和运行版本可追踪 |
| 二 · 真实业务试点 | P0，5～8 人日 | 候选宿主 wl95、用户委派、两个只读工具、一个测试环境审批写工具 | 跨租户和资源越权被拒，实测写入数量与上游记录一致 |
| 四 · 企业权限与写操作治理 | P0，12～20 人日 | RBAC、策略生命周期、审批恢复原型、执行台账与对账 | 通过重启、并发领取、超时丢回执演练，结果未知时不盲重试 |
| 五 · 知识库与上下文 | P1，10～15 人日 | 文档解析、分块、混合检索、引用、权限过滤、Agent 绑定 | 查询可追溯来源，未授权内容不进入检索结果或模型上下文 |
| 六 · 生产交付 | P1，8～12 人日 | 部署、监控、备份迁移、多实例、性能及嵌入体验 | 可重复部署与恢复，压测指标和跨引擎验收有记录 |

### 后续阶段的实施边界

- **业务试点**可选订单查询、库存查询、创建草稿，需先核实真实 API。宿主后端签发短时身份，前端复用聊天组件。未批准、拒绝或过期时上游写入为零，同一批准重复提交只产生一条记录。保留脱敏的 Run、审批和业务核对证据。正式开放业务写入前先完成第四阶段相关治理。
- **权限与恢复**逐步增加角色绑定、策略发布与回滚、OIDC、密钥轮换和变更审计。将审批决定与执行状态分开，区分待执行、执行中、成功、明确失败和结果未知。先验证可恢复的最小上下文，避免持久化模型思考内容或直接重放整个 Agent 循环。参考[审批等待设计](../architecture/0031-approval-wait-worker-slot-release.md)。
- **知识与运维**先做有权限隔离的知识问答，再评估摘要和长期记忆。测量逐条增量写入和 SSE 轮询成本，再决定是否批量写入或引入 PostgreSQL 通知。补齐告警投递失败处理、SIEM 重放、成本对账、迁移演练及 iframe 沙箱验证。

多 Agent、可视化工作流、代码沙箱、语音、计费和连接器市场暂不进入本轮。正式发布前再依据试点数据和生产验收结果评估范围。
