# ADR 0134：拥有者会话重命名 API

- 状态：Accepted
- 日期：2026-12-27
- 前置：[ADR 0073](0073-session-list-pagination.md)

## 背景

会话标题仅在创建时由宿主设置，用户无法修正自动标题或稍后补充说明。v0.134 增加受所有权约束的重命名端点，让宿主/嵌入界面更新既有标题。

## 决策

- 新 `POST /v1/sessions/{sessionId}/rename`（embed bearer，既有 POST CORS 方法）body `RenameSessionRequest{title}`；先复用 `SessionService.requireOwned` 精确校验 `tenant/workspace/agent/externalUserId`，未知/他人/其他 scope 统一 404，避免泄漏存在性。
- `SessionService.rename` 要求 title 非 null、trim 后非空且 ≤200（否则 400），仅更新 title 与 `updatedAt=clock.instant()`，保留 context/createdAt/所有权；标题与原值相同幂等返回当前会话，不改变 `updatedAt`。`updatedAt` 更新会参与既有会话列表排序。
- `SessionRepository` 新增 `updateTitle(sessionId,title,updatedAt)`；`InMemorySessionRepository` 用 `computeIfPresent` 保留其他字段，`JdbcSessionRepository` 用 `UPDATE agentx_session SET title=?,updated_at=? WHERE session_id=?` 并回读。仅拥有者检查后的 service 调用，不改 schema/迁移/事件，不增加跨用户修改路径；不修改创建时“空白默认新会话”的语义。
- 测试扩展 `SessionServiceTest`（trim/空白/超长/他人 404/updatedAt+列表重排）、`JdbcSessionRepositoryListTest`（更新/回读/缺失抛错）、`PlatformApiTest`（HTTP 200、title 持久、空白 400、Bob 404）；未新增测试方法。

## 验证

- 默认 `mvn test`：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**，日志 `target/maven-test-v0134.log`。
- Docker PostgreSQL 16 全量：**326/326**，`-HostPort 55490`，一次性容器已清理，日志 `target/postgres-acceptance-v0134.log`。Node 仍 **23** 测试；无 schema/迁移变更。
