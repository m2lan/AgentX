# ADR 0191：PostgreSQL 16 实库验收恢复（当前 v0.190 树）

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0175](0175-sse-run-event-type-filter.md)、[ADR 0190](0190-approval-votes-limit.md)

## 背景

v0.176 发现 ApiExceptionHandler 错误 JSON 协商问题后，启动 Docker Desktop 仍无法连接引擎；后续检查发现 WSL `LxssManager` 服务为 Stopped，Docker Desktop 的 WSL 引擎依赖不可用。因此 v0.176–v0.190 期间的 PostgreSQL 实库验收一直未重跑（最后成功为 v0.175 端口 55505 的 326/326）。v0.191 只恢复实库验证，不改生产/测试代码。

## 决策

- 恢复 WSL：`Start-Service -Name LxssManager`（成功后 `wsl -l -q` 可见 `docker-desktop`）；再启动 `C:\Program Files\Docker\Docker\Docker Desktop.exe`，等待 `docker version` 返回 Server 29.6.1。
- 在当前 v0.190 树运行：
  `./scripts/verify-postgres.ps1 -HostPort 55508 -MavenRepoLocal target\build-m2`
  并设置 `MAVEN_ARGS=-s target\local-build-settings.xml`；脚本启动一次性 `postgres:16-alpine` 容器 `agentx-pg-verify`，设置 `AGENTX_PG_TEST_*` 跑全量 Maven，finally 恢复环境并 `docker rm -f` 清理容器；不跳过任何 PG 测试、不改 assertion/迁移。
- 无生产/测试代码变更、无 schema/迁移。此结果证明当前 v0.190 树（包含 v0.176 错误 Content-Type 修复、v0.183/0.186/0.190 的 limit 实现与 v0.188 组件更改之外的服务端路径）在真实 PostgreSQL 16 上通过全量 326 项。

## 验证

- `PostgreSQL acceptance passed against jdbc:postgresql://127.0.0.1:55508/agentx_test`；最终 `BUILD SUCCESS`；各测试任务 **0 failures / 0 errors / 0 skipped**；总计 **326 run / 326 pass**（89+53+38+15+14+117），日志 `target/postgres-acceptance-v0191.log`。脚本输出 `Removing disposable container 'agentx-pg-verify'...`。
- 默认无 PG 的 Maven 仍为 v0.190 **326/322/4 skipped**（`target/maven-test-v0190.log`）；Node **23/23**、tsc 0（`target/node-v0190-*.log`）。v0.191 文档/版本号 bump 不改代码；本次 PG run 已在版本 bump 之前完成。
