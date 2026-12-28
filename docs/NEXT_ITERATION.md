# 下一轮开发计划｜工程验收与 Agent 管理控制台

2026-12-28 · v0.299 已实现并纳入统一验收 · 基线 `868e41e` · [返回路线图](ROADMAP.md)

**本轮要交付两件可演示的成果。** 开发者能用一条命令验证本次构建并定位失败。管理员能在独立控制台创建一个 Agent，绑定已授权的只读工具，发布后发起调试，查看实际使用的版本和运行事件。

先完成第一阶段的验收入口和规则，再按第三阶段的依赖开发。无需等待 wl95、真实外部 MCP 或在线模型。下方新增命令、目录和接口均为计划，勾选任务前须有对应实现与验收证据。

## 1. 交付顺序与工作量

| 里程碑 | 任务 | 预计人日 | 演示结果 |
| --- | --- | ---: | --- |
| A · 工程基线 | AX-001～003 | 3 | 同一次构建可重复验收，能识别缺失环境和失败用例 |
| B · 管理入口与数据 | AX-005～007 | 6 | 管理员登录后可创建和保存草稿，重启后仍可读取 |
| C · 发布与调试 | AX-008、011～013 | 6 | 发布配置、绑定工具、发起对话、查看版本与事件 |
| D · 审批入口与整体验收 | AX-014～015 | 3 | 受限审批页面与完整演示用例进入统一验收 |

共估 **18 人日**，含上述测试和联调，按一个人顺序投入约 4 个工作周。估算假设采用本地试点管理员身份、单个预配置模型和现有连接器。完成 B 后根据认证与数据库迁移的实际工作量重新估算。若需分批交付，先完成 A～C，D 单独验收。

沿用原任务编号。原 AX-008 的页面与调试拆分为 AX-008、012、013。AX-004、009 属于第二阶段 ERP 接入，AX-010 属于第四阶段审批恢复与对账，本轮保留待办。编号不代表执行顺序。

## 2. 第一阶段 · 工程整理与自动化验收

### A · 先完成验收入口

- [x] **AX-001 · 发布与记录规则，0.5 人日。** 约定功能与修复按发布节奏更新版本。纯复验不改 POM，不追加复验型 ADR。README 放运行入口与当前限制，AGENTS.md 保留开发约束，CHANGELOG 记录发布变化，ADR 记录设计取舍，运行报告留在构建产物中。保留历史记录和有效链接。
- [x] **AX-002 · 统一验收脚本，2 人日。** 新增 `scripts/verify-all.ps1`，按下表调用现有脚本。检查 Java 17、Maven、Node 22 及所选环境依赖，允许传入 Maven settings 和本地仓库路径。在 `embed-sdk` 增加标准测试与类型检查命令，锁定依赖。覆盖成功、子命令失败、依赖缺失和旧 JAR 干扰四个脚本测试。
- [x] **AX-003 · 开发入口和报告，0.5 人日。** 更新 README 快速开始、测试与排错入口。生成 `target/verification/<run>/report.json` 和 Markdown 摘要，报告标识提交、工作区是否有变更、版本、环境、JAR 路径与摘要、各步骤耗时和结果。检查报告无令牌、凭据、业务正文或原始工具参数。用干净检出验证说明能复现。

| 拟新增命令 | 必跑范围 | 通过条件 |
| --- | --- | --- |
| `./scripts/verify-all.ps1 -Profile Local` | Maven package 含默认测试、SDK 单测与类型检查、Node 宿主。控制台落地后加入前端单测、类型检查和构建 | 仅允许明确列出的 PostgreSQL 专项用例在默认套件中跳过，并列出原因 |
| `./scripts/verify-all.ps1 -Profile Full` | Local 加 PostgreSQL 16、官方 MCP SDK 本地对端、管理观测、Edge/Chrome、控制台端到端验收 | 实库用例全部执行，所有必跑步骤通过。缺环境标记为阻塞并返回非零退出码 |

复用 [PostgreSQL](../scripts/verify-postgres.ps1)、[MCP SDK](../scripts/verify-mcp-sdk-acceptance.ps1)、[Node 宿主](../scripts/verify-embed-sdk-acceptance.ps1)、[管理观测](../scripts/verify-admin-observability.ps1)与[浏览器矩阵](../scripts/verify-browser-embed-acceptance-matrix.ps1)脚本。只打包一次，依赖 JAR 的脚本显式传入同一 `-ServerJar`，校验路径和摘要。实库与 MCP 脚本按同一提交运行 Maven 专项测试，独立记录结果。备份恢复演练和真实外部服务验证仍单列，不由 Full 推断通过。

