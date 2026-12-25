# ADR 0053：审计 SIEM 自动调度与持久游标

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0045](0045-audit-siem-webhook.md)、[ADR 0020](0020-audit-query-filters-and-cursor.md)

## 背景

v0.45 只提供 auditor 手动 `POST /v1/audit/tool-calls/deliver`，靠调用方用公开降序 cursor 续传。自动增量投递需要相反的升序扫描和跨重启的持久游标；直接复用公开降序游标会漏掉新事件。v0.53 增加可选的进程内调度器和 V9 `agentx_audit_siem_cursor`，不改变公开审计/导出/手动投递契约。

## 决策

- **配置**：扩展 `AuditSiemProperties` 的嵌套 `schedule`：`enabled`（默认 false）、`tenant-id`/`workspace-id`/`agent-id`（启用时必填，1..128 字符）、`interval-ms`（1000..86400000，默认 60000）。启用外 `agentx.audit.siem.enabled=true` 必须成立；否则不创建外层配置/bean。非法 scope 或 interval 启动失败；默认不创建 scheduler。
- **读取顺序**：新增 core `ToolCallAuditForwardStore`（`findToolCallsAscending`）和 `ToolCallAuditForwardService.page(principal, cursorToken, maxRows)`。`JdbcAuditStore` 实现升序 keyset：`(occurred_at > ? OR (occurred_at = ? AND sequence > ?) OR (occurred_at = ? AND sequence = ? AND run_id > ?)) ORDER BY occurred_at ASC, sequence ASC, run_id ASC LIMIT ?`。仅使用 scope tenant/workspace/agent（来自配置的服务主体），只读三个工具生命周期事件；公开审计 API 的 DESC cursor、过滤与 `toolName` 精确过滤语义不变。首次启用 cursor 为空，从最早已存事件逐页追赶。
- **服务主体**：每次 tick 构造只含 `auditor` 角色的 `Principal`（tenantId/workspaceId/agentId 来自管理员配置，externalUserId=`agentx-siem`，scope=`siem-scheduler`，过期时间 1h）；不接受请求/模型/客户端提供的 scope。maxRows 复用 `agentx.audit.siem.max-rows`（1..5000）。
- **只发送一次/成功后提交**：`AuditSiemDeliveryService.deliverPage(items)` 抽出既有 JSONL/固定 webhook 投递（同一 URL/bearer/timeout、不重定向、固定 500 错误），`deliver` 手动路径复用。调度器只有在 webhook 成功后，才把该页最后一条 `(occurredAt, sequence, runId)` 按既有 `ToolCallAuditCursor` 格式编码并 `complete` 到 V9 表；空页不发请求。失败/异常保留旧 cursor 并释放租约，下一 tick 自动重试。HTTP 成功到 cursor 提交之间崩溃可能重复（**至少一次**，非 exactly-once）；接收端需去重。
- **单租约**：`AuditSiemCursorStore`/`JdbcAuditSiemCursorStore` 仅一行 `id='default'`。`tryClaim` 先幂等 INSERT 该行，再用条件 `UPDATE ... WHERE id='default' AND (locked_by IS NULL OR locked_until IS NULL OR locked_until <= now)` 争用租约；租约时长 `max(2×interval, request-timeout-ms+5000)`。`complete` 只允许 owner 且 `locked_until > now` 时更新 cursor 并清锁；`release` 只在 owner 匹配时清锁且不改 cursor。租约过期/提交失败会记录并可能重复，不声称严格一次。
- **调度器**：`AuditSiemScheduler` 是 daemon 单线程 `ScheduledExecutorService` 的 `scheduleWithFixedDelay`；clock 固定于测试，`runOnce()` 可测试；`start` 幂等，`close` 关闭。异常只记录类名安全日志，不打印 webhook body/token/audit 行。没有死信队列、回退/重放/重试计数 API、from/to 过滤调度、延迟/积压指标或 Prometheus 路由。
- **schema V9**：追加 `V9__audit_siem_delivery_cursor.sql` 的 `agentx_audit_siem_cursor(id PK, cursor_token, updated_at, locked_by, locked_until)`；`JdbcSchemaMigrator` 登记第 9 步、`CURRENT_VERSION=9`，保留既有 V8 升级路径。手动 `POST /v1/audit/tool-calls/deliver` 不读取/推进调度 cursor，可能与调度重叠。

## 验证

- `AuditSiemSchedulerTest`（2）：真实 loopback webhook、内存 forward/cursor store；验证分页、失败时旧 cursor 与下一 tick 重试、新事件追加、空 tick、其他 owner 持租约跳过。
- `JdbcAuditSiemCursorStoreTest`（2）：H2 升序 scope/keyset 分页；单租约、持久 cursor、条件 `complete`、release、跨 owner 行为。
- `AuditSiemPropertiesTest`（3）添加 schedule scope/interval/lease 校验；`SchemaMigrationTest`（10）添加 V8→V9 升级及 cursor 表；原有 `AuditSiemDeliveryServiceTest`/`AuditSiemApiTest` 保持通过。
- 默认 `mvn test`：**283 run / 279 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**283/283 通过**（`-HostPort 55445`，一次性容器已清理）。备份恢复演练也在 V9 下重跑：schema 版本 9、11 个 AgentX 表行数一致（`agentx_audit_siem_cursor=0`）。
