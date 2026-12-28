# ADR 0227：listEventsPage 边界 cursor 数值校验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0226](0226-embed-event-cursor-validation.md)

## 背景

v0.226 只在 `iterateEvents` 内校验 `nextAfter`。直接调用 `listEventsPage` 的 host 仍会得到 `nextAfter: NaN`，若其自行循环仍可能无限请求。数值合法性应属于 page 结果契约，而非只属于迭代器。

## 决策

- `listEventsPage` 解析 `X-AgentX-Run-Event-Next-After` 后立即要求其非负安全整数（缺省为 null）；否则抛既有固定 `Event pagination cursor did not advance`，不返回 NaN cursor。
- `iterateEvents` 保留“已有 after 时 nextAfter 必须严格大于 cursor”的递增校验；移除重复的非负/安全整数检查（由 page 边界保证）。选项/响应头/错误文案/d.mts 不变。
- Node guard 测试补充直接 `client.listEventsPage('run_1',{after:0,limit:1})` 对畸形 `not-a-number` 头抛错且只发 1 次请求；原 `iterateEvents` 断言保留并仍只发 1 次。Node 总测试数仍 25。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0227-*.log`。
- 0.225 JAR 真实浏览器 smoke 复验 exit 0，完整输出 `target/browser-acceptance-v0227-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`sdkRun=run_1c457eaacf8d41cfadb2f729efae21c9`、`chatRun=run_6cf8b84079754c53a0d507e01eece4f7`、`iframeRun=run_9be5c02943014a3aa65f4721c89277d3`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`。无 Java 改动：Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