**A 的退出条件**为连续运行两次不修改受版本控制的文件。人为令一个子步骤失败，入口返回非零，摘要指明失败步骤且清理本次启动的临时资源。首次基线对照为 Maven 325 通过、4 项实库跳过，Node 25 通过。后续以实际用例清单判定，避免将数量写死。

## 3. 第三阶段 · Agent 配置与控制台 MVP

### B · 管理员能安全地保存草稿

- [x] **AX-005 · 定义数据和访问契约，1 人日。** 确认管理员会话、租户与工作区边界、草稿、不可变发布版本、只读工具绑定和 Run 版本引用。先写接口示例、状态变化及兼容测试清单。约定相同 Agent 标识可在不同租户独立存在。
- [x] **AX-006 · 实现配置服务与 JDBC 存储，3 人日，依赖 AX-005。** 在 `protocol` 定义 DTO，`core` 提供领域服务和存储端口，`persistence-jdbc` 增加向前迁移，`server` 暴露受控管理接口。支持分页列表、创建、读取、草稿更新、发布及版本查询。保存带修订号，过期写入返回 409，发布在一个事务内完成。覆盖 SQLite 重启、PostgreSQL 并发与迁移升级。
- [x] **AX-007 · 管理认证与控制台骨架，2 人日，依赖 AX-005。** 新建 `agentx-console/`，建议 Vue 3、TypeScript、Vite、Element Plus。由服务端验证试点管理员身份并建立同源会话，默认关闭试点入口。实现登录、注销、受保护路由、工作台和创建草稿表单。检查会话过期、跨站写请求、越权和注销后重放。前端产物、存储和请求头均不得出现长期 Admin Key。

**建议契约**采用服务端会话确定可管理的租户及工作区。管理路由与现有 `/v1/admin/**` 的服务器密钥认证分开，前端使用同源受限接口，服务端按权限调用应用服务。禁止将管理接口做成可转发任意路径的代理。会话 Cookie 使用 HttpOnly、SameSite，HTTPS 部署启用 Secure，写请求校验 CSRF。无身份返回 401，无功能权限返回 403，未知或越界资源返回 404。

| 拟新增的管理路由 | 行为 |
| --- | --- |
| `GET /console/api/agents`、`POST /console/api/agents` | 当前作用域分页列表、创建草稿 |
| `GET /console/api/agents/{agentId}`、`PUT /console/api/agents/{agentId}/draft` | 详情、按修订号保存草稿 |
| `POST /console/api/agents/{agentId}/publish`、`GET /console/api/agents/{agentId}/versions` | 校验绑定后发布不可变版本、查看历史 |

草稿包含名称、描述、系统提示词、服务端模型配置引用、只读工具名集合和修订号。模型端点、密钥和敏感请求头由服务端提供。首版可只提供一个模型选项。发布后编辑产生新草稿，旧版本保留。回退通过复制旧版本到草稿并重新发布完成。记录操作者、时间和版本，日志不记录提示词正文。

### C · 发布配置真正进入运行链路

- [x] **AX-008 · Agent 页面，1.5 人日，依赖 AX-006、007，工具选择联调依赖 AX-012。** 完成列表、详情、提示词编辑、工具选择、发布确认、版本历史与冲突提示。展示草稿和已发布版本的区别。验收双窗口同时编辑、刷新恢复、空列表与请求失败。
- [x] **AX-011 · 运行时接入发布版本，2.5 人日，依赖 AX-006。** Run 入队时固定已发布版本，Worker 按版本读取配置，经核心端口传入运行时。保留原有幂等、租约、状态与事件事务。明确区分旧版未托管 Agent 和已托管但未发布的 Agent，后者禁止回退到全局配置。旧 Run 和原有宿主经过兼容测试。
- [x] **AX-012 · 工作台与连接器目录，1 人日，依赖 AX-007。** 展示已授权的健康摘要及 HTTP、MCP 只读目录，支持名称搜索、来源、读写标识和只读工具绑定。未配置工具时显示空状态。禁用连接器、工具被移除或权限收窄时拒绝调用。全局管理数据仅对明确授权的管理员可见。
- [x] **AX-013 · 调试对话与运行详情，1 人日，依赖 AX-008、011、012。** 使用受限调试身份和现有 SDK 发起会话、发送、取消、回放事件。显示 Run 标识、已发布版本、状态和工具生命周期。列表仅展示当前调试主体有权查看的 Run。用可控测试模型验证实际收到的提示词和工具集合，Echo 仅验证链路。

