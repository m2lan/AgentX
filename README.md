# AgentX Platform

一个从零搭建的、可嵌入任意系统、通过连接器接入业务系统的 Agent 平台。

它不依赖工作区里的 ERP 模块、`agent-standalone` 或 Spring AI 运行时。当前目录中的代码是一条独立的平台基线：**服务优先、同一内核、自托管与托管同源**。

> 当前状态：**v0.2（可运行纵切 + JDBC 持久化）**。真实模型运行时、异步流式事件、连接器和嵌入组件尚未实现，详见[当前边界](#当前边界)。

## 已经成立的基础

- Java 17、Spring Boot 4.1 的独立服务，启动不依赖 RuoYi 或其他宿主。
- `agentx-protocol` 与内部实现分离，公共响应不暴露 Spring、Spring AI 或 AgentScope 类型。
- 多租户模型从第一条请求开始生效：`tenant + workspace + externalUserId + agent`。
- 会话、运行和事件通过 JDBC 落库；run 状态迁移与对应事件在同一事务中提交，事件序号受 run 行锁保护。
- 默认提供本地 H2 文件数据库；已接入 PostgreSQL 驱动和生产配置入口。
- 宿主机后端使用管理员凭据换取短时 embed token；浏览器只持有短时代币，不接触长期管理员密钥。
- 会话、运行和事件均校验归属；他人的资源返回 `404`，不泄露存在性。
- 统一的 `agentx-core` 处理会话、运行状态、事件记录和运行时端口；HTTP 只是适配器。
- 一个只用于打通链路的 `EchoAgentRuntime`，没有模拟流式输出、没有伪装成 LLM。
- 27 个测试覆盖令牌、过期、篡改、跨用户访问、运行状态机、并发终结、数据库持久化、服务重启后的数据恢复。

## 当前边界

这个版本刻意没有实现的，不要误用为生产能力：

- **没有真实模型/Agent 运行时**：`agentx.runtime=echo` 只回显输入；没有调用模型，更没有 AgentScope 适配器。
- **数据库实现只实际验证了 H2**：本地/自测可持久化；PostgreSQL 驱动和同一份可移植 DDL 已接入，但还没有对真实 PostgreSQL 实例做验收。
- **没有版本化迁移**：当前是可重复执行的 `schema.sql` 初始化，不等于完整的数据库升级/回滚体系。
- **同步运行**：`POST .../runs` 等运行时完成后返回最终结果和已记录事件；没有 SSE/WebSocket、取消、审批恢复。
- **没有连接器**：尚未提供 OpenAPI、MCP 或定制连接器 SDK。
- **没有嵌入 UI/SDK**：目前只有 HTTP API。
- **没有 OIDC/SSO、权限角色管理、配额、限流、CORS 配置、计费**。
- **测试引擎**：受当前可验证工具链约束，测试使用 JUnit 5.11.4 和显式 Spring 启动方式；不依赖 `spring-boot-starter-test` 的 JUnit 6 集成。后续可在正常联网 CI 上升级。

## 目录

```text
agentx-platform/
├── agentx-protocol/   公共 wire contract；无框架依赖
├── agentx-core/       租户上下文、会话、运行、事件、运行时端口
├── agentx-persistence-jdbc/  JDBC 存储适配器、事务化 RunStore 与 schema
├── agentx-server/     Spring MVC HTTP 适配器与开发用运行时
├── architecture/      平台决策、边界和公共 API 说明
├── AGENTS.md          本子项目的开发约束
└── pom.xml            独立 Maven reactor
```

模块依赖只能指向内侧：

```text
agentx-server ──► agentx-persistence-jdbc ──► agentx-core ──► agentx-protocol
      │                                            ▲
      └────────────────────────────────────────────┘
```

`agentx-core` 不导入 Spring，也不导入任何模型/运行时框架。AgentScope 或后续数据库适配器只能实现 `agentx-core` 中的端口，不能进入公共协议。

## 本地运行

要求 Java 17+、Maven 3.9+。

```powershell
cd agentx-platform
$env:AGENTX_SIGNING_SECRET = "<replace-with-a-random-secret-of-at-least-32-bytes>"
$env:AGENTX_ADMIN_KEY = "<replace-with-a-random-admin-key-of-at-least-24-characters>"

mvn -pl agentx-server -am package -DskipTests
java -jar agentx-server\target\agentx-server-0.2.0-SNAPSHOT.jar
```

服务默认监听 `8080`，可用 `AGENTX_PORT` 覆盖。没有配置密钥时服务会启动失败，这是有意的：不要在生产使用默认 secret。

默认使用 `./data/agentx` 下的 H2 文件数据库，首次启动会自动执行 `db/agentx-schema.sql`，无需单独安装数据库。**H2 只用于本地开发和测试，不应作为生产存储。** 生产部署应把以下三项指向 PostgreSQL：

```powershell
$env:AGENTX_DB_URL = "jdbc:postgresql://<host>:5432/agentx"
$env:AGENTX_DB_USER = "<db-user>"
$env:AGENTX_DB_PASSWORD = "<db-password>"
```

同一镜像/同一代码只改变这些部署配置。当前 PostgreSQL 路径尚未在本次环境完成实测，因此上线前必须补真实实例验收。

### 获取嵌入凭据

宿主**后端**调用 token 签发接口。这里的 `X-AgentX-Admin-Key` 是当前基线的引导管理员凭据，生产环境应改为平台操作员身份/授权体系。

```bash
curl -X POST http://localhost:8080/v1/embed-tokens \
  -H "X-AgentX-Admin-Key: $AGENTX_ADMIN_KEY" \
  -H "Content-Type: application/json" \
  -d '{"tenantId":"tenant-a","workspaceId":"workspace-1","externalUserId":"alice","agentId":"agent-1","ttlSeconds":900}'
```

响应中的 `token` 交给嵌入端或受信任的浏览器组件使用，TTL 为 30–3600 秒；长期管理员密钥不能发送给浏览器。

### 创建会话并发起一次运行

```bash
# 假设 TOKEN 是上一步返回的 token
curl -X POST http://localhost:8080/v1/sessions \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"title":"第一个会话","context":{"page":"customer:42"}}'

curl -X POST http://localhost:8080/v1/sessions/<sessionId>/runs \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"message":"hello"}'

curl http://localhost:8080/v1/runs/<runId>/events \
  -H "Authorization: Bearer $TOKEN"
```

当前 `agentx.runtime=echo` 的回复是 `AgentX echo: hello`，仅用于证明链路。完整接口语义见 [architecture/API.md](architecture/API.md)。

## 测试

```powershell
cd agentx-platform
mvn test

# 只跑核心
mvn -pl agentx-core -am test
```

本次搭建在受限离线环境中通过本地 Maven 缓存完成了完整构建和测试，结果为 **27 tests / 0 failures / 0 errors**。正常联网环境使用标准 Maven 即可，不需要特殊配置。

## 设计起点

详细决策见 [architecture/0001-foundation.md](architecture/0001-foundation.md)。四条不可破坏的规则：

1. **服务优先，薄嵌入**：独立服务是主形态；后续的 iframe/Web Component/JS SDK 只是接入方式。
2. **同一内核，两种部署**：自托管与托管不 fork 代码；差异只在配置、控制面和基础设施组合。
3. **公共协议稳定，框架可替换**：运行时、持久化、模型供应商都藏在端口后面。
4. **授权在工具执行前完成**：模型可以提出动作，但不能决定权限；宿主不能靠隐藏 URL 充当访问控制。

## 下一步顺序

按价值与风险排序，而不是按技术热度：

1. **异步运行与真正事件流**：run 状态机、SSE 历史回放+实时订阅、取消、超时、幂等提交；避免当前每个 delta 一次事务的开销。
2. **补生产基础设施**：真实 PostgreSQL 验收、版本化数据库迁移、审批与幂等存储；Redis 只做缓存或分发。
3. **AgentScope 运行时适配器**：固定稳定版、只实现 `AgentRuntime` 端口，先跑对照评测，不暴露其内部事件类型。
4. **连接器 SDK**：先接一个真实业务系统，再实现 OpenAPI 和 MCP 适配；工具能力须有权限、影响范围和确认策略。
5. **嵌入体验**：iframe 或 Web Component，短时 token；再由无头 API 验证第二个不同技术栈的宿主。

在这些完成前，不增加多 Agent、代码沙箱、语音、计费或连接器市场。
