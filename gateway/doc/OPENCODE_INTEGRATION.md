# OpenCode 本地客户端接入设计（Gateway）

## 1. 背景与目标

在 `gateway` 模块新增一个 **OpenCode Provider**：通过本机已启动的 `opencode serve --port 4444`，直接调用 OpenCode 当前可用的免费模型，作为 gateway 现有云端 provider（OpenAI / ARK 等）之外的本地推理能力。

对外协议保持不变：调用方仍访问 gateway 的 OpenAI 兼容接口 `POST /v1/chat/completions`，通过模型 ID 选择 OpenCode 免费模型。

### 目标

- 新增 `OPENCODE` provider 类型与对应 SPI 实现，沿用现有 DDD 分层和 Provider 插件机制。
- 对接 **当前本机 opencode-cli v2.4.2 的 v2 HTTP API**（`/api/*` + Basic Auth）。
- 支持 gateway 侧所有已选定的行为：
  - 无状态单次生成（`POST /api/experimental/generate/text`）
  - 模型 ID 三种写法兼容
  - 模型清单动态拉取 + 静态兜底
  - Basic Auth 密码通过配置 / `OPENCODE_PASSWORD` 提供
  - 首版只支持纯文本 `CHAT`
  - 流式请求使用伪流式（单 chunk）
  - 上游错误透传，不重试、不回退到其他 provider
  - 外部管理 `opencode serve` 进程，gateway 只做 HTTP 客户端

### 非目标（首版不做）

- 不兼容 v1 旧协议（`/session` 旧端点）。
- 不管理 `opencode serve` 进程的启动、重启、端口占用。
- 不支持图片 / 视觉 / 文件附件请求。
- 不支持工具调用、Agent 会话、权限交互。
- 不自动重试，不自动回退到官方接口或其他 provider。
- 不实现真正的逐 token 流式输出。
- 不实现 OpenCode 模型 variant / reasoning effort 参数透传。

---

## 2. 兼容基线：opencode-cli v2.4.2

本机实测环境：

- `opencode --version` → `v2.4.2`
- `opencode serve --port 4444` 启动的是 v2 API。
- 服务端认证：HTTP Basic Auth，错误响应头为 `WWW-Authenticate: Basic realm="Secure Area"`。
  - 用户名：`opencode`
  - 密码：通过 `OPENCODE_PASSWORD` 设置
- 未认证访问返回：
  ```json
  HTTP 401
  {"_tag":"UnauthorizedError","message":"Authentication required"}
  ```
- v2 API 参考以服务端 `/openapi.json` 和当前 CLI 实际行为为准。

### 2.1 使用的端点

| 用途 | 方法与路径 | 说明 |
|---|---|---|
| 可选连通性检查 | `GET /api/info` | 返回 `version` / `pid` / `urls`，可用于排查版本 |
| 拉取模型清单 | `GET /api/model` | 返回 `{ location, data: Model.Info[] }` |
| 文本生成 | `POST /api/experimental/generate/text` | 无状态单次生成，返回 `{ data: { text } }` |

不使用：

- `POST /api/experimental/generate`（已标记 deprecated，是 `/text` 的别名）
- `POST /api/session` / `POST /api/session/{id}/prompt` / `/api/event`（会话 + 事件流路径，首版不采用）
- `POST /api/session/{id}/generate`（依赖 session 上下文）

> 注意：`/api/experimental/generate/text` 是当前 v2.4.2 提供的 experimental 端点，Gateway 通过独立的 `OpenCodeClient` 封装它，后续 OpenCode 升级时只需要改客户端层。

### 2.2 生成接口契约（实测）

请求：

```http
POST /api/experimental/generate/text
Authorization: Basic base64("opencode:<OPENCODE_PASSWORD>")
Content-Type: application/json

{
  "prompt": "...",
  "model": {
    "providerID": "opencode",
    "id": "deepseek-v4.1-flash-free"
  }
}
```

请求体 schema 只接受 `prompt` 和 `model`，`additionalProperties: false`。因此：

- `temperature`、`max_tokens`、`stream` 等 OpenAI 参数**不要发给上游**，gateway 收到后忽略。
- `model.id` 是裸模型 ID；`model.providerID` 固定为 `opencode`。

成功响应：

