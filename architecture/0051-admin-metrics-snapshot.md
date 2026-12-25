# ADR 0051：管理运维指标快照

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0028](0028-tool-call-audit-summary.md)、[ADR 0043](0043-quota-usage-api.md)

## 背景

平台已有多条按主体查询的配额/审计接口，但宿主要确认整体运行情况时需要分别访问多个资源。v0.51 提供 admin-key-only 的只读聚合快照，便于值班/容量观察；它不是时间序列系统、告警、计费对账或 Prometheus 端点。

## 决策

- 新增 core `RuntimeMetricsSnapshot`/`RuntimeMetricsStore` 与 persistence `JdbcRuntimeMetricsStore`；`PlatformConfiguration` 注册使用 JdbcTemplate 的只读实现。`AdminMetricsController` 映射为 `RuntimeMetricsView`，要求有效 `X-AgentX-Admin-Key`（无 admin key 401；浏览器 CORS 不开该 header；不用 embed token）。
- `GET /v1/admin/metrics` 返回：
  - `runsByStatus`：`agentx_run.status` 分组计数（key 小写）；
  - `approvalsByStatus`：`agentx_tool_approval.status` 分组计数（key 小写）；
  - `toolEventsByType`：仅 `tool.call.started/completed/failed` 的聚合计数；
  - `sessions`：session 行数；
  - `runStartsUsedTotal` / `tokensUsedTotal`：`agentx_quota_window` 中 `kind='run-start'`/`'tokens'` 的所有保留窗口行 `used_count` 求和；
  - `costUsedByCurrency`：`agentx_cost_window` 按 `currency` 的 `used_cost` 求和（所有保留窗口行，BigDecimal）；
  - `quotaWindowRows`、`oauthConnections`、`oauthStateRows`、`generatedAt`。
- 只执行有界聚合查询，不返回用户 ID、事件行、工具参数/结果、模型文本、token 或审计细节；没有历史时间桶、速率、Prometheus 文本、告警推送、计费对账或分页。累计值依赖窗口行不自动清理，不是严格时间范围统计。
- 不新增表/迁移/事件/路由权限放宽；无 `audit` 或配额 endpoint 的语义变化。

## 测试

- `JdbcRuntimeMetricsStoreTest`（H2 + V1–V8 迁移 + 跨表 INSERT）：验证 run/审批/工具事件聚合、session 数、run-start/token 求和、按币种成本求和、配额/OAuth 行数和排除非工具事件。
- `AdminMetricsControllerTest`：无/错误 admin key 401；admin key 返回快照字段与 `generatedAt`。
- 默认 `mvn test`：**277 个测试，273 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**277/277 通过**（`-HostPort 55444`，一次性容器已清理）。
