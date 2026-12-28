# ADR 0229：README 当前边界同步

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0228](0228-windows-edge-chrome-smoke-matrix.md)、[ADR 0227](0227-list-events-page-cursor-validation.md)

## 背景

v0.204 后新增的 CORS exposed header（run event next-after、approval vote next-cursor）、v0.211 `getApproval`、v0.217–v0.221 自动翻页迭代器、v0.224/0.226/0.227 cursor 保护、v0.228 双浏览器 smoke 结果尚未同步 README 的“当前边界”段落，旧文字仍称没有跨浏览器矩阵/未列新头。

## 决策

- CORS 边界补 `X-AgentX-Run-Event-Next-After`（v0.204）与 `X-AgentX-Approval-Vote-Next-Cursor`（v0.207），保持不使用 `*`、不开放 admin header/credentials 的表述。
- 嵌入体验边界补 `getApproval`、全部自动翻页迭代器及 cursor 循环/数值校验；把“跨浏览器矩阵”改为准确边界：已有 Windows Edge 159 + Chrome 159 双浏览器 smoke（含 `a11ySemantics` 与 CDP AX tree 基础检查），仍无 Firefox/Safari/移动端、严格 iframe sandbox/CSP、完整 UI 皮肤/审批面板或完整可访问性验收。
- 仅 README/文档/版本；不改代码/测试/API/DB。

## 验证

- 阅读当前 `WebCorsConfiguration` 暴露头列表（Audit/Approval/ApprovalVote/Session/Run/RunEvent 六个）与 v0.217–v0.228 已完成证据后同步文档；无新测试运行，沿用 v0.227 Node **25/25**/tsc 0、v0.225 Maven **329/325/4 skipped**、PostgreSQL 16 **329/329**（端口 55526）；v0.228 Edge/Chrome 两份完整 smoke 日志保持通过。
