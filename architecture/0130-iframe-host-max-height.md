# ADR 0130：iframe host helper 高度上限

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0113](0113-iframe-host-helper.md)、[ADR 0115](0115-iframe-host-frame-origin.md)

## 背景

helper 原先接受任意正整数 resize 高度，若来自配置错误的 frame 或消息异常可出现超大高度。v0.130 增加有默认值的高度上限，避免无界放大。

## 决策

- `attachAgentXFrame` 选项新增 `maxHeight?: number`，正整数，缺省 100000；非法（0/负数/非整数）在设置 src 前抛 `AgentXFrameConfigError`。通过既有 source/origin/type/正整数校验后，设置 `iframe.style.height = Math.min(height, maxHeight)px`；不更改消息协议、frame 内读数、清理逻辑或同源/跨源校验。
- `agentx-frame-host.d.mts` 同步 `maxHeight?: number`。jsdom 现有 2 个测试扩展：maxHeight=400 时 999 夹到 400，非法 0 不设置 src；Node 仍 **23**（SDK10/chat7/iframe-config4/iframe-host2）。

## 验证

- `node embed-sdk/test/iframe-host.test.mjs`：2/2 通过，日志 `target/node-iframe-host-v0130.log`。
- 临时 TypeScript 5.9.3 strict NodeNext `check.ts`（含 `AttachAgentXFrameOptions`）重新编译通过（exit 0），声明文件保持可解析。
- 无服务端/API/DB 变化；Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.127 生产代码）适用。
