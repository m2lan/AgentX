# ADR 0036：模型成本估算

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0009](0009-model-usage-and-token-budget.md)、[ADR 0032](0032-run-rate-limits-and-token-quota.md)

## 背景

v0.30 已有按主体固定窗口的 run-start 限流与 token 配额，`model.usage` 也保留了 provider 报告的 `inputTokens`/`outputTokens` 等数值，但平台没有任何价格信息，使用者只能看到 token 数而不能估计每次模型调用的成本。v0.34 用**管理员配置的价格表**给每个已接受的 usage 追加一条估算事件；这不是供应商账单、货币换算或费用控制，也不改变预算/配额的既有语义。

## 决策

### 1. 价格表配置

```yaml
agentx:
  cost:
    currency: USD                       # 3 位大写币种码，默认 USD
    models:
      qwen-plus:
        input-per-million-tokens: 0.8
        output-per-million-tokens: 2.0
```

- `ModelCostProperties`（`@ConfigurationProperties(prefix="agentx.cost")`）由 `PlatformConfiguration` 注册；`toEstimator()` 构造不可变 `ModelCostEstimator`。`currency` 在构造时 trim/转大写并要求 `^[A-Z]{3}$`；模型名为 map key（空白 key 拒绝），价格是 `BigDecimal` 且不得为负；标注了模型但缺 input 或 output 价格会以 `IllegalArgumentException` 启动失败，不把缺失单价当 0。
- 价格为**每百万 token**；模型名精确匹配 `model.usage.modelName`（不做大小写归一或模糊匹配）。没有配置的模型不产生成本事件——不能猜测 provider 价格。
- 价格表只来自管理员配置，无 DB 表、无价格生效时间、无 API、无运行时更新；改价需重启。`currency` 仅作为同一配置下的标签，平台不做任何汇率换算。

### 2. 计算与事件

`agentx-core` 新增 `pricing` 包：`ModelPrice`、`ModelPricing`（按模型名查找，missing→empty）、`ModelCost`（纯会计元数据记录）、`ModelCostEstimator`。

- 只对 provider 报告的两个字段计价：`inputTokens` 与 `outputTokens`。公式 `pricePerMillion * tokens / 1_000_000`，`RoundingMode.HALF_UP`，固定 12 位小数；`inputCost + outputCost = totalCost`。`cachedTokens`/`cacheCreationTokens`/`reasoningTokens`/`toolUsePromptTokens` 没有单独折扣或加价（它们可能与 input token 重叠，语义由 provider 决定），因此结果是估算；不支持缓存折扣、包月、分时价格、阶梯价、税费或赠金。
- `ModelCost.toEventData()` 只写 `modelCallId`、`modelName`、`currency`、`inputPerMillionTokens`、`outputPerMillionTokens`、`inputTokens`、`outputTokens`、`inputCost`、`outputCost`、`totalCost`；不含 prompt、回复、工具参数/结果、模型原始对象。
- `RunEventTypes.MODEL_COST = "model.cost"`。`RunStore` 新增 `appendModelCost(runId, workerId, cost, occurredAt)`；`InMemoryRunStore`/`JdbcRunStore` 与 `appendModelUsage` 一样在事务内先以 `workerId` 和有效租约条件 UPDATE run（否则 conflict），再追加事件。没有任何绕过租约的写法；没有新表或迁移（schema 仍 6）。
- `RunService.executeClaimed` 在 `appendModelUsage` 成功之后、token 配额 `recordTokens` 与单 run token budget 检查之前计算并追加 `model.cost`（`costEstimator` 为非空且模型有价格时）。事件顺序固定为 `model.usage` → `model.cost` → 后续 quota/budget 失败或最终 `run.completed`；若该 usage 触发配额/预算失败，已写入的 `model.cost` 仍保留。未配置价格或 estimator 为 null 时不追加、不改变任何其他事件。
- 成本事件是信息性的；不参与 `maxTotalTokens`、token quota、审批、权限、策略、工具选择或 run 状态决策。`ModelCost` 在构造时验证 token 非负和必填，`BigDecimal` 序列化由既有 ObjectMapper 处理（回读时数值保留其语义）。

### 3. 事件内容边界

`model.cost` 是平台估算，不是 provider 报告的“账单数据”；不能把它描述成准确费用/计费/发票。它只增加一个事件类型和字段，不新增 HTTP 路由、`RunView` 字段、SSE 定制、审计视图或公共 UI；既有读取 `GET /v1/runs/{runId}/events` / SSE 的客户端会收到该事件。事件中只含会计数值与模型调用标识（与 `model.usage` 同一调用 ID 关联）。

## 非目标与限制

- 没有供应商账单导入/对账、货币换算、价格生效时间/历史、地区/阶梯/缓存/推理差异化价格、免费额度、税费、折扣、发票或成本中心；没有在调用前估算价格或阻止费用超支。
- 没有按用户/租户成本配额/告警、成本聚合 API、价格管理 API/热更新或跨实例价格缓存同步。配额与限流仍是 v0.30 的 token 数量语义。
- 缺失 `model.usage` 的调用不会凭空估算；缺失价格的模型不会产生事件，且不会退回默认价格或零。price table 配置错误时启动 fail-fast，而不是运行时静默打折。
- 没有数据库迁移；v0.34 只追加事件类型和 store 方法，需保证所有 RunStore 实现同时实现并受租约 fencing 约束。未重跑 PostgreSQL 实库验收（本机无 Docker）。

## 验证

- `ModelCostEstimatorTest`（4 个）：1,000 input / 500 output、价格 0.8/2.0 → `0.0008`/`0.001`/`0.0018` 且 scale 12；1 token 的小额与 0 token 保持 scale；未知模型/null usage 不产生成本；负价/空白模型名/缺价格/非法币种失败。
- `RunServiceTest` 新增 2 个：有价格表时事件顺序为 `model.usage, model.cost` 且字段/估算正确、无 prompt 内容；未知模型不追加 `model.cost`。
- `JdbcPersistenceTest` 扩展既有 usage 测试：`appendModelCost` 在租约内写入 `model.cost`，错 worker 被拒绝，JSON 数值可回读、无 text/error。
- `ModelCostPropertiesTest`（2 个）：Spring Binder 绑定 `agentx.cost.currency` 与 `models.<name>.*`，成本估算生效；非法币种/缺少输出价/负价启动失败。
- 全量 `mvn test`：**254 个测试，250 通过 / 0 failures / 0 errors / 4 skipped**（4 个 PostgreSQL 实库验收被跳过）；基线 v0.33 为 246。没有数据库迁移，schema 版本保持 6。
