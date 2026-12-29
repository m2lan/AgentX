# 0304 · 权限隔离的知识库与混合检索 RAG

2026-12-29 · 状态：已实现（M0–M4 通过本地 Full 验收）· 关联 [下一轮计划](../docs/NEXT_ITERATION.md)

## 结论

知识库模块保持零 Spring / AgentScope 依赖。解析、分块、检索上下文回填均在 `agentx-knowledge` 内完成；持久化、条件更新与 SQL Pre-Filter 在 `agentx-persistence-jdbc`；Agent 版本绑定由 V20 的不可变版本快照固定。

主要取舍：

- 文档解析使用 PDFBox 2.0.31 与 POI 5.4.1，解析前执行 ZIP 炸弹与 XML DOCTYPE/ENTITY 预检，PDF 加密/损坏直接拒绝，错误只落固定安全码。
- 父块作为上下文载体，子块作为检索候选；命中同一父块的多个子块去重，父块内容受全局 `maxContextChars` 预算裁剪。
- 检索使用中文双字切分/英文词项归一 → BM25 + 向量 → RRF(默认 k=60) → 可选 Reranker；所有分数归一到 `[0,1]`，最终分数优先使用 Rerank。
- 强制 Pre-Filter 在候选 SQL 完成：tenant、workspace、精确角色交集、绑定 kbIds、ACTIVE 知识库、READY 文档、启用子块与父块、索引内容 SHA 一致性、嵌入模型与维度。SQL 过滤先于 BM25/向量/RRF，引擎不接收未授权候选。
- 角色交集采用 V19 的 `agentx_knowledge_base_role` 精确等值表，避免各数据库 JSON/LIKE 大小写差异造成越权。
- `knowledge_search` 只能由服务端从 pinned Agent 版本生成；模型参数只读取 `query`，剩余字段一律忽略。
- `retrieval.completed` 仅持久化定位元数据与 ≤300 字符摘录，`RunView.citations` 从事件日志按序重建，不存向量或正文长文本。

## 数据模型

- V18：`agentx_knowledge_base`、`agentx_knowledge_document`、`agentx_knowledge_chunk`。
- V19：`agentx_knowledge_base_role`、`agentx_knowledge_chunk_index`。
- V20：`agentx_agent_definition.knowledge_config_json` 与 `agentx_agent_version.knowledge_config_json`。

## 验收

- 真实浏览器 E2E 已覆盖知识库上传、分块禁用/恢复、检索测试、Agent 绑定发布与调试引用。
- 控制台 `auditor` 只读与上传超限已由 `ConsoleKnowledgeApiTest` 覆盖。
- `verify-all.ps1 -Profile Full`（PostgreSQL 16、浏览器矩阵、console E2E）已通过。
