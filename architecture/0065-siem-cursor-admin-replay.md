# ADR 0065：SIEM 游标状态与手动重放

- 状态：Accepted
- 日期：2026-12-26
- 前置：[ADR 0053](0053-audit-siem-scheduler.md)

## 背景

v0.53 的 SIEM 调度只有持久游标和租约，运维无法读取 cursor/lease 状态，也不能在 webhook 修复后从头重投。v0.65 添加 admin-key 只读状态和受租约保护的手动清空游标接口。

## 决策

- `AuditSiemCursorStore` 增加 `status()` 与 `reset(Instant now)` 默认实现；JDBC 从 V9 单行表读取 `CursorStatus(cursorToken, lockedBy, lockedUntil, updatedAt)`；reset 先 INSERT `id=default` 行，再以下列条件 UPDATE：`WHERE id=default AND (locked_by IS NULL OR locked_until IS NULL OR locked_until <= now)`，清空 `cursor_token`、`locked_by`、`locked_until`。有未过期租约时返回 false，不强行清游标。
- `GET /v1/admin/audit/siem` 与 `POST /v1/admin/audit/siem/replay` 仅 `X-AgentX-Admin-Key`，不开放 CORS。状态返回 `AuditSiemAdminView(enabled,scheduleEnabled,cursorPresent,leaseActive,leaseUntil,updatedAt)`，不返回 webhook URL、bearer token、cursor 原文、审计行、用户身份。enabled/scheduleEnabled 通过 Environment 读取，因此 SIEM 关闭时端点仍在（返回 false 的状态）。
- replay 不在请求线程调用 webhook，只清 cursor 和 lease；下一次调度 tick 从最早可用事件开始按既有至少一次语义重投，可重复已投递元数据。没有死信队列、逐条重放、立即投递或 exactly-once；活跃租约返回 409。
- 无 schema 迁移、无新事件、无路由授权放宽；普通审计 API/手动 deliver 不变。`JdbcAuditSiemCursorStore.status` 只读。

## 验证

- `JdbcAuditSiemCursorStoreTest` 扩展：活跃租约时 reset 返回 false，过期后可 reset；status 报告 cursor/owner/lease；reset 后下一次 claim 得 null cursor。
- 新 `AuditSiemAdminControllerTest`：状态 admin-only、字段/leaseActive、活跃租约 replay 409、无租约 reset true。
- 默认 **295 run / 291 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16 **295/295**（`-HostPort 55454`，一次性容器已清理）。
