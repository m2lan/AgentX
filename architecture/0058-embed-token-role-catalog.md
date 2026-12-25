# ADR 0058：嵌入 token 角色目录

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0015](0015-embed-token-roles.md)、[ADR 0016](0016-embed-token-signing-key-rotation.md)

## 背景

embed token 的角色名由宿主后端签发，核心只校验名字格式。管理员无法从平台侧限制“允许签发哪些角色”。v0.58 增加可选的 `agentx.security.allowed-roles` 目录和只读 admin 查询，降低任意自定义角色名误签的风险。它不是用户-角色存储或完整 RBAC。

## 决策

- `SecurityProperties` 增加 `List<String> allowedRoles`（属性 `agentx.security.allowed-roles`，`AGENTX_SECURITY_ALLOWED_ROLES` 可逗号分隔）。`PlatformConfiguration` 构造 core `RoleCatalog`：
  - 空/null = 不限制，保持旧行为（EmbedTokenService 原有的单角色格式、最多 16 个与去重规则继续生效）。
  - 非空时每个必须是 `[A-Za-z][A-Za-z0-9_.:-]{0,63}`，去重后排序、最多 64 个；非法/重复/超量 → 启动失败。
- `EmbedTokenController` 在 admin key 校验之后、签发之前调用 `roleCatalog.requireAllowed(request.roles())`；非空目录且请求含目录外角色 → `400 invalid_request`，固定文案，不回显目录内容。
- 目录只影响**新签发** token：已签发 token 仍只由签名/过期/key ring 决定，不回溯撤销；不改变 `EmbedTokenService` token 格式/角色快照/请求校验；不约束或自动改写 HTTP/MCP connector 的 `allowed-roles`、connector access policy 或 Principal 验证。目录空值时既有 token/工具门完全不变。
- 新 `GET /v1/admin/roles`（`AdminRoleCatalogController`）仅 `X-AgentX-Admin-Key` 可访问、不开放 CORS；返回 `RoleCatalogView(restricted, roles)`，`roles` 为排序后的目录；`restricted=false` 时为空列表。只读，不接受角色写入/删除/授权。
- 无 schema/迁移、无新事件、无用户管理、无 KMS；同源 `ConfigProperties` 修改需重启。

## 验证

- core `RoleCatalogTest`（2）：空目录允许任意角色；受限目录 sorted/allows/subset/未知拒绝；非法名、重复、超过 64 启动失败。
- server `EmbedTokenRoleCatalogControllerTest`（1）：受限目录签发允许角色成功、目录外角色 400、admin-key `GET /v1/admin/roles` 鉴权与返回 `{restricted,roles}`。
- 默认 `mvn test`：**292 run / 288 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**292/292 通过**（`-HostPort 55449`，一次性容器已清理）。schema 仍为 **11**。
