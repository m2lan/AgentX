# ADR 0037：成本配额

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0032](0032-run-rate-limits-and-token-quota.md)、[ADR 0036](0036-model-cost-estimation.md)

## 背景

v0.34 已有管理员价格表与 `model.cost` 估算事件，但配额仍只有 token 数量与 run-start 次数：一个主体可以持续产生高单价模型调用的估算成本而不受限。v0.36 在既有固定窗口配额体系上增加按**主体 + 币种 + 固定窗口**的估算成本配额，使用同一份 `model.cost.totalCost`，不新增价格来源，也不把估算当作账单。

## 决策

### 1. 配置与检查顺序

```yaml
agentx:
  cost:
    currency: USD            # v0.34；成本配额按此币种维度计数
    models: { ... }
  limits:
    cost:
      max: 0                 # 非负 BigDecimal，0 关闭（默认）
      window-hours: 24
```

- `RunLimitPolicy` 增加 `maxCost`（非负 `BigDecimal`，默认 0）和 `costWindow`（正 `Duration`）；保留四参构造器以兼容 v0.30 的调用方（等价 `maxCost=0`、`costWindow=24h`）。`RunQuotaService` 增加 `costCurrency` 构造参数（默认 `USD`，必须 3 位字母），Spring 绑定取 `ModelCostEstimator.currency()`，客户端请求/模型参数不能指定币种或上限。`agentx.limits.cost.max`、`agentx.limits.cost.window-hours` 可直接由环境变量 `AGENTX_LIMITS_COST_MAX` / `AGENTX_LIMITS_COST_WINDOW_HOURS` 覆盖。
- `checkRunStart` 的顺序保持：message/session 与幂等键重放（不消耗额度）→ token 配额 → **成本配额**（当前窗口 `costUsed >= maxCost` 返回 429 `Run cost quota exceeded`）→ run-start 计数。被 token 或成本配额拒绝的请求不消耗 run-start 计数、不创建 run；非法 message/session 仍不进入任何配额检查。
- 窗口按 `floor(nowMillis / windowMillis) * windowMillis` 与 token/run-start 独立；窗口表的币种是主键一部分，`agentx.cost.currency` 修改后旧行不清零/不换算（需评估或清理）。

### 2. 记录与失败时机

- 只有 `model.usage` 已被接受、`model.cost` 成功追加（即模型在管理员价格表中有单价）时才调用 `RunQuotaService.recordCost(scope, cost.get().totalCost())`；没有价格/没有成本事件的调用不消耗成本配额，也不会凭空估算。
- 每条 `model.usage` 同时执行 `recordTokens` 与 `recordCost`（两者都记账后才判断超限）。任一超过上限：现在两种超限同时发生时优先返回 `Run token quota exceeded`（既有错误语义），否则 `Run cost quota exceeded`；两者都会保留已写入的 usage 与 cost 事件及当前部分回复。`recordCost` 用严格 `used > max` 判定；起始检查用 `>= max` 拒绝。
- 成本配额不改变 v0.34 的估算公式/字段、token 配额、单 run token budget、审批、工具权限或访问策略；没有成本预留，多个已开始 run 可并行把窗口成本推过上限，后续各自失败。已经发生的模型费用不会被撤销。

### 3. 持久化

`V7__cost_quota_windows.sql`（`JdbcSchemaMigrator` 登记为版本 7、`CURRENT_VERSION=7`）追加：

```sql
CREATE TABLE agentx_cost_window (
    tenant_id VARCHAR(128) NOT NULL,
    workspace_id VARCHAR(128) NOT NULL,
    agent_id VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(128) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    window_start BIGINT NOT NULL,
    used_cost DECIMAL(38,12) NOT NULL,
    PRIMARY KEY (tenant_id, workspace_id, agent_id, external_user_id, currency, window_start),
    CONSTRAINT chk_agentx_cost_window_used CHECK (used_cost >= 0)
);
```

- `QuotaStore` 增加 `costUsed` / `addCost`；`InMemoryQuotaStore` 用按币种 key 的 `AtomicReference<BigDecimal>`；`JdbcQuotaStore` 先 `UPDATE ... SET used_cost = used_cost + ?`，0 行时 INSERT，唯一键冲突后重试 UPDATE，使用与 token/run-start 相同的跨实例原子模式，不依赖特定方言的 upsert/JSON/行锁。
- 没有新 HTTP 路由、事件类型、事件字段或 `RunView` 字段；错误仍用既有 429 与固定安全文案。窗口行不自动清理；无配额查询/重置 API、货币换算、账单或成本告警。

## 非目标与限制

- 不是供应商账单/发票/费用系统：成本来自管理员价格表的估算（无缓存折扣/分时/阶梯/税/汇率）；价格表缺失时成本配额无法约束该模型。
- 只有主体级全局成本上限；没有按租户/用户的差异化费用策略、成本预留、成本预算预测、告警或跨实例共享 wallet。
- 不清理旧成本窗口，不改价格/成本事件语义，不新增费用 API；不修改 v0.34 的 `model.cost` 输出字段。
- 未重跑 PostgreSQL 实库验收（本机 Docker 引擎仍不可用）；V7 只用 H2/SQLite 迁移测试和 H2 并发计数测试验证。迁移只追加，未改 V1–V6。

## 验证

- `RunQuotaServiceTest` 新增 1 个（并扩展 disabled 测试）：成本窗口按币种/窗口独立累加、起始检查 `>=` 返回 429 `Run cost quota exceeded`、事件后严格 `>` 标记超限、零成本不计数、其他主体/币种/下一窗口隔离。
- `RunServiceTest` 新增 1 个：两次已接受 usage 各追加 `model.cost` 后累计成本越过上限，run 以固定 `Run cost quota exceeded` 失败、保留两个 usage/两个 cost 事件及部分回复；随后该主体 start 被 429 拒绝。
- `JdbcQuotaStoreTest` 新增 1 个：BigDecimal 成本累加、币种/主体/窗口隔离、零成本幂等、8 线程并发无丢失更新。
- `SchemaMigrationTest` 扩展：全新库与 schema 5→7 升级都创建 `agentx_cost_window`，版本为 7；既有 V6 quota 表仍存在。
- 全量 `mvn test`：**257 个测试，253 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收跳过）；基线 v0.35 为 254。schema 版本升为 7。