```json
{
  "data": {
    "text": "模型回复文本"
  }
}
```

错误响应示例（实测触发免费额度的限流）：

```http
HTTP 502
Content-Type: application/json

{
  "_tag": "ProviderRequestError",
  "providerID": "opencode",
  "reason": "rate_limit",
  "message": "Free usage limit reached. ...",
  "status": 429,
  "retryAfterMs": 4214000
}
```

其他可能的错误 tag：`InvalidRequestError`、`UnauthorizedError`、`ProviderNotFoundError`、`ModelNotFoundError`、`LocationNotFoundError`、`UnsupportedModelError`、`ServiceUnavailableError`。

### 2.3 模型清单接口（实测）

`GET /api/model`（默认 `types=chat`）返回：

```json
{
  "location": { "directory": "..." },
  "data": [
    {
      "id": "deepseek-v4.1-flash-free",
      "modelID": "deepseek-v4.1-flash-free",
      "providerID": "opencode",
      "name": "DeepSeek V4.1 Flash 1214 Free",
      "type": "chat",
      "capabilities": { "tools": true, "input": ["text", "image"], "output": ["text"], "temperature": true },
      "cost": [{ "input": 0, "output": 0, "cache": { "read": 0, "write": 0 } }],
      "status": "active",
      "enabled": true,
      "limit": { "context": 200000, "output": 32000 }
    }
  ]
}
```

当前实测 9 个免费模型（`providerID=opencode`，`type=chat`，`cost` 全为 0）：

| 模型 ID | 名称 |
|---|---|
| `big-pickle` | Big Pickle |
| `deepseek-v4.1-flash-free` | DeepSeek V4.1 Flash 1214 Free |
| `muse-ember-1.1-free` | Muse Ember 1.1 Free |
| `flint-v1.1-free` | Flint 1.1 Free |
| `hy4-flash-free` | Hy4.1 flash Free |
| `iceman-free` | Iceman Free |
| `nemotron-3.5-super-vl-free` | Nemotron 3.5 Super VL Free |
| `mimo-v2.6-flash-free` | MiMo-V2.6-Flash Free |
| `nemotron-3.5-lightning-free` | Nemotron 3.5 Lightning Free |

> 注意：`big-pickle` 的 ID 不以 `-free` 结尾，但 `cost` 为 0；因此免费判定必须以 `cost` 为准，`-free` 后缀只作为兜底条件。
>
> 另外实测新启动的 serve 实例在刚启动的短时间内 `/api/model` 可能返回空列表，过几秒后才出现模型。客户端必须避免用一次空结果覆盖掉有效缓存或静态兜底。

---

## 3. 总体设计

### 3.1 架构位置

沿用 gateway 现有 DDD 分层：

- `domain` 层只改一个枚举值：`ProviderType.OPENCODE`。
- 所有 OpenCode HTTP 协议细节放在 `infrastructure` 层。
- `application` / `interfaces` 层不需要为 OpenCode 增加分支：`RouterService` 根据 `supportsModel(modelId)` 找到 provider，`ChatService` 调用 `GatewayProvider.chat/chatStream`。

建议文件布局：

```text
gateway/src/main/java/com/noval/gateway/
├── domain/model/ProviderType.java                      # 新增 OPENCODE
├── infrastructure/config/ProviderConfig.java           # ProviderSettings 扩展字段
├── infrastructure/opencode/
│   ├── OpenCodeClient.java                             # HTTP + Basic Auth + 生成/模型请求
│   ├── OpenCodeModelCatalog.java                       # 模型清单缓存、免费过滤、静态兜底
│   └── dto/
│       ├── OpenCodeGenerateRequest.java
│       ├── OpenCodeGenerateResponse.java
│       ├── OpenCodeModelInfo.java
│       ├── OpenCodeModelRef.java
│       └── OpenCodeError.java
├── infrastructure/provider/OpenCodeProvider.java       # GatewayProvider SPI 适配
└── infrastructure/provider/ProviderBeanConfig.java     # 注册 OpenCodeProvider Bean
```

约束遵循项目约定：

- 禁止 Map 作为参数 / 返回值，请求体与响应体使用类型化 DTO（内部 JSON 解析可以使用 Jackson 类型化绑定）。
- 领域常量枚举化：`ProviderType.OPENCODE`；模型能力用 `EnumSet.of(Capability.CHAT)`。
- Java 8，不使用 `var`、`List.of()` 等 Java 9+ API。

