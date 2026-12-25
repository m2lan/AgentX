# ADR 0052：iframe 嵌入页

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0021](0021-cors-allowlist.md)、[ADR 0048](0048-embed-sdk.md)、[ADR 0050](0050-web-component.md)

## 背景

宿主可能不能直接插入自定义元素，但可以放置一个 iframe。v0.52 增加静态 `agentx-frame.html` 和纯配置解析模块，在同一目录托管时加载 `<agentx-chat>`。这是 iframe 的静态载体，不是平台 API 或新的认证方式。

## 决策

- `embed-sdk/agentx-frame-config.mjs` 导出 `parseFrameConfig(hash)` 与 `AgentXFrameConfigError`：
  - 只读 URL fragment 的 `base-url` / `token`（以及调用方可忽略的 `title`），不读 query；fragment 不随 HTTP 请求发送，也不进 Referer。
  - `base-url` 必须是非空绝对 http(s) URL 或 `https:` URL；去掉尾部斜杠后传给 `AgentXEmbedClient`。`token` 必须非空、长度 ≤ 8192（按字符串长度）。错误消息为固定文案、绝不回显 token 或 base URL。
- `agentx-frame.html` 是零外部依赖静态页面：导入 `agentx-frame-config.mjs` 与 `agentx-chat.mjs`；解析成功先把 `history.replaceState` 到不含 fragment 的 path+query，再创建 `<agentx-chat base-url token title>`；解析失败显示带 `role=alert` 的固定错误文本并隐藏聊天挂载点。页面不把 token 写入 localStorage/sessionStorage/文案/console。
- 宿主只可使用短时 embed token，并由后端换发（`POST /v1/embed-tokens`）；绝不能把 admin key 放入 URL/iframe。页面源需在 `agentx.cors.allowed-origins` 内并静态托管这四个 embed-sdk 文件；`sandbox` 如允许跨 origin fetch 需按浏览器 rule 保留 `allow-scripts` 与正确的 origin 语义。文档会明确这些是宿主的部署责任。
- 测试 `iframe-config.test.mjs`（2）用 `URLSearchParams` 验证 fragment 解析/规范化、缺失 base-url/token、拒绝 javascript/java 非 http(s)、相对 URL、超长 token 且错误不回显 token。不执行真实浏览器里面的 module/fetch/CORS 流程。
- 不修改服务端、OpenAPI/HTTP、认证、CORS allowlist、存储或 schema。

## 非目标

- 这不是浏览器 UI/可访问性/沙箱/CORS 自动化验收；也不提供 iframe 的 postMessage 协议、自动 resize、主题/UI 皮肤、审批面板、自动重连或跨域代理。
- 不新增 API、token 类型或后台服务；`agentx-frame.html` 仍需宿主静态托管。

## 验证

`node embed-sdk/test/iframe-config.test.mjs`（2/2）、`agentx-embed.test.mjs`（4/4）、`agentx-chat.test.mjs`（2/2）均通过。默认 Maven 仍 **277 个测试，273 通过 / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 仍 **277/277**（本轮只改客户端静态页/解析模块，不改 Java）。
