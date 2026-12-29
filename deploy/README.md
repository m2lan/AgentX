# AgentX 生产部署（Docker Compose）

本目录提供生产级多阶段镜像、PostgreSQL 16 + 双实例 `agentx-server` + Caddy 反向代理模板，
以及一次性的 compose 验证脚本。所有校验都可在本地离线 / Docker 环境重复执行。

## 1. 文件

| 文件 | 说明 |
| --- | --- |
| `../Dockerfile` | 多阶段构建：Node 22 构建控制台 → Maven/JDK 17 构建 fat JAR → JRE 17 non-root 运行镜像（内置 `curl` 健康检查） |
| `docker-compose.prod.yml` | PostgreSQL 16 + 双实例 `agentx-a`/`agentx-b` + Caddy 反代；只发布反代端口，数据库与实例位于内部网络 |
| `Caddyfile` | HTTPS（内部 CA 或替换为正式证书）、`X-Forwarded-Proto: https` 透传、SSE 不缓冲、双实例轮询 |
| `.env.prod.example` | 环境变量模板；**不含任何真实密钥**，必填项留空以触发 fail-fast |
| `../scripts/verify-docker-compose.ps1` | 临时项目名 + 合成密钥的端到端验证（健康检查、静态控制台、跨实例会话、注销失效、共享登录限流） |

## 2. 构建镜像

```powershell
docker build -t agentx-server:0.302.0 .
# 运行进程 UID 必须非 0
docker run --rm --entrypoint id agentx-server:0.302.0 -u
```

> 运行镜像只包含 `/app/agentx-server.jar` 与 `/app/agentx-console/dist`，
> 不含源码、测试数据、`node_modules` 或 `.git`。构建上下文由仓库根 `.dockerignore` 约束。

## 3. 首次部署

1. 准备环境文件并填写所有必填值（使用独立高熵随机值）：

   ```powershell
   Copy-Item deploy/.env.prod.example deploy/.env
   # 编辑 deploy/.env：AGENTX_DB_USER / AGENTX_DB_PASSWORD /
   # AGENTX_SIGNING_SECRET / AGENTX_ADMIN_KEY / AGENTX_CONSOLE_ADMIN_PASSWORD 等
   ```

2. 正式环境请替换 Caddy 的内部 CA 证书：把 `Caddyfile` 中的 `tls internal`
   改为 `tls /etc/caddy/certs/server.crt /etc/caddy/certs/server.key`，并挂载真实证书。
   仅本地演练保留 `tls internal`。

3. 启动并等待健康检查通过：

   ```powershell
   docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env build
   docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --wait --wait-timeout 300
   ```

4. 验证：

   ```powershell
   curl -k https://localhost/healthz
   # 浏览器打开 https://<AGENTX_PUBLIC_HOST>/console/
   ```

   本地 `tls internal` 证书不受系统信任，浏览器需要临时信任该 CA 或改用正式证书。

5. 最小验证（也可用于 CI）：

   ```powershell
   ./scripts/verify-docker-compose.ps1
   ```

## 4. 滚动升级

1. 先让旧实例完成在途 Run（`docker compose ... stop -t 30` 会向应用发送 SIGTERM，
   `server.shutdown=graceful` 与 worker 租约保证状态迁移与事件仍在同一事务落库）。
2. 构建/拉取新镜像并更新 `AGENTX_SERVER_IMAGE`：

   ```powershell
   docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env build agentx-a
   docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --no-deps --wait agentx-a
   # 确认 /healthz 与 /console/api/auth/session 正常后，再升级 agentx-b
   docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --no-deps --wait agentx-b
   ```

3. 两个实例共享 PostgreSQL 中的 V16 会话与 V21 登录失败限流；升级期间先登录的会话在另一实例仍然有效。
   Schema 迁移由 `JdbcSchemaMigrator` 的数据库租约串行化，只追加向前迁移（V1→V21/V22）。

## 5. 回滚

1. 将 `AGENTX_SERVER_IMAGE` 改回上一个已验证版本，重新 `up -d --no-deps --wait` 两个实例。
2. **不要**对已升级的数据库执行 SQL 降级：迁移只向前。若新版本包含不兼容 schema，
   应回滚到仍兼容当前 schema 的上一版本，或从备份恢复到独立数据库再切流。
3. 备份/恢复演练：`./scripts/verify-postgres-backup-restore.ps1`（动态核对全部 `agentx_*` 表行数与 schema 版本）。

## 6. 安全基线检查清单

- [ ] 容器以非 root（UID 10001）运行；`cap_drop: ALL`、`no-new-privileges: true`。
- [ ] 所有密钥来自 `deploy/.env` 或编排平台的 secret 注入，不写入镜像、Git 或前端产物。
- [ ] `AGENTX_ADMIN_KEY` 只存在于服务端环境变量；不配置浏览器/CORS 可见性，不写入反向代理。
- [ ] CORS 默认关闭；如需开启，只在 `AGENTX_CORS_ALLOWED_ORIGINS` 写精确 origin 白名单，禁止通配符。
- [ ] `/console` 会话 Cookie 为 `HttpOnly`、`SameSite=Strict`、`Path=/console`，HTTPS 下带 `Secure`
      （Compose 默认 `AGENTX_CONSOLE_COOKIE_SECURE=true`）。
- [ ] 反向代理只终止 TLS 并透传 `X-Forwarded-Proto`，不缓存 `/console/api/**` 与会话响应。
- [ ] 数据库与 `agentx-server` 仅在内部网络（`backend`，`internal: true`）可达，只发布反代端口。
- [ ] 定期轮换 `AGENTX_SIGNING_SECRET` / `AGENTX_ADMIN_KEY`（配合验证密钥环做平滑轮换）。
- [ ] 升级前先备份；确认 `verify-docker-compose.ps1` 与 Full 验收通过后再切流。