### 3.2 调用链路

```text
POST /v1/chat/completions
  model = "OPENCODE/deepseek-v4.1-flash-free"  （或 "opencode/..." / 裸 ID）
        │
        ▼
ChatController
  └─ convertToCommand() → ChatCommand
        │
        ▼
ChatService
  └─ RouterService.resolve(CHAT, modelHint)
        ├─ 遍历 GatewayProvider
        └─ OpenCodeProvider.supportsModel(modelHint) == true
        │
        ▼
OpenCodeProvider.chat(command, modelName)
  ├─ 解析裸模型 ID → "deepseek-v4.1-flash-free"
  ├─ 校验不支持图片 content part
  ├─ ChatCommand.messages 压成单个 prompt
  ├─ OpenCodeClient.generateText(bareId, prompt)
  │    └─ POST http://127.0.0.1:4444/api/experimental/generate/text
  │       Authorization: Basic ...
  │       Body: { prompt, model: { providerID: "opencode", id: "..." } }
  └─ 解析 data.text → ChatResult
        │
        ▼
ChatController → ChatResponse（OpenAI 格式）
```

流式请求（`stream=true`）：

```text
ChatController.handleStreaming()
  └─ ChatService.chatStream()
       └─ OpenCodeProvider.chatStream()
            ├─ 同步调用 generateText() 等完整文本
            ├─ onChunk(单个 ChatStreamChunk(id, fullText, "stop", null))
            └─ 返回 → ChatService.onComplete() → ChatController 发 [DONE]
```

---

## 4. 配置设计

### 4.1 `application.yml`

```yaml
gateway:
  providers:
    opencode:
      base-url: ${OPENCODE_BASE_URL:http://127.0.0.1:4444}
      password: ${OPENCODE_PASSWORD:}
      connect-timeout-ms: ${OPENCODE_CONNECT_TIMEOUT_MS:5000}
      read-timeout-ms: ${OPENCODE_READ_TIMEOUT_MS:300000}
      model-refresh-ms: ${OPENCODE_MODEL_REFRESH_MS:300000}
```

默认值：

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `base-url` | `http://127.0.0.1:4444` | 本地 `opencode serve` 地址 |
| `password` | 空 | `OPENCODE_PASSWORD`，Basic Auth 密码 |
| `connect-timeout-ms` | `5000` | 连接超时 5s |
| `read-timeout-ms` | `300000` | 读取超时 5 分钟（长文本 / 推理） |
| `model-refresh-ms` | `300000` | 模型清单缓存 5 分钟 |

### 4.2 `ProviderConfig.ProviderSettings` 扩展

在现有 `apiKey`、`baseUrl` 基础上追加可选字段（保持旧配置兼容）：

```java
public static class ProviderSettings {
    private String apiKey;
    private String baseUrl;
    private String password;
    private Long connectTimeoutMs;
    private Long readTimeoutMs;
    private Long modelRefreshMs;
    // getters / setters
}
```

- OpenCode 密码优先取 `password`；若为空则兼容回退 `apiKey`。
- 用户名固定为 `opencode`，不提供配置项。
- 认证头：`Authorization: Basic Base64("opencode:" + password)`。
- 密码只用于请求头，日志中必须脱敏，不输出 `Authorization`。

### 4.3 Bean 注册

在 `ProviderBeanConfig` 中新增：

```java
@Bean
public GatewayProvider openCodeProvider(ProviderConfig config,
                                         ProviderRequestLogger requestLogger,
                                         ObjectMapper objectMapper) {
    ProviderConfig.ProviderSettings settings = config.getProvider("opencode");
    if (settings == null) {
        settings = new ProviderConfig.ProviderSettings();
    }
    if (settings.getBaseUrl() == null || settings.getBaseUrl().isEmpty()) {
        settings.setBaseUrl("http://127.0.0.1:4444");
    }
    return new OpenCodeProvider(settings, requestLogger, objectMapper);
}
```

说明：

