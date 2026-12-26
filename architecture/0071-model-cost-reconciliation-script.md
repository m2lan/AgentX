# ADR 0071：供应商结算 CSV 对账脚本

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0070](0070-model-cost-summary-report.md)

## 背景

v0.70 提供只读 model 成本汇总，但运维仍要手工对比供应商结算表。v0.71 添加只读 PowerShell 对账脚本，输出逐组差异和明确退出码；它是辅助核对，不是账单系统。

## 决策

- `scripts/reconcile-model-costs.ps1` 参数：`-BaseUrl`/`-From`/`-To` 调 admin `GET /v1/admin/costs/summary`，或 `-SummaryFile` 读取同一响应 JSON（离线/回归）；必填 `-InvoiceCsv`，容差 `-Tolerance` 默认 0.000001；admin key 从 `-AdminKey` 或 `AGENTX_ADMIN_KEY`（建议环境变量，不打印）。
- CSV 必须有 `modelName,currency,totalCost` 表头；空/负/非数字/重复 `(model,currency.upper)` 行 fail-fast；平台汇总和 invoice 按 modelName + uppercase currency 的 union 比较，缺失一方按 0，输出 OK/DIFF 及 platform/invoice/difference。全部 `|difference| <= Tolerance` → `RECONCILIATION PASSED` exit 0；否则 `RECONCILIATION FAILED` exit 1。
- 非 loopback BaseUrl 要求 https；脚本绝不打印 admin key；不修改平台成本/账本、不上传发票、不调用供应商 API、不自动换算汇率或解析供应商专属格式。`-SummaryFile` 只用于同一响应 JSON；不能代替真实供应商账单验证。

## 验证

- 使用 synthetic summary（m1/USD 0.09、m2/EUR 1.25）与同值 CSV（含币种小写/金额尾零）跑脚本：2 个 OK，`RECONCILIATION PASSED`，exit 0。
- 把 m1 invoice 改为 0.10：m1 DIFF (-0.01)、m2 OK，`RECONCILIATION FAILED: 1 differences`，exit 1；不打印密钥。
