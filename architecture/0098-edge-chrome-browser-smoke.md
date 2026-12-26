# ADR 0098：Edge/Chrome 双浏览器 smoke

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0062](0062-browser-embed-sdk-acceptance.md)、[ADR 0063](0063-browser-iframe-smoke.md)

## 背景

过去只记录默认无头 Edge 的 smoke。v0.98 在同一当前服务构建（`agentx-server-0.97.0-SNAPSHOT.jar`）上通过脚本已有 `-BrowserPath` 参数分别运行 Edge 与 Chrome，确认两条 Chromium 浏览器路径都能完成 SDK、聊天组件与 iframe 验收。

## 决策

- 不修改产品协议、服务端或 SDK；不新增浏览器矩阵自动化系统。使用现有 `scripts/verify-browser-embed-acceptance.ps1`、当前 jar 与已有临时 SQLite/静态 origin/profile 清理逻辑；Chrome 用 `C:\Program Files\Google\Chrome\Application\chrome.exe` 指定。
- 仍只属于本地 smoke，不等同 Firefox/Safari 跨浏览器矩阵、严格 iframe sandbox/CSP、完整可访问性或真实外部 MCP/业务验收；不新增 Maven/Node 测试计数。

## 验证

- Edge：`BROWSER SDK ACCEPTANCE PASSED`；SDK `run_3a372348d8384357bc5da8cdef89e12b`、chat `run_4fa071a54ed24a19a5d31d0234dd2c67`、iframe `run_b165bb5ff7144098b325ecc2c7727b82`；`lastSequence=7`、`sessionsListed=true`、`runsListed=true`、`a11ySemantics=true`、`theme=#111827`。
- Chrome：`BROWSER SDK ACCEPTANCE PASSED`；SDK `run_0934c865d1e04d378afc1705c1706d3f`、chat `run_94b144f3d8e94b9caefa7535f132bb85`、iframe `run_422c0bd090e24c748e5a9332dcc471d2`；`lastSequence=7`、`sessionsListed=true`、`runsListed=true`、`a11ySemantics=true`、`theme=#111827`。
- 日志：`target/browser-acceptance-v098-edge.log`、`target/browser-acceptance-v098-chrome.log`（临时资源由脚本 finally 清理）。Maven 未改：**313 run / 309 pass / 4 skipped**；PostgreSQL 16 **313/313**。