**C 的关键验收**为暂停领取任务，发布 A 的第 1 版并提交 Run，再发布第 2 版并恢复 Worker。旧 Run 仍用第 1 版，新 Run 用第 2 版，重放旧幂等请求仍返回原 Run。另建 B 并并发运行，A、B 的提示词和工具不能串用。绑定为空时无工具；绑定列表与当前授权取交集，发布后被撤销的工具不能继续调用。

### D · 审批入口与整体验收

- [x] **AX-014 · 受限审批页面，1.5 人日，依赖 AX-007、013。** 复用 SDK 展示待办、授权详情、投票数、批准和拒绝。使用独立的拥有者或审批人身份，平台管理员不自动获得审批权。只用本地合成写工具及合成数据验证，Agent 编辑器仍只允许绑定只读工具。没有合适身份时隐藏入口并由服务端拒绝。
- [x] **AX-015 · 端到端回归与交付，1.5 人日，依赖 A～C、AX-014。** 将前端类型检查、构建、组件测试和浏览器关键路径纳入统一验收。提交本地启动说明、脱敏示例配置、故障排查和本次报告位置。仅在所有必跑项通过后标记交付。

### 复用清单

| 页面 | 已有接口或能力 | 本轮补充 |
| --- | --- | --- |
| 工作台 | `GET /v1/admin/health`、`GET /v1/admin/metrics` | 按管理员权限裁剪摘要，禁止浏览器直连密钥接口 |
| Agent 管理 | 已有 `agentId` 和主体作用域 | 新增定义、版本、绑定、发布和实际运行选择 |
| 连接器 | `GET /v1/admin/connectors/http/catalog`、`GET /v1/admin/connectors/mcp/tools` | 受限目录和只读绑定，暂不在线编辑地址与凭据 |
| 调试与运行 | `GET /v1/runs`、Run 详情、事件及 SSE、取消 | 展示受控版本信息，复用 SDK 的取消、分页与错误处理 |
| 审批 | `listPendingApprovals`、`getApproval`、`approve`、`reject` | 当前审批人视图、决定理由、冲突后刷新 |

## 4. 本轮验收清单

| 验收场景 | 预期结果 | 证据 |
| --- | --- | --- |
| 重复构建、旧 JAR 干扰、缺少 Docker | 选择本轮产物，Full 缺必需环境返回阻塞，不能伪报成功 | 脚本测试、两份验收摘要 |
| 伪造工作区、越权读取、普通用户调用管理接口 | 无法访问其他主体的数据或获得管理员能力 | HTTP 集成测试 |
| 保存草稿、并发发布、重启、回退 | 数据保留，旧修订冲突，已发布版本不被覆盖 | SQLite 与 PostgreSQL 测试 |
| 多 Agent 并发、排队期间发布、幂等重放 | 运行配置与版本准确，授权只能收窄，旧宿主仍可用 | 核心单测及运行时集成测试 |
| 调试、取消、断线回放、错误展示 | 事件有序、终态一致，公共事件及日志无密钥和原始工具数据 | 浏览器端到端测试与日志检查 |
| 独立审批、拒绝和重复批准 | 开启独立审批时本人不能自批，拒绝零调用，同一批准只触发一次合成写入 | 审批集成测试与合成工具计数 |

**本轮范围之外**包括真实 ERP 联调、在线编辑连接器凭据、完整 RBAC 与单点登录、跨重启审批恢复、真实业务写入、RAG 和生产部署。审批演示只证明现有决定流程可用，不能据此开放生产写操作。

**启动顺序**为 AX-001 → AX-002 → AX-003 → AX-005。先用历史多 JAR 和缺依赖场景证明验收入口可靠，再确定配置契约。每项完成后在本页勾选，并附实现提交或验收报告引用。

## 本轮实现与验收证据（v0.299）

