# ADR 0116：iframe 配置与 host helper 的 TypeScript 声明

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0113](0113-iframe-host-helper.md)、[ADR 0115](0115-iframe-host-frame-origin.md)

## 背景

`agentx-frame-config.mjs` 与 `agentx-frame-host.mjs` 没有类型声明，TypeScript 宿主无法获得 fragment/option/cleanup 的类型检查。v0.116 添加 `.d.mts` 声明文件（NodeNext 对 `.mjs` 的声明匹配规则）。

## 决策

- 新增 `embed-sdk/agentx-frame-config.d.mts`：导出 `AgentXFrameTheme`、`AgentXFrameConfig`、`parseFrameConfig`、`AgentXFrameConfigError`。
- 新增 `embed-sdk/agentx-frame-host.d.mts`：导出 `AttachAgentXFrameOptions`（baseUrl/token/title/sessionId/theme/frameUrl/frameOrigin）、`attachAgentXFrame(iframe, options) => cleanup`、重新导出 `AgentXFrameConfigError`；复用 config 中 `AgentXFrameTheme` 类型。
- 仅类型声明，无运行时行为/服务端/API/DB 改动。

## 验证

- 使用临时 Node 依赖目录安装 TypeScript 5.9.3（`target/tscheck-v0116`，不提交），对 `target/tscheck-v0116/check.ts` 运行 `tsc --noEmit --strict --target ES2022 --lib ES2022,DOM --module NodeNext --moduleResolution NodeNext --skipLibCheck`：退出 0；含 `@ts-expect-error` 覆盖缺必填字段、非法 theme、frameOrigin 非字符串。
- Node 23 测试仍通过；Maven 仍 **323 run / 319 pass / 4 skipped**；PostgreSQL 16 **323/323**。
