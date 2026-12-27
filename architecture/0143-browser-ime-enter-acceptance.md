# ADR 0143：真实浏览器 IME 组合态 Enter 验收

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0126](0126-chat-ime-enter-guard.md)、[ADR 0137](0137-browser-rename-acceptance.md)

## 背景

v0.126 的输入法组合态 Enter 保护只有 jsdom 测试；v0.143 在既有真实 headless Edge/Chrome 验收页中补一个浏览器构造的 `KeyboardEvent` 检查，确保真实浏览器监听器也不会在组合态提交。

## 决策

- `embed-sdk/acceptance/browser-host.html` 在聊天首次发送前设置 textarea 文本并派发 `new KeyboardEvent('keydown',{key:'Enter',code:'Enter',bubbles:true,cancelable:true,isComposing:true})`；等待一个任务后断言 `defaultPrevented=false`、textarea 文本保留、`.bubble.user` 数量为 0 且 `.chat` 的 `aria-busy=false`，之后清空 textarea 并继续原正常发送流程。
- 报告新增 `imeEnterGuarded=true`。该检查仍只使用浏览器公开 DOM API/公开 embed API，不改服务端/组件行为或权限；合成 `KeyboardEvent` 不等同真实 IME 输入法端到端测试，仅验证真实浏览器的该事件路径。

## 验证

- `./scripts/verify-browser-embed-acceptance.ps1 -ServerJar agentx-server\target\agentx-server-0.142.0-SNAPSHOT.jar`：`BROWSER SDK ACCEPTANCE PASSED`，`sdkRun=run_77dbe0434d3a4fb8b5c3abe3a15ea00a`、`chatRun=run_7d43ce843a464561b81844930dc337c2`、`iframeRun=run_4f2a38679f1148349008ae31cfcd1918`，`sdkRenamed=true`、`chatRenamed=true`、`imeEnterGuarded=true`、`a11ySemantics=true`、`hostHelperResize=true`、`theme=#111827`，日志 `target/browser-acceptance-v0143.log`。
- 无 Java/Node 测试改动：Maven 仍 **326 run / 322 pass / 4 skipped**，PostgreSQL 16 **326/326**（v0.140 生产代码，端口 55492），Node 仍 **23**。