- 即使 `OPENCODE_PASSWORD` 为空也注册 provider，gateway 启动不依赖本地 OpenCode 是否已启动。
- 若服务端需要密码而未配置，请求会失败并返回明确的认证错误。
- `opencode serve` 进程由外部启动：例如 PowerShell 中 `$env:OPENCODE_PASSWORD="xxx"; opencode serve --port 4444`。
- 需要走 DB 路由（请求不带 `model`）时，可在 capability routes 中配置 `CHAT -> OPENCODE -> deepseek-v4.1-flash-free`；首版不修改默认初始化数据。

---

## 5. 模型 ID 与模型清单设计

### 5.1 模型 ID 解析规则

三种写法都接受（大小写不敏感的 provider 前缀 `OPENCODE` / `opencode`）：

| 外部写法 | 解析结果 |
|---|---|
| `OPENCODE/deepseek-v4.1-flash-free` | 裸 ID `deepseek-v4.1-flash-free` |
| `opencode/deepseek-v4.1-flash-free` | 裸 ID `deepseek-v4.1-flash-free` |
| `deepseek-v4.1-flash-free` | 裸 ID `deepseek-v4.1-flash-free`（仅当在免费模型清单中） |

解析规则：

1. 入参 null / 空 → 不支持。
2. 含 `/`：
   - 前缀为 `OPENCODE`（忽略大小写）且 `/` 后非空 → 取后半段作为裸 ID；
   - 前缀为其他值（如 `OPENAI/...`、`ARK/...`）或后半段为空 → 不支持。
3. 不含 `/` → 作为裸 ID。
4. 最终裸 ID 必须命中当前免费模型清单，`supportsModel` 才返回 `true`。

对外规范展示 ID（`/v1/models` 返回）统一为：`OPENCODE/<裸模型ID>`，例如 `OPENCODE/deepseek-v4.1-flash-free`；其他两种写法作为输入别名。

> 已知风险：裸 ID 如果将来与其他 provider 的模型重名，`RouterService` 按 provider 注入顺序匹配，可能命中错误 provider。因此对外推荐一律带 `OPENCODE/` 前缀。

### 5.2 免费模型判定

从 `GET /api/model` 返回的 `data[]` 中过滤：

1. `providerID == "opencode"`
2. `type == "chat"`
3. `enabled == true`
4. 非 `deprecated`（可选：排除 `status == "deprecated"`）
5. 免费判定：
   - `cost` 数组非空且所有条目的 `input == 0`、`output == 0`、`cache.read == 0`、`cache.write == 0`；
   - 若 `cost` 为空，则兜底判断 `id` 以 `-free` 结尾。

生成的 `ModelSpec`：

```java
new ModelSpec(
    "OPENCODE/" + info.getId(),          // 对外 id
    info.getName(),                      // 展示名
    ProviderType.OPENCODE,
    EnumSet.of(Capability.CHAT)          // 首版只声明纯文本对话
);
```

注意：虽然部分免费模型的 `capabilities.input` 包含 `image` / `video` / `audio`，但 `generate/text` 不支持多模态输入，因此 gateway 暴露能力固定为 `CHAT`。`ModelService.getModelsByCapability(VISION)` 不会返回 OpenCode 模型。

### 5.3 动态拉取 + 缓存 + 静态兜底

`OpenCodeModelCatalog` 维护：

- `volatile CatalogSnapshot snapshot`：当前模型清单（不可变 List）。
- `volatile long lastRefreshAt`：上次刷新时间（毫秒）。
- 静态兜底清单：内置当前 9 个免费模型的 ID 与名称，用于首次拉取失败或服务尚未启动时。

刷新策略：

1. **不阻塞 gateway 启动**：构造 provider 时先用静态兜底快照初始化，不在 `@Bean` 创建阶段强依赖 OpenCode 服务。
2. **懒刷新**：`getSupportedModels()` / `supportsModel()` / `isCatalogExpired()` 时，如果 `now - lastRefreshAt > modelRefreshMs`，触发一次刷新；刷新加同步锁，避免并发重复请求。
3. **刷新失败**：保留旧快照；如果旧快照为空则继续用静态兜底。只记录 warn 日志，不抛异常影响 gateway。
4. **空结果保护**：若接口返回 `data` 为空数组，但本地已有非空快照（或静态兜底），不要用空列表覆盖；可设置较短的重试间隔（如 30s），避免启动初期 `/api/model` 暂时为空导致的 5 分钟空窗。
5. **请求路径不阻塞**：`supportsModel` 使用当前快照做内存比对；TTL 到期时可由刷新逻辑同步拉取一次，但要有 5s 连接超时 + 失败兜底，不能无限挂起。

