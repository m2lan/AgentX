# ADR 0279：官方 MCP SDK 本地协议验收再次复验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0261](0261-official-mcp-sdk-local-acceptance-rerun.md)、[ADR 0270](0270-server-api-no-store.md)

## 背景与决策

v0.261 后经过 API no-store/浏览器/SDK 测试加固，默认 Maven 测试仍不包含类名不匹配 `*Test` 的 `OfficialMcpSdkAcceptance`。本轮在当前 v0.278 树显式运行该独立官方 MCP SDK 回环对端验收，确认握手、分页 tools/list、只读/写分类、tools/call 无回归。

命令：`.\scripts\verify-mcp-sdk-acceptance.ps1 -MavenSettings target\local-build-settings.xml -MavenRepoLocal target\build-m2`（Playwright 自带 Node v22.13.1 置于 PATH）。日志 `target/mcp-sdk-v0279.log`：Maven reactor 到 `agentx-connector-mcp` BUILD SUCCESS，`Running com.agentx.platform.connector.mcp.OfficialMcpSdkAcceptance`，`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，最终 `OFFICIAL MCP SDK ACCEPTANCE PASSED`，exit 0。脚本自行启动/关闭 Node 回环服务器；该类不计入默认 Maven 329，不是外部 MCP 生产服务器/真实模型验收，也不解除外部 MCP 阻塞。

## 验证

- 本轮不改代码/测试；Node 单测沿用 v0.274 **25/25**/tsc 0；默认 Maven 沿用 v0.275 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.278 当前树 **329/329、0 skipped**；浏览器沿用 v0.277 当前 0.274 JAR 双浏览器日志。
