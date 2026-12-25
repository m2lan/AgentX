# ADR 0056：迁移脚本 SHA-256 校验历史

- 状态：Accepted
- 日期：2026-12-25
- 前置：[ADR 0010](0010-versioned-schema-migrations.md)

## 背景

迁移器只记录单一 schema version，无法发现已应用迁移文件被意外改动或发布包资源漂移，也没有逐版本应用历史。v0.56 通过 V11 增加校验和历史表；它不是 down migration，也不提供脚本签名。

## 决策

- V11 迁移新增 `agentx_schema_migration_history(version PK, resource VARCHAR(255), checksum CHAR(64), recorded_at BIGINT)`。
- `JdbcSchemaMigrator` 继续使用单行 `agentx_schema_version` 的迁移租约和加法规则，新增 `syncChecksumHistory()`：
  - 对 `MIGRATIONS` 中每个 `ClassPathResource` 原始内容做 UTF-8 文本、将 CRLF/CR 规范化为 LF，计算小写 hex SHA-256（64 字符）。
  - 已有记录和当前脚本 checksum 不一致时抛 `IllegalStateException`（安全文案：`AgentX migration checksum mismatch for Vn; refusing to start with modified migration resources`），拒绝应用启动。
  - 缺失记录自动 INSERT（支持从旧 schema 一步升级出 V11、或 V11 已应用但 checksum 行写入前崩溃的恢复）；并发重复插入按主键处理后重新读取并校验。未知/多余历史版本也拒绝。
  - 当前已经是最新版本时也会 `syncChecksumHistory()`，每次启动都验证已记录资源。
- 只在 V11 之后调用 checksum 同步；旧 schema（0..10）先按原有顺序应用 V1..V11，然后建立/补齐完整历史。已记录的 `agentx_schema_version` 与租约逻辑不变；不改变已有 SQL 文件、表语义或任何 HTTP 契约。
- checksum 仅检测意外脚本修改/资源漂移，不是签名、不可防有 DB 管理权或 classpath 写权限的攻击者。没有 down migration、自动回滚、checksum 远程 attestation、迁移重排或零停机迁移；发布前仍需备份。

## 验证

- `SchemaMigrationTest` 新增 2 个（总 13）：checksum 历史 11 行/64hex、篡改 V1 checksum 后拒绝、恢复原值后可启动；删除 V1 记录后自动补齐且不改变其他记录。既有全新库/V0.3/V0.5/V0.8/V0.9 升级、SQLite 重启、锁测试保持通过。
- 默认 `mvn test`：**289 run / 285 pass / 0 failures / 0 errors / 4 skipped**；Docker PostgreSQL 16：**289/289 通过**（`-HostPort 55448`，一次性容器已清理）。
- 备份恢复演练在 V11 下重跑：schema 版本 11、全部 13 个 AgentX 表行数一致（`agentx_schema_migration_history=11`）。
