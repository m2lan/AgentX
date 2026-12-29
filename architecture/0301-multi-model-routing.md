# 0301 · 服务端多模型配置与 `modelRef` 真实路由（AX-017）

2026-12-29 · 状态：已实现 · 关联 [下一轮计划](../docs/NEXT_ITERATION.md)

## 配置

服务端模型注册表由两组属性组成：

```yaml
agentx:
  agents:
    model-refs: default,fast
    models:
      default:
        display-name: Default model
        description: General purpose model
        provider: dashscope
        model: qwen-plus
        base-url: https://...
        api-key-env: DASHSCOPE_API_KEY
        max-iters: 4
        max-retries: 1
      fast:
        display-name: Fast model
        description: Low latency model
        provider: dashscope
        model: qwen-turbo
        api-key-env: FAST_MODEL_API_KEY
        max-iters: 2
        max-retries: 1
```

- `agentx.agents.model-refs` 是控制台可选且有服务端实现的引用集合；缺省为 `default`。
- 每个 `model-refs` 中的非 `default` 引用必须在 `agentx.agents.models.<ref>` 中有完整配置；注册表中多出的引用不在 `model-refs` 内同样启动失败。
- `default` 未在 `models` 中声明时沿用旧的 `agentx.agentscope.api-key/model/base-url/max-iters/max-retries` 配置，保持 v0.299 部署平滑迁移。
- 新注册表支持 `api-key-env`（从 Spring Environment/进程环境读取变量）；旧的 `api-key` 直配仅作为兼容路径。缺少 API Key、空模型名、未知 provider 均在启动时 fail-fast，不会等到第一次对话。
- 目前只支持 `provider=dashscope`；不存在的 provider 明确启动失败。凭据、端点和 base URL 始终只存在服务端配置中。

## 运行时路由

`agentx-runtime-agentscope` 新增 `ModelRegistry`：

- 托管 Run 取 `RuntimeRequest.agentConfig().modelRef()` 对应的注册项；
- 未托管/旧 Run（`agentConfig=null`）固定解析 `default`；
- 找不到引用时该 Run 以运行时失败结束，绝不静默回退到 `default` 或其他模型；
- 每次运行使用所选注册项自己的 `maxIters`/`maxRetries` 构建新的 `ReActAgent`，模型实例共享但不共享会话状态；
- `ModelUsage.modelName()` 使用实际命中的 provider 模型名（例如 `qwen-turbo`），因此既有 `model.usage` 与 `model.cost` 按实际模型计价/对账，而不是按 `modelRef` 推断。

移除 M0 的“超过一个 `modelRef` 启动拒绝”限制；多模型注册表现在由启动校验覆盖。

## 控制台

`GET /console/api/workspace` 保留兼容的 `modelOptions: string[]`，并追加：

```json
"modelDetails": [
  {"ref":"default","displayName":"Default model","description":"General purpose model"},
  {"ref":"fast","displayName":"Fast model","description":"Low latency model"}
]
```

`modelDetails` 只包含引用、显示名和说明。`AgentsView.vue` 的创建表单与 `AgentDetailView.vue` 的草稿编辑器都展示显示名和说明；选择第二个引用可保存、发布，版本历史显式显示 `modelRef`。服务端只接受发布版本固定后的引用，控制台隐藏不是权限边界。

## 测试证据

- `AgentScopeRuntimeTest`：两个 Run 并发分别路由 `default`/`fast` 并报告各自实际模型名；引用被移除时失败且 `default` 调用次数为 0；未托管 Run 使用 `default`。
- `AgentScopeRuntimeConfigurationTest`：多引用完整配置构建注册表；缺少 API Key、缺少引用、注册表含未声明引用均启动失败；旧单模型配置兼容。
- `ConsoleApiTest`：workspace 返回安全 `modelDetails`（不含 key/endpoint），可选择并发布第二个 `modelRef`，版本历史返回该引用。
- `AgentDetailView.test.ts` / `AgentsView.test.ts`：显示模型显示名与说明，选择 `fast` 保存/发布，版本历史展示 `fast`。

## 边界与后续

- 本轮不实现跨模型供应商适配器（仅 DashScope），不实现按租户/用户的模型密钥隔离，不改变价格表格式；成本仍由既有 `ModelPricing` 按实际模型名估算。
- 控制台不接收/回显 provider 端点、base URL、API Key 或敏感 header；任何新模型元数据必须继续保持非敏感。
