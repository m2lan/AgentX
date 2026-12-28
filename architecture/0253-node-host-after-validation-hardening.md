# ADR 0253：校验加固后 Node 第二宿主复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0252](0252-sdk-token-shape-validation.md)、[ADR 0248](0248-node-host-sdk-acceptance-rerun.md)

## 背景与决策

v0.250–v0.252 为 SDK 构造添加 baseUrl userinfo/query/fragment、空白 token 与 CR/LF token 校验，为 iframe 配置添加对应 base-url 与换行 token 校验；需用真实 Node 第二宿主确认合法 baseUrl/token 的完整 SDK 路径不受影响。

使用当前 v0.252 SDK 与 0.244.0 JAR 运行：
```powershell
.\scripts\verify-embed-sdk-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.244.0-SNAPSHOT.jar
```
输出 `EMBED SDK NODE HOST ACCEPTANCE PASSED`，exit 0；日志 `target/node-host-v0253.log`：`run=run_dd36dff927ea45869ce04eac5c927f1e`、`terminal=run.completed`、`events={"run.queued":1,"run.started":1,"message.delta":4,"run.completed":1}`、`lastSequence=7`、`listLimits=true`、`reply=AgentX echo: hello embed sdk`。脚本自启停临时 Echo 服务/临时 SQLite/token 并 finally 清理；本轮不改代码/测试。

## 验证

- Node SDK 沿用 v0.252 **25/25**/tsc 0；Maven 沿用 v0.245 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 **329/329、0 skipped**；浏览器沿用 v0.252 Edge 日志。该验收是 Node 无头 API 验收，不代表真实外部 MCP/业务系统、浏览器 iframe 沙箱或可访问性验收。
