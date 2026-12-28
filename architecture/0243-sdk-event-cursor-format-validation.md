# ADR 0243：SDK 事件 cursor ASCII 数字格式校验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0227](0227-list-events-page-cursor-validation.md)、[ADR 0242](0242-sdk-empty-opaque-cursor-rejection.md)

## 背景

v0.226/v0.227 使用 `Number(rawNextAfter)` 后检查 `Number.isSafeInteger` 与非负，这仍会接受空字符串/纯空白（转成 0）、`1e2`、`0x10`、`+1`、`1.0` 等非规范数字表示；这些不是服务端序列值格式。为与 opaque cursor 空值拒绝一致，事件数值头应在 page 边界只接受全 ASCII 数字再转换。

## 决策

- `listEventsPage`：`rawNextAfter` 为 null 时 nextAfter=null；否则必须匹配 `/^\d+$/` 才 `Number(rawNextAfter)`，不匹配直接得到非法值并抛既有 `Event pagination cursor did not advance`。随后保留 `Number.isSafeInteger(nextAfter)` 且 `nextAfter >= 0` 校验；iterateEvents 保留严格递增检查。所有合法服务端十进制 sequence 响应行为不变。
- Node guard 测试扩展（总 25 不变）：把原 `malformedEvents` 布尔改为可配置的 `malformedEventCursor` 头值，遍历 `not-a-number`、空字符串、纯空白、`1e2`、`-1`、`1.5`、`9007199254740992`；对每个值分别断言 `listEventsPage` 与 `iterateEvents` 都抛固定错误且各只发 1 次请求。
- `.d.mts` 不变（只字符串化数值 nextAfter，head 仍内部）；无服务端/API/DB 改动。

## 验证

- Node **25/25**、tsc strict NodeNext exit 0；日志 `target/node-v0243-*.log`。
- 0.235 JAR Microsoft Edge 真实浏览器 smoke 复验 exit 0，`target/browser-acceptance-v0243-full.log`：`BROWSER SDK ACCEPTANCE PASSED`、`browserName=msedge`、`sdkRun=run_162988a085494654a2b5b49df71a443b`、`chatRun=run_ee4e0df28df94289af485c7b8385242d`、`iframeRun=run_30f0812a9376439bb60cbd3c386cbc6a`。无 Java 改动：默认 Maven 沿用 v0.236 当前树 **329/325/4 skipped**；PostgreSQL 16 沿用 v0.241 当前树 **329/329、0 skipped**。
