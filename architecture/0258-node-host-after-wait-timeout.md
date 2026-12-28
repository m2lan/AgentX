# ADR 0258：waitForRun 超时修复后 Node 第二宿主复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0257](0257-wait-for-run-timeout-enforcement.md)、[ADR 0253](0253-node-host-after-validation-hardening.md)

## 背景与决策

v0.257 修改了 `waitForRun` 的 deadline 与挂起 fetch 处理：无 caller signal 时超时会 abort 内部轮询，有 caller signal 时保留原 signal 并 race timeout。需用真实 Node 第二宿主确认完整 `createSession→startRun→streamRun→waitForRun→listEvents` 路径仍通过。

使用当前 v0.257 SDK 与 0.254.0 JAR 运行：
```powershell
.\scripts\verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.254.0-SNAPSHOT.jar
```
输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`，exit 0；日志 `target/node-host-v0258.log`：`run=run_86b8a776248a4c1bb04383cfe5fe0c3b`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`。脚本自启停临时 Echo 服务/临时 SQLite/token 并 finally 清理；本轮不改代码/测试。

## 验证

- Node SDK 沿用 v0.257 **25/25**/tsc 0；Maven 沿用 v0.255 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；浏览器沿用 v0.257 Edge 日志。该验收是 Node 无头 API 验收，不代表真实外部 MCP/业务系统、浏览器 iframe 沙箱或可访问性验收。
