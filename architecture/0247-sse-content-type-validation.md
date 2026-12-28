# ADR 0247：SDK SSE Content-Type 校验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0246](0246-sse-message-event-filter.md)

## 背景

`streamRun` 对非 2xx 做安全错误映射，但 2xx 响应未校验 `Content-Type`。如果代理/错误配置以 200 `application/json` 返回 JSON，旧解析器会在 EOF 前没有 SSE 空行而静默 yield 0 个事件，调用方可能误以为空流或没有终态。

## 决策

- 在确认 `response.ok` 和 `response.body` 后，取 `Content-Type` 的媒体类型部分（以 `;` 前、trim、小写比较），必须等于 `text/event-stream`（允许 `;charset=UTF-8` 与大小写差异）。
- 不匹配时调用 `response.body.cancel()` 释放未读 body（忽略 cancel 错误），抛 `AgentXEmbedError('AgentX stream did not return text/event-stream', { status: response.status })`，不回显 `Content-Type` 或 body 内容。非 2xx 仍走原有安全错误映射；正常 SSE / 命名事件过滤 / abort 行为不变。
- Node 既有 streamRun 测试追加 withServer（总 25 不变）：返回 200 JSON，消费 streamRun 断言抛固定 `AgentX stream did not return text/event-stream`。无服务端/API/DB 改动。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0247-*.log`。
- 0.244 JAR Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0247-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_b9d2aa88786c4829a283d12c48104ced`、`chatRun=run_5595e02e1a2d4dff9e52287e10ec759b`、`iframeRun=run_9f0f64a0e1024d5993a04d5093b75541`。无 Java 改动：默认 Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。
