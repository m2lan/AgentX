# ADR 0078：Web Component 基础可访问性语义

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0050](0050-embed-chat-web-component.md)、[ADR 0059](0059-chat-theme-skin.md)

## 背景

Web Component 已有 `aria-live` log、status 和 textarea aria-label，但缺少 region/group 命名与忙碌状态语义，也没有自动化断言。v0.78 加最小、可验证的语义，不把它当作完整可访问性验收。

## 决策

- chat 根 section 加 `role="region"`、`aria-labelledby="agentx-chat-title"`、初始 `aria-busy="false"`；title span 加同名 id。messages 保留 `role="log"`/`aria-live="polite"`，加 `aria-relevant="additions text"`；actions div 加 `role="group"` 与 `aria-label="Message actions"`。
- `_setBusy(busy)` 同步设置 textarea 与 root 的 `aria-busy`（true/false），完成/失败后恢复 false；CSS 添加 `button:focus-visible, textarea:focus-visible` 的 3px outline。不改变 DOM 文本渲染/textContent 安全边界、消息流、事件、审批或 CORS。
- 仅 jsdom 断言（role、aria-label/relevant/busy、标题引用、focus style），不声称完整键盘操作、屏幕阅读器、对比度、浏览器 a11y 审计或跨浏览器矩阵；无 Java/DB/服务端变化。

## 验证

- `agentx-chat.test.mjs` 第 5 用例检查 region/aria-labelledby/title、log/aria-live/aria-relevant、status、textarea/actions label、focus-visible 样式，以及发送期间 aria-busy true→false；Node 总 13（SDK6/chat5/iframe2）全过。
- Maven/PG 未改：默认 **304 run / 300 pass / 4 skipped**；PostgreSQL 16 **304/304**。
