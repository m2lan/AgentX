# ADR 0121：管理员应用信息端点

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0108](0108-admin-database-health.md)

## 背景

运维需要确认正在运行实例的版本、JVM 与启动时长，不应读取构建产物或暴露环境。v0.121 增加 admin-only 只读信息端点。

## 决策

- `GET /v1/admin/info` 仅接受 `X-AgentX-Admin-Key`（不开放 CORS，缺失/错误 401）。返回 `ApplicationInfoView{version,javaVersion,startedAt,uptimeSeconds,checkedAt}`：
  - `version` 来自控制器类 `Package.getImplementationVersion()`（打包 JAR 的 `Implementation-Version`），缺失/空白时固定 `unknown`；
  - `javaVersion` 来自只读 `java.version` 系统属性（缺失时 `unknown`）；
  - `startedAt` 为控制器实例创建时 `Clock.instant()`，`uptimeSeconds` 为 `max(0, Duration.between(startedAt, checkedAt).getSeconds())`，`checkedAt` 为请求时 `Clock.instant()`。
- 不返回 admin key、token、环境变量、文件路径、主机名、数据库或连接器配置；不写库、无新表/迁移/事件、无写操作/管理变更。`AdminApplicationInfoController` 公共构造器显式 `@Autowired`，包内构造器供确定性测试。
- 新增 `AdminApplicationInfoControllerTest` 覆盖版本/JVM/startedAt/uptime/checkedAt 和 401；不改既有端点语义。

## 验证

- 默认 `mvn test`：**324 run / 320 pass / 0 failures / 0 errors / 4 skipped**（新增 1 个测试），日志 `target/maven-test-v0121b.log`。
- Docker PostgreSQL 16 全量：**324/324**，`-HostPort 55483`，一次性容器已清理，日志 `target/postgres-acceptance-v0121.log`。Node 仍 **23** 测试；无 schema/迁移变更。
- 真实 `agentx-server-0.121.0-SNAPSHOT.jar` + 临时 SQLite 启动探测：`GET /v1/admin/info` 返回 `{"version":"0.121.0-SNAPSHOT","javaVersion":"17.0.10","startedAt":"...","uptimeSeconds":1,"checkedAt":"..."}`，证明 JAR manifest 版本在运行时可见；探测进程与临时 DB 已清理。
