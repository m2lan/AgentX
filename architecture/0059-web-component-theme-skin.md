# ADR 0059：Web Component 主题皮肤变量

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0050](0050-web-component.md)

## 背景

`<agentx-chat>` 的配色此前写死在 shadow DOM 中，宿主只能通过 `part` 加外部样式而难以完整换肤。v0.59 提供 light/dark/auto 主题与一组 CSS 变量，作为最小皮肤接口，不改组件行为或服务端。

## 决策

- 新增可选属性 `theme="light" | "dark" | "auto"`（默认 light）；加入 `observedAttributes`。`dark` 显式使用深色；`auto` 仅在 `prefers-color-scheme: dark` 时切换为同套深色变量；未知值按默认 light。主题只影响样式，不改变 client、消息、审批或事件。
- 所有写死颜色改为 `--agentx-chat-*` CSS 自定义属性（bg/panel/border/border-soft/text/muted/input-bg/button-bg/button-text/button-border/user-bg/user-text/assistant-bg/assistant-text/error-bg/error-border/error-text/shadow），宿主可在 `:root` 或 `agentx-chat` 上覆盖；保留既有 `part` 挂点（root/header/title/new-session/messages/form/input/send/cancel/status）。`color-scheme` 随变量切换。
- 保持安全边界：模型/用户/错误文本仍只用 `textContent`，静态模板才用 innerHTML；不加载外部字体/CSS/图片，不新增网络请求/token 存储。无服务端/API/DB 变更。
- `jsdom` 不计算真实布局/颜色或可访问性；测试只检查静态样式包含 dark/auto/`prefers-color-scheme`、变量、observedAttributes 和 theme 值。真实浏览器视觉、对比度、`forced-colors`/reduced-motion/屏幕阅读器仍未验收。

## 验证

- `node embed-sdk/test/agentx-chat.test.mjs`：**3 tests / 0 fail**（新增主题变量/观察属性测试）。
- 全 Node 嵌入测试 **10**（SDK 5 + chat 3 + iframe 2）；Maven 默认仍 **292 run / 288 pass / 0 failures / 0 errors / 4 skipped**，PostgreSQL 16 **292/292**（本轮仅客户端改动）。
