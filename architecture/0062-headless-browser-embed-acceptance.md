# ADR 0062：真实无头浏览器嵌入验收

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0049](0049-node-host-acceptance.md)、[ADR 0050](0050-web-component.md)、[ADR 0059](0059-web-component-theme-skin.md)

## 背景

此前嵌入 SDK/Web Component 只用 Node 22 的 fetch 或 jsdom 验证。真实浏览器第一次运行时暴露 `AgentXEmbedClient` 将 `window.fetch` 存为实例方法后的 `Illegal invocation`；另外 `--dump-dom` 不会等待页面 async 完成。v0.62 添加真正驱动无头 Edge/Chrome 的显式 smoke 并修复该 bug。

## 决策

- `embed-sdk/agentx-embed.mjs` 构造器不再保存裸 `fetchImpl`：改为 `(...args) => fetchImpl(...args)`，使它作为实例属性调用时不把客户端对象绑定成 `this`。Node 自定义 fetch 与全部既有测试语义不变。
- 新增显式 `scripts/verify-browser-embed-acceptance.ps1`（不在默认 Maven/Node 测试内）与 `embed-sdk/acceptance/browser-host.mjs`、`browser-host.html`：
  - PowerShell 启动随机 loopback 端口的真实 Echo Spring 服务、临时 SQLite；只把随机静态 origin 写入 `AGENTX_CORS_ALLOWED_ORIGINS`；Node 通过 admin API 签发短时 embed token；页面仅从 URL fragment 读取 token 并先 `replaceState` 清除；页面/静态服务只允许本机资产，无外部网络/字体；finally 结束 server/静态服务/browser 并清理临时 DB/profile。
  - 静态 Node 服务只提供 browser-host.html、agentx-embed.mjs、agentx-chat.mjs；浏览器用新建临时 profile（`--headless=new --no-sandbox --remote-debugging-port=0`），不碰用户 profile。Node 用 CDP `Runtime.evaluate` 轮询页面结果，真实等待 async 完成（`--dump-dom`/virtual time 不等待 top-level await 且会触发 AbortSignal 超时）。
  - 页面验证两条路径：`AgentXEmbedClient` 的 createSession→startRun→streamRun SSE→waitForRun→listEvents，reply 与期望 echo 一致、`run.completed` 与 `lastSequence` 一致；然后 `<agentx-chat theme="dark">` 的 `sendMessage`、`agentx-run-complete`、用户/助手气泡、echo reply，以及 computed `--agentx-chat-bg=#111827`。
  - 这个 smoke 运行在 Windows Chromium (Edge 159) 上，仍需真实 wider sandbox；不验证跨浏览器矩阵、iframe 沙箱、可访问性/焦点/对比度、生产 CORS 或真实外部 MCP。

## 验证

- 实际运行：`scripts/verify-browser-embed-acceptance.ps1` 输出 `BROWSER SDK ACCEPTANCE PASSED`；SDK run `run_389b08a0fca849a7bdbaa355a12437fb`、chat run `run_d4dc5d8651044ab6abf30d90247a3067`，`sdkEvents={run.queued:1,run.started:1,message.delta:4,run.completed:1}`，`lastSequence=7`，`theme=#111827`，reply `AgentX echo: hello browser sdk`。
- 修复后 `node embed-sdk/test/agentx-embed.test.mjs` 5/5、chat 3/3、iframe 2/2；Node 总 10 通过，不进入 Maven 计数。Maven 本轮无服务端改动，仍 294 run / 290 pass / 4 skipped；PostgreSQL 16 仍 294/294。
