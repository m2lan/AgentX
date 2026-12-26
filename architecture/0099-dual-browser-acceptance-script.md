# ADR 0099：双浏览器验收包装脚本

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0098](0098-edge-chrome-browser-smoke.md)

## 背景

v0.98 手工分别运行 Edge/Chrome 脚本；重复执行需要记住不同 `-BrowserPath`、日志文件名与两组成功判断。v0.99 添加薄包装脚本，统一运行和证据收集。

## 决策

- 新 `scripts/verify-browser-embed-acceptance-matrix.ps1` 自动解析已安装的 Edge 与 Chrome（可 `-EdgePath`/`-ChromePath` 覆盖；缺失则失败），转发 `-ServerJar/-Message/-ExpectedReply/-TimeoutSeconds`，顺序调用既有 `verify-browser-embed-acceptance.ps1` 并传 `-BrowserPath`。
- 每个浏览器单独写 `target/browser-acceptance-matrix-edge.log` / `-chrome.log`；只有日志出现 `BROWSER SDK ACCEPTANCE PASSED` 才继续，最终输出 `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`。不修改底层脚本的临时 SQLite/静态 origin/profile 清理，不增加测试数；仍是 Edge/Chrome Chromium smoke，不是 Firefox/Safari/严格 sandbox/CSP/完整 a11y 验收。

## 验证

- 运行包装脚本（当前 `0.97.0-SNAPSHOT` 服务 jar）：两个浏览器均通过；Edge SDK `run_554f18bcb6fc409b810f5a746a9f9b52`/chat `run_9f88c9c2d18048879703fa34bd029e24`/iframe `run_61dba1528da7428ead8bc6d04694e5f3`；Chrome SDK `run_ad68cf757165479b9871f73a90198daf`/chat `run_4d27df51b284485799a724de32c1cf15`/iframe `run_91d5e99511824005af2b89808e2de595`。
- 输出 `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`；日志 `target/browser-acceptance-v099-matrix.log` 与两份 matrix logs。Maven 未改：**313 run / 309 pass / 4 skipped**；PostgreSQL 16 **313/313**。