模型清单刷新请求与生成请求复用同一个 `OpenCodeClient` 与 Basic Auth 配置。

---

## 6. ChatCommand → Prompt 映射

### 6.1 消息转换规则

`ChatCommand.getMessages()` 按顺序处理：

- 收集每条消息的所有 `TEXT` 类型 content part 的文本，多个 part 之间用 `\n` 连接（与现有 `Message.getTextContent()` 一致）。
- **图片检测**：任意消息包含 `ContentPart.Type.IMAGE_URL` → 直接返回错误：
  ```text
  OpenCode provider does not support image content (CHAT only)
  ```
  不发 HTTP 请求。

### 6.2 拼接规则

- 如果只有一条消息，且角色为 `user`，且只包含文本 → 直接使用该文本作为 `prompt`（不加任何角色前缀）。
- 其他情况按角色标记拼接，各块之间用空行（`\n\n`）分隔：

```text
[system]
系统提示词

[user]
用户消息

[assistant]
历史助手消息

[user]
当前问题
```

- 角色字符串直接取消息的 `role`（`system` / `user` / `assistant`），不区分大小写地判断单条 user 特例即可。
- 空文本消息仍保留角色块（或按原样拼接），不做额外裁剪。
- 不在 prompt 里伪造 OpenAI 专用参数；`temperature` 与 `max_tokens` 忽略并在文档中说明。

### 6.3 为什么不把参数传给上游

`POST /api/experimental/generate/text` 的请求体 schema 是：

```json
{
  "type": "object",
  "properties": {
    "prompt": { "type": "string" },
    "model": { "$ref": "#/components/schemas/Model.Ref" }
  },
  "required": ["prompt"],
  "additionalProperties": false
}
```

发送额外字段可能被服务端拒绝（400）。因此 gateway 在 provider 内部忽略 `temperature` / `max_tokens`，这是无状态路径的已知限制。

---

## 7. 响应与错误处理设计

### 7.1 成功响应

解析 JSON `data.text`：

- `ChatResult.id`：`"opencode-" + UUID.randomUUID()`（上游不返回 chat completion id）。
- `ChatResult.content`：`data.text`。
- `ChatResult.finishReason`：固定 `"stop"`。
- `ChatResult.usage`：`null`（该接口不返回 token 统计；`ChatResponse` 序列化为 `usage: null`）。
- `ChatController` 照常填充 `model` 为请求的模型 ID，返回 OpenAI 兼容结构。

若 HTTP 200 但 JSON 缺少 `data.text`，视为错误，返回明确错误信息（如 `"Invalid OpenCode response: missing data.text"`）。

### 7.2 错误映射

统一通过 `OpenCodeClient` 把失败转换为 `OpenCodeException`（含 status、tag、message、reason、retryAfterMs），Provider 捕获后写入 `ChatResult.error`，并通过 `ProviderRequestLogger` 记录错误日志。

| 场景 | 处理 |
|---|---|
| 连接失败 / 超时 | `OpenCode server unavailable at <base-url>: <原因>` |
| HTTP 401 | `OpenCode authentication failed (check OPENCODE_PASSWORD)`，可附带上游 message |
| HTTP 404 `ModelNotFoundError` | 透传上游 `message`，如 `Model not found: opencode/xxx` |
| HTTP 422 `UnsupportedModelError` | 透传 message |
| HTTP 502 `ProviderRequestError`（如 `reason=rate_limit`、`status=429`、`retryAfterMs`） | 透传 message，并附带 status / reason / retryAfterMs 便于排查；例如：`OpenCode error [ProviderRequestError, status=429, reason=rate_limit]: Free usage limit reached... (retryAfterMs=4214000)` |
| HTTP 503 `ServiceUnavailableError` | 透传 message（例如未指定模型且无可用模型） |
| 其他 4xx/5xx | 尽量解析 `_tag` / `message`，解析失败则退回响应体原文 |
| 非法 JSON | `Invalid OpenCode response: ...` |

