# ADR 0268：SDK 禁用响应缓存与重定向

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0248](0248-sdk-token-shape-validation.md)

## 背景与决策

AgentX SDK 的浏览器 GET 响应包含会话/运行等敏感数据；服务端多数 JSON API 未显式设置 Cache-Control（仅审计导出等设了 no-store）。Fetch 默认 HTTP 缓存策略可能依赖响应头/启发式缓存；同时默认 `redirect:'follow'` 会让带 Bearer 的请求自动跟随 3xx。为使 SDK 本身 fail-safe，`requestWithMeta` 与 `streamRun` 的 fetch init 显式设置：

- `cache: 'no-store'`：不读取/写入浏览器 HTTP 缓存。
- `redirect: 'error'`：收到重定向由 fetch 拒绝，不自动跟随；网络/重定向错误仍作为 fetch 抛出的错误传播。

Node 首个 SDK 测试增加自定义 fetch 捕获 init，调用 `listSessions()` 并断言 `cache==='no-store'`、`redirect==='error'`；无服务端/API/DB 改动。Node 第二宿主与 Edge 浏览器 smoke 用来确认 Node/浏览器 fetch 均接受这些标准 RequestInit 选项且合法路径通过。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0268-*.log`（使用 Node v22.13.1）。
- 0.266 JAR Edge 真实验收 exit 0，`target/browser-acceptance-v0268-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_29a79f7bf167420d921bcacf48f1798d`、`chatRun=run_0c749b2f1a26438c88b32223f3c71339`、`iframeRun=run_0b346161b91e438b87af54667255a1eb`。
- Node 第二宿主验收 exit 0，`target/node-host-v0268.log`：`run=run_45a0ee57931141188a14feb40a517c8c`、`terminal=run.completed`、`lastSequence=7`、`listLimits=true`。无 Java 改动：默认 Maven 沿用 v0.267 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.263/264 **329/329、0 skipped**。
