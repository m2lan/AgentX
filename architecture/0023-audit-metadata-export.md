# ADR 0023：审计元数据导出

- 状态：Accepted
- 日期：2026-12-24
- 前置：[ADR 0020](0020-tool-call-audit-api.md)、[ADR 0022](0022-audit-query-filters-and-cursor.md)、[ADR 0021](0021-cors-allowlist.md)

## 背景

v0.20 已给 `auditor` 提供作用域内的工具调用审计查询、过滤和 keyset 游标，但离线分析、归档或接入外部审计系统时逐页调用 JSON API 仍不方便。导出必须只是同一份数据的另一种表示，不能借导出扩大可见字段或越过 token 作用域，也不能把攻击者可控的工具调用元数据变成表格公式。

## 决策

### 1. 独立导出路径，复用同一权限与查询语义

新增：

```text
GET /v1/audit/tool-calls/export
```

- 仍要求有效 embed token 且 `roles` 含 `auditor`，否则 `401`/`403`。
- tenant/workspace/agent 作用域只来自 token，与列表接口相同；`runId`、`externalUserId`、`toolName`、`eventType`、`from`、`to`、`cursor` 的过滤、校验和稳定排序完全复用 `ToolCallAuditService`。过滤只能进一步收窄，不能改变 owner 范围或排序。
- 导出字段固定为列表视图的 7 个字段：`runId`、`externalUserId`、`toolCallId`、`toolName`、`eventType`、`sequence`、`occurredAt`。不包含工具参数、结果、错误文案、模型文本、审批参数或任何新增 PII。导出不写数据，也不产生新事件。

### 2. 两种表示：CSV 与 JSON Lines

`format` 默认 `csv`，只允许 `csv` / `jsonl`，其他值返回 `400 invalid_request`。

- **CSV**：`text/csv;charset=UTF-8`，表头固定为
  `runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt`，之后每个事件一行，行结束符 CRLF。字段按 RFC 4180 对逗号、双引号和换行做双引号转义；文本字段首字符（或跳过前导普通空格后）是 `=`、`+`、`-`、`@`，或前导空白中含 tab/CR/LF 时，在最前面加 `'` 中和电子表格公式触发。`sequence` 是受信数值，直接输出。
- **JSON Lines**：`application/x-ndjson;charset=UTF-8`，每行一个与 `ToolCallAuditView` 完全相同的 JSON 对象（使用平台 ObjectMapper 的公共序列化），行间 LF。
- 两种格式都返回 `Content-Disposition: attachment; filename="agentx-tool-call-audit.csv|jsonl"`、`Cache-Control: no-store` 和 `X-Content-Type-Options: nosniff`。不把导出内容放进缓存或 HTML 可解释的类型。

CSV 公式中和是必需的：`toolCallId` 来自模型/运行时，`externalUserId` 来自宿主身份，不能假设它们不会以公式字符开头；转义规则在一处 `AuditExportWriter` 实现并由单元测试覆盖。

### 3. 有界导出与游标继续

- `maxRows` 可选，默认 1000，范围 1–5000；越界返回 `400 invalid_request`。导出不使用 `limit`（`ToolCallAuditQuery.limit` 被忽略）。
- 服务仍然只向 store 请求 `maxRows + 1` 行：拿满额外一行时只返回前 `maxRows` 行，并用最后一条返回项的 `(occurredAt, sequence, runId)` 生成 keyset 游标，通过既有的 `X-AgentX-Audit-Next-Cursor` 响应头返回；否则返回全部且不带游标。客户端把游标原样作为下一次的 `cursor` 继续导出，直到没有该响应头。这样单次响应有内存上界，也能无重复地导出大数据集；分页响应各自带表头/从当前游标开始的行。
- 导出是同步、单请求有界读取，不新增后台任务、任务队列、对象存储、邮件推送或文件 API。游标不是独立授权，仍按同一 token 角色与作用域重新校验。

### 4. 分层

- `agentx-core`：`ToolCallAuditService.export(Principal, ToolCallAuditQuery, Integer maxRows)` 复用 `validate` 的审计角色、作用域过滤、时间窗与游标校验，使用与 `page` 相同的 `read` 截断/游标生成逻辑；新增 `DEFAULT_EXPORT_MAX_ROWS = 1000`、`MAX_EXPORT_MAX_ROWS = 5000`。
- `agentx-server`：`AuditExportFormat` 负责格式白名单与 MIME/文件名；`AuditExportWriter` 负责 CSV 公式中和/RFC 4180 与 JSONL 序列化；`AuditController.exportToolCalls` 只解析参数、调用服务、设置响应头并返回字节。CORS 不需要新的允许请求头或暴露头（游标头已在 v0.20 暴露）。
- 没有新表、字段或迁移；schema 版本仍为 5。

## 非目标

- 不提供导出任务调度、异步导出、分页之外的续传令牌存储、文件下载链接、邮件或 SIEM 投递、聚合统计、压缩包/Excel 原生格式。
- 不导出参数、结果、错误、模型输出、审批细节或 session 内容；不改变列表接口的 JSON 数组形状。
- 不新增可作为权限凭证的签名游标；导出响应的安全性依赖既有 auditor token 与作用域检查。
- 本次不重新运行 PostgreSQL 实库验收（本机 Docker 引擎不可用）；导出只使用与 v0.20 相同的只读查询，没有 JDBC/迁移变化。

## 验证

- `ToolCallAuditServiceTest` 增至 6 个：导出仍要求 `auditor`；`maxRows` 默认 1000/范围 5000、`limit` 被忽略、请求 `maxRows + 1` 行；拿满时游标来自最后返回项，恰好无更多时无游标；畸形/越界参数 400。
- 新增 `AuditExportWriterTest`（2 个）：CSV 表头与 7 列输出、逗号/引号/换行转义、`=`/`+`/`-`/`@` 与前导 tab/CR 的公式中和、null 处理。
- `ToolCallAuditApiTest` 增至 3 个：真实 Spring HTTP + H2 下 CSV 默认/显式导出、JSON Lines 导出、附件/MIME/`no-store`/`nosniff`、`maxRows` 游标分页到末尾、过滤与跨作用域隔离、非 auditor 403、非法格式/游标/`maxRows`/过滤值 400、响应不含工具错误或 arguments。
- 全量：**169 个测试，165 通过 / 0 failures / 0 errors / 4 skipped**；无数据库迁移，schema 版本保持 5。
