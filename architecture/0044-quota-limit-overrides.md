# ADR 0044：按主体覆盖配额上限

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0032](0032-run-rate-limits-and-token-quota.md)、[ADR 0037](0037-cost-quota.md)、[ADR 0043](0043-quota-usage-api.md)

## 背景

此前 `agentx.limits.*` 只有全局上限：所有租户/工作区/Agent/用户共用同样的 run-start、token 与成本配额，无法给高价值用户更高配额，也无法给某个租户/用户更低配额。v0.44 增加管理员静态配置的按主体上限覆盖，不改计数表、窗口或 API 形状。

## 决策

- 配置前缀 `agentx.limits` 新增 `overrides[]`（`QuotaLimitOverridesProperties`）。每条字段：
  - `tenant-id`、`workspace-id`、`agent-id`、`external-user-id`：任意一个或多个；空/缺省=不限制该维度，非空字段都必须等于服务端解析的 `QuotaScope` 对应字段（AND）。
  - `max-run-starts`、`max-tokens`、`max-cost`：至少设置一个；`null` 继承基础限额，0 关闭该配额，负数非法。字段名是 `max-*`，不是基础配置里的嵌套 `run-starts.max`。
- 每条覆盖的 scope 维度数和限额字段由 `QuotaLimitOverride` 校验：无 scope 维度、无 limit、空白或负值启动失败（`toOverrides()` 带索引的错误消息，不回显值）。
- 基础 `RunLimitPolicy` 的窗口（`window-seconds`/`window-hours`）不变，仍按 epoch 对齐并用于计数表 key；覆盖只替换上限。命名冲突/无效配置不做热加载。
- `RunQuotaService` 增加接受 `List<QuotaLimitOverride>` 的构造器（旧构造器行为不变）。`checkRunStart`、`recordTokens`、`recordCost` 与 `currentUsage` 都通过同一个 `effectivePolicy(scope)`：筛选 `matches(scope)` 的规则，按 `specificity()`（非空 scope 维度数）降序稳定排序，取第一条；未命中用基础 policy。`policy()` 仍返回基础 policy（测试/诊断用途），服务里不用于判定。
- 现有配额表不改 schema（仍 V8，无新迁移）：同一 scope 的计数只一个 key；覆盖判定在内存中生效。`GET /v1/limits/current` 的 `limit` 返回生效值，`used`、窗口与基础窗口一致。
- 只在配额执行/读取时读取静态 provider 列表；不增加 HTTP 管理端点、请求字段、事件或数据库表。覆盖条目从管理员本地配置/环境变量启动时绑定，修改需重启。

## 边界与安全

- 覆盖匹配必须使用服务端从 embed token/run 得到的四字段 `QuotaScope`；绝不能从请求体、模型参数、查询参数获得 scope 或覆盖 ID。
- 不能修改窗口长度/对齐、不能改变持久 key 的 scope 组成，不能放宽已有 token/cost/run-start 执行顺序或错误文案。
- 无角色/权限例外：覆盖只改变数值上限；既有认证/授权、read-only/write 审批、策略与审计规则不变。
- 没有“按租户/用户的管理 API”、动态加载、配额预留、历史窗口或重置；例如基础 token 覆盖一个用户的 `max-tokens` 只影响该用户，其他用户仍按基础值。

## 测试

- core `RunQuotaServiceTest`：维度更具体的用户覆盖优先；未指定 limit 继承基础；窗口保持基础（token 窗口结束时间不变）；覆盖使 run-start、token、cost 的起始 429 生效；未匹配租户用基础值；`currentUsage` 返回生效 limit。
- server `QuotaLimitOverridesPropertiesTest`：Binder 绑定 nullable scope/limit 字段、`specificity()`；无 scope、无 limit、空白 scope、负 token/成本启动校验失败。
- server `RunLimitApiTest`：通过启动参数配置 `tenant-limit-override`（run-starts 2/token 5/cost 0.10）；GET usage 看到覆盖上限，`tokens:6` run 以 token quota 失败并保留 usage，随后 start 429；不匹配租户仍 10/25/0。
- 默认 `mvn test`：**268 个测试，264 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 实库：**268 个测试，268 通过 / 0 failures / 0 errors / 0 skipped**（`-HostPort 55441`，一次性容器已清理）。
