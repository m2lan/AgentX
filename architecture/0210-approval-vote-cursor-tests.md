# ADR 0210：审批投票 cursor 编解码边界测试

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0207](0207-approval-votes-cursor.md)

## 背景

v0.207 的 `ApprovalVoteCursor` 用内层 base64 段编码 approver external id，避免冒号分隔歧义；服务路径只测试了正常两票与无用 token。v0.210 增加直接单元测试，锁定 round-trip 与异常输入拒绝，且不改变任何生产实现。

## 决策

- 新增 `ApprovalVoteCursorTest`：
  - `new ApprovalVoteCursor(2026-12-24T08:00:00Z, "voter:with:colons-ä")` → encode → decode 相等；
  - decode 拒绝 `"%%%"`、空串、解码后 `v2:1000:dq`（错误版本）、仅两段 `v1:1000`；
  - 构造拒绝 null `decidedAt`、空 approver、161 字符 approver（上限 160）。
- 仅测试/文档，无生产/API/DB 改动；JUnit 新增 2 个测试方法，使默认 Maven 与 PostgreSQL 全量计数从 326 升为 **328**。

## 验证

- 默认 Maven **328 run / 324 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0210.log`）；Node/tsc 沿用 v0.207 **23/23**、tsc 0；无 Java 生产改动。
- 真实 PostgreSQL 16 实库：`verify-postgres.ps1 -HostPort 55518` 全量 **328 run / 328 pass / 0 skipped**，`PostgreSQL acceptance passed`，容器清理，日志 `target/postgres-acceptance-v0210.log`。
