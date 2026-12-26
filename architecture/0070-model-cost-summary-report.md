# ADR 0070：模型成本汇总查询

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0034](0034-model-cost-events.md)、[ADR 0051](0051-runtime-metrics-snapshot.md)

## 背景

已有 `model.cost` 事件和 `agentx_cost_window` 配额累计，但只有全库/币种总成本快照，运维无法按模型和时间窗查看成本用于供应商账单核对。v0.70 添加只读有界汇总。

## 决策

- core `ModelCostSummaryStore.summarize(Instant from, Instant to)`；JDBC `JdbcModelCostSummaryStore` 只从 `agentx_run_event` 选 `type='model.cost'` 且 `occurred_at >= from AND < to` 的 `data_json`，用 ObjectMapper 解析已有 `ModelCost` 记录，按 `(modelName,currency)`（TreeMap 排序）聚合 events、输入/输出 token、inputCost、outputCost、totalCost，另汇总 `totalByCurrency`。
- 最多读取 100001 行：若 > `MAX_EVENTS=100000`，`truncated=true`；`ModelCostReportingService` 必须返回 400 要求收窄，不返回截断的不完整数据。
- `GET /v1/admin/costs/summary?from=&to=`（仅 `X-AgentX-Admin-Key`，不开放 CORS）：`from`/`to` 必填 UTC ISO-8601 instant，`[from,to)`，反序/非法/超过 31 天返回 400。返回 `ModelCostReportView(from,to,events,models[],totalByCurrency)`。
- 只读、无 schema 迁移、无新增事件、不改变累计成本/配额/成本事件；不返回用户/run/prompt/结果/参数/事件原文。不是供应商账单/发票/汇率/用户级归因；仍需人工与供应商对账资料核对。

## 验证

- `JdbcModelCostSummaryStoreTest`：窗口内 3 个 `model.cost` 聚合为 2 个 `(model,currency)` 组，排除窗口外事件，验证 token/cost/合计；`ModelCostReportingServiceTest`：admin-only、from/to 格式/反向/超 31 天/缺失拒绝、返回视图映射。
- 默认 `mvn test`：**301 run / 297 pass / 0 failures / 0 errors / 4 skipped**；PostgreSQL 16 **301/301**（`-HostPort 55459`，容器已清理）。
