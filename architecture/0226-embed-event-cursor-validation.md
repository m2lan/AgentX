# ADR 0226：SDK 事件 cursor 数值合法性校验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0204](0204-run-events-next-after.md)、[ADR 0224](0224-embed-cursor-cycle-protection.md)

## 背景

`iterateEvents` 把 `X-AgentX-Run-Event-Next-After` 转成 Number 后只检查 `nextAfter===null` 与 `nextAfter<=cursor`。若代理/错误服务端返回 `not-a-number`，Number 为 `NaN`；`NaN` 比较永远 false，会继续用 `after=NaN` 发请求，存在无限翻页风险；负数或小数也不应被视为合法 sequence 游标。

## 决策

- `iterateEvents` 在 `page.nextAfter !== null` 后要求：
  - `Number.isSafeInteger(page.nextAfter)` 为 true 且 `>= 0`；
  - 若已有 `after` cursor，则 `page.nextAfter > cursor`（保留严格递增要求）。
  否则抛既有固定 `Event pagination cursor did not advance`，且不更新 cursor/不继续请求。
- `iterateEvents` 的选项、正常翻页行为、错误文案、`.d.mts` 与服务端响应头不变；opaque cursor 迭代器继续使用 ADR 0224 的已见 Set。
- 扩展 Node guard 测试（Node 总 25）：mock events 响应头改为 `not-a-number`，调用 `iterateEvents('run_1',{after:0,pageSize:1})` 断言抛 `Event pagination cursor did not advance` 且期间只发 1 次请求。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0226-*.log`。
- 0.225 JAR 真实浏览器 smoke 复验 exit 0，完整输出 `target/browser-acceptance-v0226-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_c813514f48974ece8074327cd0a7689b`、`chatRun=run_3a0f5bae88a74df4bc4b3ca1f7de2180`、`iframeRun=run_67523a1c840443069ec34130b80730ee`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。无 Java 改动：当前树 Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