明确约定：

- **不重试**：不自动重试 429 / 5xx / 超时。
- **不回退**：不切换到 ARK / 其他 provider，也不调用官方接口。
- 沿用 gateway 现有失败语义：`ChatController` 对 `ChatResult.error` 返回现有错误响应（当前为 HTTP 400 + `ErrorResponse`），本次不修改 `ChatController` 的通用错误映射行为。
- 免费额度限流（实测）直接透传，由调用方根据 `retryAfterMs` 决定后续动作。

### 7.3 日志与追踪

复用现有 `ProviderRequestLogger` / `TraceContext`：

- `PROVIDER_NAME = "OPENCODE"`（与 `ARK` 风格一致）。
- `chat()`：`TraceContext.setModel(modelName)`，调用 `logChatRequestStart`，成功 `logChatRequestSuccess`，失败 `logChatRequestError`。
- `chatStream()`：同样记录 start / success / error。
- 日志中只记录模型、prompt 摘要 / 请求体（遵循现有 `gateway.logging.request-body` 开关），不记录密码与 `Authorization` 头。
- LangSmith trace 自动沿用现有 logger 实现。

---

## 8. 能力边界与 stub 实现

`OpenCodeProvider` 的 `GatewayProvider` 方法：

| 方法 | 行为 |
|---|---|
| `getProviderType()` | `ProviderType.OPENCODE` |
| `getSupportedModels()` | 模型清单元数据（动态缓存 / 静态兜底），对外 id 为 `OPENCODE/<id>` |
| `getSupportedCapabilities()` | `EnumSet.of(Capability.CHAT)` |
| `supportsModel(modelId)` | 按第 5.1 节规则解析并查清单 |
| `chat(command, modelName)` | 第 6、7 节流程 |
| `chatStream(...)` | 伪流式：调用 `chat()` 逻辑，成功时 `onChunk` 一次全量文本 + `finishReason="stop"`；失败调用 `onError.accept(...)`；不抛未捕获异常 |
| `imageGen(...)` | 返回 `ImageGenResult.builder().error("OpenCode provider does not support image generation").build()`，并记录 error 日志 |
| `imageEdit` / `imageCompose` | 使用接口默认实现（unsupported） |

流式细节：

- `ChatStreamChunk` 的 `id` 与 `ChatResult.id` 保持一致。
- 成功路径只发一个 chunk，`content` 为完整文本，`finishReason="stop"`，`usage=null`。
- 随后由 `ChatService` 调用 `onComplete`，`ChatController` 发送 `[DONE]`。
- 失败路径调用 `onError`，由 `ChatController` 发送错误事件并关闭连接。
- 注意 `ChatService.chatStream` 在 provider 返回后会无条件调用 `onComplete.run()`；provider 内部不要同时调用 `onError` 和正常 `onChunk`，避免错误后仍追加 `[DONE]`。

---

## 9. 兼容性与演进

### 9.1 当前兼容（opencode-cli v2.4.2）

- 协议：v2 HTTP API，Basic Auth，`Model.Ref = { providerID, id }`。
- 端点为 `/api/experimental/generate/text`，请求/响应按第 2.2 节。
- 模型清单 `GET /api/model` 按第 2.3 节。
- `opencode serve --port 4444` 由外部启动；gateway 只连接，不负责进程管理。
- 可选：启动后或健康检查时调用 `GET /api/info` 校验服务可达及版本；首版不强制阻断。

### 9.2 后续兼容策略

- 若 OpenCode 未来把 `/api/experimental/generate/text` 转为稳定路径或修改字段，只需调整 `OpenCodeClient` 与 DTO，不改 `OpenCodeProvider` 对上层暴露的 SPI。
- 若未来需要真流式，可新增 `OpenCodeSessionClient` 走 session + `/api/event`，作为可配置的替代策略；首版不实现。
- 若未来需要视觉，可在 `OpenCodeProvider` 增加 `Capability.VISION` 并接入 session/files 附件流程，同时调整模型能力声明；首版强制只暴露 `CHAT`。
- 模型清单继续动态拉取，静态兜底只是当前 v2.4.2 的 9 个免费模型快照，CLI 升级后无需改代码即可跟上（只要 `/api/model` 正常返回）。

---

