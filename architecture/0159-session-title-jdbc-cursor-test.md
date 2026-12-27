# ADR 0159：JDBC 会话 title 过滤游标测试

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0157](0157-session-title-filter.md)

## 背景

v0.157 的 JDBC 测试只验证 title 过滤单页与 `%` 空匹配；v0.159 补过滤后 keyset 续页与通配符组合的字面性。

## 决策

- `JdbcSessionRepositoryListTest` 在 `title=report` 得到 `[sess_b,sess_a]` 后，以第一页最后一条 `sess_b` 的 updatedAt/sessionId 作为 before keyset，再次传 `title=report`，断言下一页只有 `sess_a`。
- 追加 `sess_f` 标题 `100%_! literal` 与 `sess_g` 标题 `other bang!`；`title=%_!` 只返回 sess_f，`title=%` 也只返回 sess_f，证明 SQL `ESCAPE '!'` 下 `%`/`_`/`!` 按字面而非通配。无生产/API/DB 变化，Maven 计数不变。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0159b.log`。
- 生产代码与 v0.157 相同：PostgreSQL 16 **326/326**（端口 55498）适用；Node 仍 **23**。
