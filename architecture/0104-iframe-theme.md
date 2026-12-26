# ADR 0104：iframe fragment 透传 theme

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0059](0059-chat-theme.md)、[ADR 0103](0103-iframe-session-id.md)

## 背景

`<agentx-chat theme="light|dark|auto">` 已支持主题，但 iframe static page 未提供主题 fragment。v0.104 把可选 `theme` 安全透传到 iframe 内组件。

## 决策

- `parseFrameConfig(hash)` 读取 trim 后的可选 `theme`；只接受 `light`/`dark`/`auto`，其他非空值抛安全 `AgentXFrameConfigError`，缺省不返回字段。`agentx-frame.html` 清除 fragment 后把非空 theme 设置到 `<agentx-chat>` 同名属性；组件既有主题变量/`prefers-color-scheme` 语义不变，不改服务端/表/迁移。
- `browser-host.html` iframe fragment 加 `theme=dark`，断言 iframe chat 的 theme 属性与 computed `--agentx-chat-bg=#111827`。

## 验证

- `iframe-config.test.mjs` 增至 4 个（新增 theme 取值/缺省/非法拒绝），Node 总 21（SDK11/chat6/iframe4）通过。
- 用当前 `agentx-server-0.103.0-SNAPSHOT.jar` 跑双浏览器包装（Edge+Chrome）均 `BROWSER MATRIX OK`/最终 `BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome`：Edge SDK `run_9a71ef4a32f74521b2df5bb113909e76`/chat `run_9d96bc582ab84c0f8fb015567e739509`/iframe `run_5001bfb6ed2c4848b5878b92f677522d`；Chrome SDK `run_9ac4189d88f3485594e14927f87eb5e7`/chat `run_780110cd8a8f4eb1bc3d64c777d25231`/iframe `run_c8f1a9d8e39049edb25df774b18027fe`；日志 `target/browser-acceptance-v0104-matrix.log`。Maven 未改：**316 run / 312 pass / 4 skipped**；PostgreSQL 16 **316/316**。
