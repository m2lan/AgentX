# ADR 0228：Windows Edge 与 Chrome 双浏览器 smoke

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0218](0218-browser-iterate-events-acceptance.md)、[ADR 0223](0223-browser-list-iterators-acceptance.md)

## 背景

此前浏览器验收默认在候选列表中选第一个浏览器，日志只输出 `browser=headless-windows`，无法证明 Edge 与 Chrome 两个已安装引擎都被覆盖。v0.228 明确输出实际浏览器名并分别显式运行两浏览器。

## 决策

- `scripts/verify-browser-embed-acceptance.ps1` 将 `BrowserPath` 文件名（无扩展名）写入 `AGENTX_BROWSER_NAME`；`embed-sdk/acceptance/browser-host.mjs` 在原有 `browser=headless-windows` 行后输出 `browserName=<name>`；不输出路径或任何 token。
- 分别以 `-BrowserPath` 指定本机 Edge 与 Chrome 运行完整真实无头浏览器验收（SDK 会话/run/SSE/events/审批、`<agentx-chat>`、iframe、pageSize=1 列表迭代）。两浏览器均 exit 0。
- 仅验收脚本/输出/文档改动；不改变 SDK/服务端/API/DB。范围仍是 Windows 桌面 Chromium 两个浏览器，不代表 Firefox/Safari/移动端、严格 sandbox/CSP 或完整可访问性。

## 验证

- Microsoft Edge 159.0.4402.78：`target/browser-acceptance-v0228-edge-full.log`，`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_eb7d5984dca7474694c0e9ecb2f39c9b`、`chatRun=run_65fb30a4ffed429bb409e101244e7968`、`iframeRun=run_fc098d574388419395310dbd7da9e88f`、`lastSequence=7`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`；exit 0。
- Google Chrome 159.0.8154.113：`target/browser-acceptance-v0228-chrome-full.log`，`BROWSER SDK ACCEPTANCE PASSED`、`browserName=chrome`、`sdkRun=run_9d16783c340949bc86186bee2292117d`、`chatRun=run_21905c0e9ba948a888e1ba33a6a7aeb8`、`iframeRun=run_d6ec6fa6258141f4a5763c722d8aed84`、`lastSequence=7`、`eventsAutoPaginated=true`、`sessionsIterated=true`、`runsIterated=true`、`ownedRunsIterated=true`；exit 0。0.225 JAR、Windows 无头、临时 SQLite/CORS/profile 清理。
- 无 Java/SDK 行为改动：Node 沿用 v0.227 **25/25**、tsc 0；Maven 沿用 v0.225 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.225 **329/329**（端口 55526）。