## 10. 测试与验收

### 10.1 单元测试（不启动 Spring 上下文）

1. **模型 ID 解析**
   - `OPENCODE/deepseek-v4.1-flash-free`、`opencode/deepseek-v4.1-flash-free`、裸 ID 均匹配。
   - `OPENAI/xxx`、`ARK/xxx`、`OPENCODE/`、空、null、未知模型均拒绝。
2. **Prompt 拼接**
   - 单条 user 文本 → 原文，不加前缀。
   - system + user / 多轮 system+user+assistant+user → `[role]` 分块拼接。
   - 多 text part 用换行连接。
   - 包含 `image_url` → 返回明确错误且不构建上游请求。
3. **免费模型过滤**
   - `providerID=opencode`、`type=chat`、`enabled=true`、`cost` 全 0 → 保留（包括 `big-pickle`）。
   - 非免费（cost 非 0）→ 过滤。
   - `cost` 缺失且 id 以 `-free` 结尾 → 兜底保留。
   - 返回空数组时不覆盖已有快照。
4. **错误响应解析**
   - 解析 401 / 404 / 502 `ProviderRequestError`（`reason`、`status`、`retryAfterMs`）/ 503 的 `_tag` 与 `message`。
   - 非 JSON 响应回退为原文错误。
5. **静态兜底**
   - 服务端不可达时仍返回 9 个免费模型；`supportsModel` 对这些模型仍为 true。

### 10.2 客户端 HTTP 测试

使用 JDK 内置 `com.sun.net.httpserver.HttpServer` 或 Spring `MockRestServiceServer` 启动本地桩服务，验证：

- 请求路径为 `/api/experimental/generate/text`。
- `Authorization: Basic base64("opencode:password")` 正确。
- 请求体只包含 `prompt` 与 `model: { providerID: "opencode", id: "<裸ID>" }`，不含 `temperature` / `max_tokens` / `stream`。
- `GET /api/model` 请求带相同认证头。
- 2xx / 4xx / 5xx 与非法 JSON 的映射符合第 7 节。

### 10.3 手工冒烟（本机）

前置：

```powershell
$env:OPENCODE_PASSWORD = "你的密码"
opencode serve --port 4444
```

1. 启动 gateway（默认 8082）并确认 `GET /v1/models` 中出现 `OPENCODE/deepseek-v4.1-flash-free` 等免费模型。
2. 非流式调用：

```bash
curl -X POST http://localhost:8082/v1/chat/completions \
  -H "Authorization: Bearer gw-default-key-12345" \
  -H "Content-Type: application/json" \
  -d '{"model":"OPENCODE/deepseek-v4.1-flash-free","messages":[{"role":"system","content":"简洁回答"},{"role":"user","content":"你好"}]}'
```

3. 流式调用（`stream: true`）：确认收到单个 chunk + `finish_reason: "stop"` + `[DONE]`。
4. 三种模型写法都能路由到 OpenCode。
5. 停止 `opencode serve` 后调用：返回连接失败错误，不重试、不切 provider；gateway 仍可启动并返回静态模型清单。
6. 触发免费额度限流时：返回 429 的 `rate_limit` 上游 message 与 `retryAfterMs`，不自动重试。

### 10.4 验收标准

- [ ] `ProviderType` 新增 `OPENCODE`，`ProviderBeanConfig` 注册 provider，gateway 可正常启动。
- [ ] `application.yml` 含 OpenCode 配置段，密码来自 `OPENCODE_PASSWORD`，无硬编码密钥。
- [ ] 三种模型 ID 写法均可用；`/v1/models` 展示规范 ID `OPENCODE/<裸ID>` 且只列当前免费 chat 模型。
- [ ] 单条 user / system+user / 多轮消息按约定拼接；图片请求被明确拒绝。
- [ ] 非流式、伪流式均返回 OpenAI 兼容响应；`temperature` / `max_tokens` 不发给上游。
- [ ] 上游 401/404/429/502/503、连接失败、非法 JSON 均透传明确错误，不重试不回退。
- [ ] 动态模型刷新失败、空列表、服务未启动时均不破坏已有清单与静态兜底。
- [ ] 单测覆盖模型 ID 解析、prompt 拼接、免费过滤、错误解析与 HTTP 契约。
