# ADR 0246：SDK SSE 仅消费 message 事件

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0048](0048-embed-sdk.md)

## 背景

文档要求 `streamRun` 只解析默认 `message` SSE 事件，但旧解析器只收集所有 `data` 行，不记录 `event` 字段；命名事件（如 `event: heartbeat` 带非 JSON data）仍会被 JSON.parse 并 yield 或抛 invalid JSON。需按 SSE 规范过滤。

## 决策

- `streamRun` 解析每个 SSE 字段；遇到 `event` 保存当前事件类型，空行分发时若类型既非缺省也非 `message` 则丢弃该事件的 data（不 JSON.parse、不 yield，非 JSON data 也不报错）。分发后（含无 data 的空事件）事件类型重置为空，恢复默认 message 语义。
- 保留现有 data 多行拼接、跳过注释行、CRLF、流式 UTF-8 解码、SSE 错误协商和 signal abort 行为；不改变服务端或 API。
- 既有 streamRun Node 用例（总 25 不变）在 keep-alive 后插入 `event: heartbeat\ndata: not-json\n\n`，仍断言只收到 3 个默认事件；无 test 计数变化。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0246-*.log`。
- 0.244 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0246-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_adcc8f21e6024c0f8234fdde0291b3d4`、`chatRun=run_92c29815474647c48dea7920f9922d86`、`iframeRun=run_ec4c927d06d24bbcba5f2be54313d459`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。