- **AX-001～003**：版本 `0.299.0-SNAPSHOT` 与 CHANGELOG 已更新；设计取舍见 [ADR 0299](../architecture/0299-agent-configuration-and-console.md)。`scripts/verify-all.ps1`、`scripts/verify-all.tests.ps1` 和报告在 `target/verification/<run>/report.json`、`summary.md`；脚本自测通过 4 项（成功+旧 JAR 干扰、子命令失败、缺 Node/缺 Docker 阻塞、Full 接线）。**干净 worktree 复现**（提交 `b129a9b`、无 node_modules/target/dist）：Local 全部 10 步通过（含两次 `npm ci`），报告已复制到 `target/verification/20261228-094926-9ea67c48-clean-worktree/report.json`，`workspaceDirty=false`。README 已记录 Local/Full、Maven settings/本地仓库、Node 路径、报告字段与排错；报告只含环境版本/布尔、JAR 路径/SHA-256、步骤结果，不含令牌、凭据、提示词或工具参数。
- **AX-005/006**：核心服务/端口见 `agentx-core/.../core/agent/` 与 `ManagedAgentReadOnlyTools`；JDBC 实现 `JdbcAgentDefinitionStore`；V13 迁移 `V13__managed_agent_configuration.sql`。测试：`AgentServiceTest`、`JdbcAgentDefinitionStoreTest`（SQLite 重启、过期修订、并发发布、keyset 列表）、`SchemaMigrationTest`（V12→V13）和 `PostgresJdbcAcceptanceTest.concurrentAgentPublishOnPostgresCreatesOneImmutableVersion`。
- **AX-007/008/012/013/014**：接口与控制器见 `ConsoleAuthController`、`ConsoleAgentController`、`ConsoleWorkspaceController`、`ConsoleAcceptanceController`（默认关闭）；会话/CSRF 见 `ConsoleSessionService`；前端见 `agentx-console/`。测试：`ConsoleApiTest`（401/403/409/404、CSRF/跨站、越权、调试 token、独立审批身份、固定版本与幂等重放）、`ConsoleSessionServiceTest`（会话过期/注销/两种身份隔离）、`agentx-console` Vitest 13 项（冲突保留本地编辑、发布确认、空列表/请求失败、空工具目录、审批理由/冲突刷新、CSRF 请求头）；真实浏览器 `verify-console-acceptance.ps1` 已通过登录、空列表、创建、目录绑定、发布 v1/v2、双窗口冲突、固定版本调试、取消、刷新回放、独立审批拒绝/批准和注销重放（见 `target/console-acceptance-harness.log` 与统一验收报告）。
- **AX-011**：`RunServiceAgentVersionTest` 覆盖入队固定版本、排队后发布、幂等重放、未托管旧宿主兼容、已托管未发布失败关闭、版本缺失不回退以及工具绑定交集；`ConsoleApiTest` 通过真实 HTTP 验证 `RunView.agentVersion` 在发布 v4 后旧 Run 仍为 v3、新 Run 为 v4；`verify-console-acceptance.ps1` 用 `agentx.runtime=contract` 验证实际提示词摘要与工具集合。
- **AX-015**：`verify-all.ps1 -Profile Local` 纳入 Maven 默认测试、SDK 单测/类型检查/Node 宿主、控制台单测/类型检查/构建；`-Profile Full` 追加 PostgreSQL 16、官方 MCP SDK 本地对端、管理观测、Edge/Chrome 浏览器矩阵与控制台端到端。**最终 Full 验收在提交 `b129a9b` 的干净工作区通过**（退出码 0，报告 `target/verification/20261228-094534-69c59b39/report.json`/`summary.md`，全部 13 个步骤 passed，PostgreSQL 349/349、0 skipped，`workspaceDirty=false`，脱敏检查通过）。本地脚本自测 `verify-all.tests.ps1` 覆盖成功/旧 JAR 干扰、子命令失败、缺依赖与缺 Docker 阻塞、Full 接线；真实外部 MCP/业务系统与在线模型验收仍按运行手册单列，不由该报告推断。
- **缺 Docker 阻塞证据**：在同一实现上以 `-Profile Full -DockerCommand <不可用路径>` 运行，报告 `target/verification/20261228-094945-30cf059b/report.json` / `summary.md` 状态为 `blocked`、退出码 2、失败步骤 `dependency-check`，未伪报成功。
