# ADR 0182：当前树 Maven/Node 基线重验

- 状态：Accepted
- 日期：2026-12-28
- 前置：[ADR 0181](0181-node-host-sdk-acceptance-rerun-after-chat-changes.md)、[ADR 0176](0176-sse-json-error-negotiation.md)

## 背景

v0.176 的 ApiExceptionHandler 修复后 Maven 曾被验证；v0.177–v0.181 又做了 SDK/Web Component 与文档/验收增量。v0.182 在当前提交树上重新运行默认 Maven 与 Node 全套，确保最终工作树没有回归。

## 决策

- 运行 `mvn -s target\local-build-settings.xml test` 与四个 Node 测试文件；无生产/测试改动、无 schema/迁移。
- 实库 PostgreSQL 因 Docker Desktop 引擎仍不可用（`docker version` 连接 npipe 失败）未重跑；不以此结果替代 PG 实库验收。

## 验证

- 默认 Maven：**326 run / 322 pass / 0 failures / 0 errors / 4 skipped**（`target/maven-test-v0182.log`）。
- Node：**23/23**（SDK 10 + chat 7 + iframe-config 4 + iframe-host 2，`target/node-v0182-*.log`）。
- 最后成功 PostgreSQL 16 仍是 v0.175 **326/326**（端口 55505，`target/postgres-acceptance-v0175.log`）；v0.176 后生产变化仅为 SSE 错误 JSON 内容类型（默认 Maven/真实浏览器已验证）。
