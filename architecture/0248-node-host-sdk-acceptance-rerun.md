# ADR 0248：Node 第二宿主 SDK 验收复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0247](0247-sse-content-type-validation.md)、[ADR 0049](0049-embed-sdk-node-host-acceptance.md)

## 背景与决策

v0.230–v0.247 修改了 SDK 的 AbortSignal、游标校验、SSE 命名事件过滤与 Content-Type 校验；此前只跑 Node 单测与浏览器 smoke，需要再次用真实 Node 第二宿主跑完整 SDK 验收确认 createSession→startRun→streamRun→waitForRun→listEvents 路径仍通过。

使用当前 v0.247 SDK 与 0.244.0 JAR 运行：
```powershell
.\scripts\verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.244.0-SNAPSHOT.jar
```
输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`，exit 0；仅打印安全摘要。日志 `target/node-host-v0248.log`：`run=run_2dbe879479564058b6e8ba32d5950f23`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`。脚本自己启动/停止临时 Echo 服务、临时 SQLite 与 token，finally 清理；本轮不改代码/测试。

## 验证

- Node SDK 沿用 v0.247 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**；浏览器沿用 v0.247 Edge 日志。该验收是第二技术栈 Node 无头 API 验收，不代表真实外部 MCP/业务系统、浏览器 iframe 沙箱或可访问性验收。
