# 04 · REST API、SSE / WebSocket 实时推送与 OpenAPI 契约规范

## 助手工具核验与真实性纠正（2026-12-07）

JSON 与 SSE 共用最多六轮工具调用及一次禁用工具的最终总结请求，纠正重试也占用该请求预算，总耗时仍受 `AI_TIMEOUT` 约束。模型可在同一响应中返回多个工具调用，服务端仍逐项执行；待确认卡片只来自真实的 `propose_actions` 结果，实际业务变更继续要求用户显式确认。

本轮记录成功执行的工具，并对部分中文卡片、直接写入、具体精力分数和团队空闲措辞做启发式检测；缺少提案或对应查询时，最多追加一次共享纠正提示。仍声称存在卡片而无提案时，最终回复补充“未生成卡片、尚未写入”说明；有提案却声称已写入时补充确认要求。该检测不保证覆盖全部措辞或验证数值准确性，纠正机会耗尽后也不保证模型遵从。SSE 增量是临时文本，纠正前文字可能已经发出；以 `done` 的完整响应或刷新后的持久化历史为准。

## 助手偏好与会话重命名（2026-12-06）

新增接口均为 `Assistant` Tag，沿用认证与 RFC 9457 错误响应，唯一契约来自 Huma v2：

| 方法与路径 | 生成 operationId | 请求 / 响应 |
| --- | --- | --- |
| `GET /api/v1/assistant/preferences` | `getAssistantPreferences` | `AssistantPreferencesDTO`：`schedulingHabits: string[]`、`voiceAutoSend: boolean`、`updatedAt: date-time` |
| `PUT /api/v1/assistant/preferences` | `updateAssistantPreferences` | `AssistantPreferencesRequest` 含完整 `schedulingHabits` 与 `voiceAutoSend`，返回保存后的 DTO |
| `PATCH /api/v1/assistant/sessions/{id}` | `renameAssistantSession` | `AssistantRenameSessionRequest {title}`，返回 `AssistantSessionDTO` |

习惯最多8条、每条去首尾空白后1–80个 Unicode runes；会话标题1–100个 runes。无偏好记录时不隐式建表行，返回 `schedulingHabits: []`、`voiceAutoSend: false`；`updatedAt` 为未保存的零值时间，客户端不将其当作实际保存时间。非法字段返回422，未认证401，不属于当前用户的会话404。偏好写入只使用认证身份，不接收客户端提供的 userId。

保存偏好后广播 `assistant.updated`，`WsAssistantUpdatedPayload.scope` 扩展为 `sessions | messages | providers | preferences`；新 scope 仅刷新当前账号的助手偏好。重命名成功广播 sessions，失败不广播。生成顺序：`go run ./cmd/export-openapi -out ../../contracts/openapi.json` → Web `npm run gen:api` → Android `scripts/gen-api.ps1`。双端使用生成 DTO，不引入替代模型。

JSON Send 和 SSE StreamMessage 每轮都查询当前用户习惯并注入本轮只读上下文，明确标注为非权威用户偏好。习惯不写入历史正文、不获取额外权限、不覆盖系统规则和真实工具核验；语音自动发送是用户显式保存的客户端交互偏好，提案仍需用户确认才执行。

`create_schedule` 首次标记 applied 时，在消息事务中按 `appliedResourceId` 与当前 `user_id` 读取真实日程并保存执行后的草稿快照，防止快捷跨日调整后历史仍跳到原日期。不存在或其他账号的资源不允许标记；原冲突/精力建议不作为执行后事实保留。幂等重试返回已保存快照，后续日程编辑不会重写本次执行审计。

## 助手封版：上下文预算与跨端同步（2026-12-06）

JSON 与 SSE 对话共用模型上下文构造：最多保留最近16条历史消息，历史文本总计不超过24000个 Unicode runes，包含转写、精简提案状态与省略提示。按时间从最早消息开始移除；单条最新消息仍超限时保留其末尾，保证中文/emoji 不被字节截断。发生裁剪时，在历史开头添加只读提示“更早的历史消息已省略，如需核对日程/精力/目标请调用工具查询真实数据”。提示不计入16条业务消息，但计入24000 runes。数据库完整历史、媒体仅保存元数据的规则均保持不变。

历史提案仅传 `proposalId`、`kind`、`status`、`summary`、可选 `appliedResourceId`，不重复发送救援差异、冲突数组或完整草稿。每次模型可见的工具结果 JSON 限制16 KiB；超限时在独立副本中缩短字符串、保留数组前缀，包装为 `{truncated:true, notice:"结果已截断…", result:…}`，仍是合法 JSON，明确要求缩小查询范围，不能推断没有冲突或没有更多记录。正式提案、真实业务数据及 API 响应不裁剪。这是确定性字符/字节预算，不声称等价于特定模型的 Token 计数。

OpenAI 兼容工具轮次接受省略/空/null content，按 index 合并工具名称与参数分帧；缺失调用ID时补齐，并在助手原生调用与工具响应中使用同一ID，保留 reasoning 字段。终止原因和最后一帧 delta 分离时继续聚合至 `[DONE]` 或有效 EOF；Gemini 保留原生调用签名。总结轮次无文本且已经生成提案时，返回“已生成待确认提案，请核对后确认；尚未执行任何日程变更。”并向 SSE 发送该增量；无提案的空回复仍视为上游失败。

新增第9类 WS 事件 `assistant.updated`，唯一契约为 `WsAssistantUpdatedPayload`：

```json
{"version":1,"eventId":"11111111-1111-4111-8111-111111111111","type":"assistant.updated","occurredAt":"2026-12-06T09:00:00Z","payload":{"userId":"22222222-2222-4222-8222-222222222222","scope":"messages","sessionId":"33333333-3333-4333-8333-333333333333"}}
```

| scope | 提交后触发时机 | 客户端刷新范围 |
| --- | --- | --- |
| sessions | 创建/重命名/删除会话成功 | 当前账号的会话列表 |
| messages | JSON/SSE 完整轮次事务提交；提案 applied/dismissed/reverted 实际状态提交 | 对应 sessionId 的消息与会话列表 |
| providers | 配置创建/编辑/删除、启用、切回系统默认事务提交 | 当前账号的个人配置和 capture capabilities |
| preferences | 个人排程习惯 / voiceAutoSend 保存成功 | 当前账号的助手偏好 |

`sessionId` 是可选 UUID，仅 messages 通常携带；缺省时客户端按消息范围失效处理。仅投递操作用户的所有在线连接，团队成员也无权接收；payload 只含这三个字段，不含消息正文、提案、名称、转写或密钥。失败/回滚不发事件；无状态变化的提案幂等重试不重复广播。SSE 广播在完整事务提交后、done 前，因此客户端不能把收到 WS 当作本地流已完成或取消依据。广播是缓存失效提示，HTTP/历史仍是事实来源。

## 助手规划/复盘与撤销增量（2026-12-06）

助手新增两种只读工具，继续使用当前认证用户的领域服务，不新增模型可调用的业务写工具：

| 工具 | 参数 | 数据与边界 |
| --- | --- | --- |
| `list_planning_backlog` | `includeCompleted?: boolean` | 复用 `planning.ListGoals` 与非归档 `ListMicrotasks`；默认排除完成的微任务，最多返回50条。目标含真实标题、截止日期、优先级与步骤进度；微任务含目标关联、时长、认知负荷和标签。不会修改微任务完成状态。 |
| `get_review_summary` | `from`, `to`，严格 `YYYY-MM-DD` | 本地日期闭区间最多31天，复用 `review.Summary`；返回真实日程分类时长、已存精力趋势、救援、专注准确度/目标分钟数与穿戴新鲜度。缺失值保持 null/空集合，不补造生理数据。 |

SSE 工具标签分别为“读取目标与微任务”和“读取复盘统计”。模型通过规划、精力与日程工具核验后才能生成待确认安排。`create` / `update` 的工具 schema 支持可选 `presentation`；关联 `goalId` 必须属于当前用户，真实目标标题由服务端回填，不存在或越权关联剥离。`uiContext` 仍只是非权威提示。

`AssistantActionProposal.status` 扩展为 `pending | applied | dismissed | reverted`，`AssistantUpdateProposalRequest.status` 为 `applied | dismissed | reverted`。状态 PATCH 保持原端点，在属主限定的行锁事务中转换：

| 原状态 | 可接受转换 |
| --- | --- |
| pending | applied 或 dismissed；不能直接 reverted |
| applied | reverted；同 applied/同资源的原有幂等重试保留；不能 dismissed |
| dismissed | 原有同状态幂等重试；不能 reverted 或 applied |
| reverted | 重复 reverted 幂等；不能再次 applied |

`applied -> reverted` 保留原 `appliedResourceId` 审计信息。状态 PATCH 只记录客户端已经完成的业务结果，不代替删除或快照回滚；客户端必须先执行 `DELETE /schedule/items/{id}` 或 `POST /schedule/rescue/undo`，再标记 reverted。新建撤销保留精确 `X-Expected-Updated-At` 版本，救援撤销复用快照完整性/冲突事务。真实删除404可视为已经删除；范围查询中找不到日程不能等同删除404，因为日程可能已移出原时段。

批量确认是双端客户端逐项复用现有业务接口，不增加无校验批量写端点。仅同条消息下至少2项安全的新建/更新参与，5分钟有效期、冲突、编辑重检、幂等与版本防线均保留。批量创建/更新额外携带可选布尔请求头 `X-Require-Conflict-Free: true`，服务端在既有用户行锁事务内拒绝任何现存硬/软重叠，防止批内先成功项使后续项产生未同意的软重叠；半开相邻区间仍可执行。普通调用省略该头，沿用原有行为。幂等重放先返回已有业务结果，不能因重放时新增冲突而重复落库。撤销或应用的业务结果不明时不能盲目重发；业务成功而状态 PATCH 失败时只重试状态同步。

## SSE 对话与 UI 情境增量契约（2026-12-06）

新增 `POST /api/v1/assistant/sessions/{id}/messages/stream`；原 `POST /api/v1/assistant/sessions/{id}/messages` 保持 JSON 请求/响应兼容。两者共用 `AssistantSendMessageRequest`、属主检查、限流、附件/能力校验、最多六轮工具调用和最终完整轮次事务。类型唯一来源是 Huma 的 `assistant.go` 与 `RegisterExtraSchemas`，导出 `contracts/openapi.json` 后生成 Web `schema.d.ts` 和 Android Kotlin 模型，客户端不手写替代 DTO。

请求新增可选 `uiContext?: AssistantUIContext`，内部五个字段均可省略：

| 字段 | 格式 / 限制 | 含义 |
| --- | --- | --- |
| `activeRoute` | string，最长 100 字符 | 当前页面路径 |
| `focusedDay` | date，`YYYY-MM-DD` | 用户浏览的本地自然日 |
| `selectedItemId` | UUID | 当前选择的日程 |
| `selectedItemTitle` | string，最长 200 字符 | 所选日程的界面标题 |
| `activeWorkspaceId` | UUID | 当前团队工作区 |

`uiContext` 是用户提供的非权威提示，只附入本轮只读上下文；不作为权限、日程事实或调度结果。模型遇到“这天”“这个日程”仍需通过 `list_schedules` / `get_energy_context` 核验，服务端所有工具继续按认证 `user_id` 或工作区成员关系查询。

响应为 `text/event-stream; charset=utf-8`。每帧的 `event:` 等于 `type`，`data:` 是完整 `AssistantStreamEvent` JSON 信封 `{ "type": "…", "payload": { … } }`，不是裸 payload。`AssistantStreamPayload` 按事件使用以下可选字段：

| `type` | 本事件 payload | 时机 |
| --- | --- | --- |
| `transcript` | `{ text }` | 音频转写完成 |
| `tool_start` | `{ name, label }` | 开始只读工具步骤 |
| `tool_done` | `{ trace: AssistantToolTrace }` | 工具完成，含名称、耗时、成功状态和安全摘要 |
| `delta` | `{ content }` | 新增回复文本片段 |
| `done` | `{ response: AssistantSendMessageResponse }` | 完整轮次提交后，含用户/助手消息、工具记录及待确认提案 |
| `error` | `{ code, message }` | 已开启流内的标准错误通知 |

例如 `event: delta\ndata: {"type":"delta","payload":{"content":"正在核对安排"}}\n\n`。注释心跳为 `: keepalive\n\n`，不承载业务事件。流建立前的错误仍返回 RFC 9457 `application/problem+json`；流已开始后的错误通过 `error` 事件表达。Gemini 使用 `:streamGenerateContent?alt=sse`；OpenAI 兼容接口使用 `stream:true` 并聚合分片工具参数，忽略 stream 的兼容网关可按普通 JSON 解析并一次发出文本增量。

HTTP Handler 复用 Bearer JWT 鉴权和 capture-aware body 上限，仅为该精确 POST 路径开放默认 6 MiB；普通消息和 capture parse 仍保留各自的 6 MiB 配置，全局保持 2 MiB。响应设置 `Cache-Control: no-cache, no-transform`、`Connection: keep-alive`、`X-Accel-Buffering: no`；通过 `http.NewResponseController(w).SetWriteDeadline(time.Time{})` 清除本连接写截止，每次事件立即 Flush，每 15 秒发送心跳。两级 Nginx 的 stream 精确路径关闭响应缓冲和请求缓冲，保留路径限定的 6 MiB、HTTP/1.1 与长流超时，不放宽全局请求上限。

取消会中断上游请求及尚未提交的轮次；提交前不保存残缺助手消息、半成品提案或业务回执。完整事务提交后才发 `done`，因此“提交完成、done 丢失”仍可能发生；停止、流截断或结果不明时客户端恢复输入，要求刷新历史核对，不自动重发本轮或切回普通 POST。SSE 只生成待确认建议，实际业务执行、5 分钟重检、冲突/版本校验和回执防重机制保持原路径。交付证据与边界见 [SSE 与情境联动交付记录](plans/2026-12-06-assistant-stream-delivery.md)。

## 对话式 AI 调度助手契约（2026-12-06）

Huma 定义见 [assistant.go](../services/server/internal/api/assistant.go)，生成到唯一 [OpenAPI](../contracts/openapi.json)，Tag 为 `Assistant`。新增 13 个认证操作：`GET/POST /assistant/providers`；`PATCH/DELETE /assistant/providers/{id}`；`POST /assistant/providers/{id}/activate`、`/assistant/providers/use-system-default`、`/assistant/providers/test`；`GET/POST /assistant/sessions`；`DELETE /assistant/sessions/{id}`；`GET/POST /assistant/sessions/{id}/messages`；`PATCH /assistant/sessions/{id}/messages/{messageId}/proposals/{proposalId}`。以上均以 `/api/v1` 为前缀。

Provider LIST/GET 返回掩码，永不返回密钥。编辑表单省略或留空 apiKey/asrApiKey 保留原密文。测试支持 providerId、config，或两者同时传入以在保留旧密钥时测试修改后的表单；测试不会保存或启用。生效顺序为个人激活配置、系统默认、禁用；原 capture capabilities 增加 configSource、activeProfileId/name、systemDefaultAvailable，原 parse 保持兼容并走同一路由。

消息输入为 text、最多三个图片/音频附件、clientNow 和 timezone；输出持久化的 userMessage、assistantMessage、toolTraces 和 actionProposals。工具最多六轮，总耗时受 AI_TIMEOUT 约束；日程查询跨度最多31天。精力工具只读取已保存快照，缺失时 available=false，不凭空生成分数。团队推荐复用隐私投影与只读求解路径。会话轮次用独立 PostgreSQL 连接的 advisory lock 串行化，网络调用不持有事务或耗尽业务连接池。

提案种类为 create_schedule、update_schedule、cancel_schedule、apply_rescue、confirm_meeting，初始 pending，可确认 applied 或忽略 dismissed；本轮新增 applied 转 reverted，详细规则见上节。同状态同资源重复标记幂等，非法状态转换返回409。执行必须由用户点击后调用既有业务端点。新建发送 `Idempotency-Key: proposal.id`；修改/取消发送 `X-Expected-Updated-At: item.updatedAt`（RFC3339Nano 精确版本）；救援和会议使用原有幂等键/基线/冲突校验。业务成功后单独标记提案，标记失败只重试标记。

全局请求仍为2MiB，仅 POST capture parse、POST assistant session messages 及其 `/stream` 增量路径放行6MiB（代理两层也按路径限定）；单附件解码后不超过3MiB。权限越界返回404/401，格式422、限流429、禁用503、上游失败502、超时504。

> **对应后端模块**：`services/server/internal/api/`、`services/server/internal/realtime/`、`services/server/cmd/export-openapi/`  
> **契约定义源码**：[services/server/internal/api/contracts.go](../services/server/internal/api/contracts.go)、[services/server/internal/api/routes.go](../services/server/internal/api/routes.go)  
> **契约产物说明**：[contracts/README.md](../contracts/README.md)（导出生成 `contracts/openapi.json`）  
> **目标**：以 OpenAPI 3.1 为唯一编译期真相源（Single Source of Truth），定义完备的 REST 资源边界、双端自适应认证契约、RFC 9457 统一错误字典与 WebSocket 实时协同协议。

---

## 1. 契约先行开发流程（Contract-First）

1. **强类型 Go 结构体唯一真源**：服务端在 [services/server/internal/api/contracts.go](../services/server/internal/api/contracts.go)、[enums.go](../services/server/internal/api/enums.go)、[errors.go](../services/server/internal/api/errors.go)、[ws.go](../services/server/internal/api/ws.go) 与 [routes.go](../services/server/internal/api/routes.go) 中使用 `Huma v2` 定义全部 Request / Response DTO、共享 `$ref` 枚举组件与 WebSocket 事件 Payload（已关闭 Request/Response `$schema` 注入与可空数组 `DefaultArrayNullable = false`）。
   - 所有物理时间戳统一为 `RFC 3339 / ISO-8601` UTC 字符串（例：`2026-11-18T13:00:00Z`）；
   - 所有本地日历日期统一为 `YYYY-MM-DD` 字符串（例：`2026-11-18`）；
   - 日程 / 会议时长使用整型分钟数 `durationMinutes`，实际专注片段使用整型秒数 `durationSeconds`，复盘专注分钟为 `sum(durationSeconds) / 60` 浮点数；**严禁**出现像素高度或前端颜色整数。
2. **一键导出 OpenAPI 3.1 契约锁**：后端修改任何路由、参数或响应结构后，必须立即执行导出命令更新 `contracts/openapi.json`：
   ```powershell
   cd services/server
   go run ./cmd/export-openapi -out ../../contracts/openapi.json
   ```
3. **双端代码生成与编译期门禁**：
   - **Web 端 (`apps/web`)**：通过 `openapi-typescript` 生成 `src/api/schema.d.ts`，配合 `openapi-fetch` 进行全链路强类型调用。
   - **Android 端 (`apps/android`)**：通过 OpenAPI Generator 生成 `Kotlinx Serialization + Retrofit` 接口与 DTO。
   - **铁律**：严禁在 Web 或 Android 端手写与 `contracts/openapi.json` 漂移的私有接口 DTO。

---

## 2. REST API 端点全量规范（基础路径 `/api/v1`）

### 2.1 健康检查、认证与会话 (`/health`, `/auth/*`)

| # | 方法与路径 | 鉴权 | 核心请求字段 (Query / Body) | 核心响应字段 | 语义与关键状态码 |
| --- | --- | --- | --- | --- | --- |
| 1 | `GET /health` | 公开 | — | `ok`, `version`, `dbStatus`, `serverTime` | 数据库连通性探针；异常返回 `503 ProblemDetail (SERVICE_UNAVAILABLE)` |
| 2 | `POST /auth/register` | 公开 | `email`, `verificationCode`, `displayName`, `password(>=8)`, `timezone?`, `deviceName?` | `accessToken`, `expiresInSeconds`, `refreshToken`, `user` + `Set-Cookie` | 创建账号并初始化默认 `energy_profiles`；邮箱已存在返 `409 EMAIL_ALREADY_EXISTS` |
| 3 | `POST /auth/login` | 公开 | `email`, `password`, `deviceName?` | `accessToken`, `expiresInSeconds`, `refreshToken`, `user` + `Set-Cookie` | Argon2id 校验，创建新令牌族 (`family_id`)；凭证错误返 `401 INVALID_CREDENTIALS` |
| 4 | `POST /auth/refresh` | 公开 | `refreshToken?` (可选 Body) 或 `Cookie: rc_refresh_token`, `deviceName?` | `accessToken`, `expiresInSeconds`, `refreshToken`, `user` + `Set-Cookie` | **令牌轮换**：旧令牌立即作废并签发同族新令牌；检测到已轮换令牌被重放则吊销整族并返 `401 TOKEN_REUSE_DETECTED` |
| 5 | `POST /auth/logout` | Bearer | `refreshToken?` (可选 Body) 或 `Cookie: rc_refresh_token` | `204 No Content`（并清除 Cookie） | 吊销当前设备 Refresh Token 并下发 `Max-Age=0` Cookie |
| 6 | `GET /auth/me` | Bearer | — | `id`, `email`, `displayName`, `timezone`, `themeMode`, `createdAt`, `updatedAt` | 获取当前登录用户档案 |
| 7 | `PATCH /auth/me` | Bearer | `displayName?`, `timezone?`, `themeMode?` (`'system'\|'light'\|'dark'`) | 更新后的 `UserProfile` | 更新个人显示名称、IANA 时区或主题偏好 |
| 8 | `POST /auth/ws-ticket` | Bearer | — | `ticket`, `expiresAt` | **WebSocket 握手票据**：签发 30 秒有效、单次消费即销毁的短效票据 |

#### 双端 Refresh Token 自适应契约（Web Cookie + Android JSON Body）

1. **双轨签发（`POST /auth/register`、`POST /auth/login`、`POST /auth/refresh`）**：
   - **JSON Body 返回 `refreshToken`**：供 Android 客户端读取并加密存入 Jetpack `EncryptedDataStore`（硬件 Keystore 背书）。
   - **HTTP Header 写入 `HttpOnly` Cookie**：同时下发 `Set-Cookie: rc_refresh_token=<token>; HttpOnly; SameSite=Lax; Path=/api/v1/auth; Max-Age=1209600`（生产 HTTPS 环境强制附加 `Secure`）。Web 端仅在内存（Zustand memory state）持有 15 分钟有效期的 `accessToken`，由浏览器自动托管 `rc_refresh_token` Cookie，彻底杜绝 `localStorage` 暴露长效令牌的 XSS 风险。
2. **自适应提取优先级（`POST /auth/refresh`、`POST /auth/logout`）**：
   - 请求体中的 `body.refreshToken` 定义为**可选字段（optional）**。
   - **读取顺序**：服务端**优先读取 `body.refreshToken`**（Android 端显式传参）；若 `body.refreshToken` 为空字符串或未传，则**自动回退读取请求 Cookie `rc_refresh_token`**（Web 端通过 `credentials: 'include'` 自动携带）。
   - 若两处均无令牌或令牌已过期，返回 `401 INVALID_REFRESH_TOKEN`。

数据库故障不是无效凭据：登录读取密码及刷新读取令牌失败时，使用现有契约已声明的 `500 INTERNAL_SERVER_ERROR`（`application/problem+json`），不返回 `401 INVALID_CREDENTIALS` / `INVALID_REFRESH_TOKEN`。响应不包含底层 SQL 诊断，也不写入新的会话 Cookie；原始原因留给服务端诊断。不存在账号/令牌、密码不匹配等真实鉴权失败仍保持 401。本规则不改变请求、响应 DTO 或令牌轮换协议。

---

### 2.2 穿戴生理上报与精力模型 (`/biometrics/*`, `/energy/*`)

| # | 方法与路径 | 鉴权 | 核心请求字段 (Query / Body) | 核心响应字段 | 语义与关键状态码 |
| --- | --- | --- | --- | --- | --- |
| 9 | `POST /biometrics/samples/batch` | Bearer | `samples[1..500]`: `{sourceType, metricType, recordedAt, endAt?, numericValue, unit, sleepStage?, externalId, metadata?}` | `acceptedCount`, `deduplicatedCount`, `latestEnergy` | **强制 `externalId` 必填**；单批 `1..500` 条；按唯一索引幂等去重；越界伪影返 `422 INVALID_BIOMETRIC_SAMPLE`；入库后实时返回 `latestEnergy` |
| 10 | `POST /biometrics/replay-seed` | Bearer | `scenario` (`'well_rested'\|'sleep_deprived'\|'high_stress'`), `day` (`YYYY-MM-DD`) | `scenario`, `day`, `seededCount`, `latestEnergy` | 显式注入 `sourceType='replay_demo'` 的测试回放样本并实时返回重算后的 `latestEnergy` |
| 11 | `GET /energy/today` | Bearer | Query: `day?` (`YYYY-MM-DD`, 默认用户本地今日) | `localDay`, `timezone`, `computedAt`, `score`, `tier`, `dataFreshness`, `drivers`, `hourlyCurve[]`, `focusShields[]`, `overloadAlert?`, `diagnostics` | 返回当日精力电量、四因子贡献拆解、本地自然日带 UTC 时间戳预测曲线（常规 24 点，DST 切换日 23/25 点）、专注保护盾、过载预警与穿戴基线诊断 |
| 12 | `GET /energy/profile` | Bearer | — | `userId`, `workStartMinute`, `workEndMinute`, `chronotype`, `preferredFocusWindows[]`, `minRecoveryBufferMin`, `hrvBaselineMs?`, `rhrBaselineBpm?`, `updatedAt` | 获取当前用户的节律配置与 14 日滑动生理基线 |
| 13 | `PUT /energy/profile` | Bearer | `workStartMinute`, `workEndMinute`, `chronotype`, `preferredFocusWindows[]`, `minRecoveryBufferMin` | 更新后的 `EnergyProfile` | 校验 `workEndMinute > workStartMinute` 及专注窗边界（越界返 `422 INVALID_WORK_HOURS`），保存后同步触发当日精力重算 |

#### 穿戴上报与精力响应契约细则

1. **`POST /biometrics/samples/batch` 的 `externalId` 确定性幂等规则**：
   - `externalId` 为**必填非空字符串**（缺失或为空返回 `422 VALIDATION_FAILED`）：
     - **Health Connect 通道 (`sourceType = 'health_connect'`)**：传入系统 `Record.metadata.id`（对拆分的睡眠分期记录传入 `hc:{sleepSessionId}:stage:{stageIndex}:{startEpochSec}`）。
     - **BLE GATT 通道 (`sourceType = 'ble_gatt'`)**：Android 端在入队 Room `pending_biometrics` 前，必须按 60 秒聚合窗口构造 `ble:{deviceHash}:{metricType}:{recordedAtEpochSec}`（例：`ble:9f86d081:hrv_rmssd:1795012200`）。
   - 服务端通过 `uq_biometrics_external (user_id, source_type, metric_type, external_id)` 执行幂等写入，保障弱网重传零脏数据。
   - 生理值、单位或时间区间无效时整批拒绝且不部分写入；`422 INVALID_BIOMETRIC_SAMPLE` 在 `errors[].location` 中返回首个无效点的字段位置（例如 `body.samples[1].numericValue`），供离线队列隔离该点后重试其余样本。结构性校验仍使用 `422 VALIDATION_FAILED`。
2. **`GET /energy/today`（及 `latestEnergy`）完整响应结构**：
   ```json
   {
     "localDay": "2026-11-18",
     "timezone": "Asia/Shanghai",
     "computedAt": "2026-11-18T06:30:00Z",
     "score": 82,
     "tier": "peak",
     "dataFreshness": "live_wearable",
     "drivers": {
       "sleepRecoveryScore": 39.5,
       "autonomicDeltaScore": 11.0,
       "circadianScore": 24.0,
       "cognitiveLoadDrainScore": 6.5,
       "recoveryBufferBonusScore": 4.0,
       "sleepDurationMinutes": 465,
       "recentHrvRmssdMs": 62.4,
       "recentRestingHrBpm": 56.0,
       "summary": "昨夜深睡充足，晨间 HRV 高于个人 14 日基线 +1.3σ，当前处于上午心流峰值区。"
     },
     "hourlyCurve": [
       { "hourStartAt": "2026-11-17T16:00:00Z", "score": 48, "tier": "strained" },
       { "hourStartAt": "2026-11-18T01:00:00Z", "score": 84, "tier": "peak" }
     ],
     "focusShields": [
       {
         "startAt": "2026-11-18T01:00:00Z",
         "endAt": "2026-11-18T03:30:00Z",
         "avgScore": 85,
         "source": "preferred_window"
       }
     ],
     "overloadAlert": null,
     "diagnostics": {
       "lastSyncedAt": "2026-11-18T06:28:15Z",
       "primarySource": "health_connect",
       "baselineReadyDays": 14,
       "hrvBaselineMs": 54.2,
       "rhrBaselineBpm": 58.0
     }
   }
   ```

---

### 2.3 个人日程与突发救援 (`/schedule/*`)

| # | 方法与路径 | 鉴权 | 核心请求字段 (Query / Path / Body) | 核心响应字段 | 语义与关键状态码 |
| --- | --- | --- | --- | --- | --- |
| 14 | `GET /schedule/items` | Bearer | Query: `from` (RFC3339), `to` (RFC3339), `includeCancelled?` (bool) | `items[]`, `baselineLocalDay`, `baselineVersion` | **强制校验 `to - from <= 62 days`**（超限返 `422 RANGE_TOO_LARGE`）；返回时间窗内日程、乐观锁锚定日与 48h 基线版本 |
| 15 | `POST /schedule/items` | Bearer | Header: `Idempotency-Key?`, `X-Require-Conflict-Free?`（bool，默认false）；Body: `title`, `notes?`, `category`, `cognitiveLoad`, `flexibility`, `startAt`, `endAt`, `deadlineAt?`, `reminderMinutes?`, `allowOverlap?`, `presentation?` | `item`, `baselineLocalDay`, `baselineVersion` | `endAt <= startAt` 返 `422 INVALID_TIME_RANGE`；普通调用与未取消的 `hard_locked` 或已确认 `meeting` 重叠且 `allowOverlap != true` 时返 `409 CONFLICT_SCHEDULE_OVERLAP`；严格头为true时，在事务内拒绝任何软/硬重叠且优先于allowOverlap |
| 16 | `PATCH /schedule/items/{id}` | Bearer | Path: `id`; Header: `X-Expected-Updated-At?`, `X-Require-Conflict-Free?`（bool，默认false）；Body: `title?`, `notes?`, `category?`, `cognitiveLoad?`, `flexibility?`, `status?`, `startAt?`, `endAt?`, `deadlineAt?` (可传 `null`), `clearDeadline?`, `reminderMinutes?`, `allowOverlap?`, `presentation?` | `item`, `baselineLocalDay`, `baselineVersion` | `status` 仅允许 `'planned'\|'in_progress'\|'completed'\|'cancelled'`；传 `deadlineAt: null` 或 `clearDeadline: true` 可清除截止时间；团队关联会议仅可改 `notes`/`reminderMinutes` 或标 `'completed'`（改时间或取消返 `409 MEETING_MANAGED_BY_PROPOSAL`）；严格头在同一版本校验事务内阻断其他未取消日程的软/硬重叠 |
| 17 | `DELETE /schedule/items/{id}` | Bearer | Path: `id` | `204 No Content` | 软删除置 `status = 'cancelled'`（释放 GiST 区间）；团队关联会议直接删返 `409 MEETING_MANAGED_BY_PROPOSAL` |
| 18 | `POST /schedule/rescue/options` | Bearer | `day` (`YYYY-MM-DD`), `triggerReason`, `urgentTask?`: `{title, notes?, durationMinutes, cognitiveLoad, deadlineAt}` | `day`, `baselineVersion`, `options[]` (默认 3 套, `minItems: 1`) | 纯函数预演不写库；`deadlineAt <= now` 返 `422 DEADLINE_IN_PAST`；产出对比方案与 `optionHash` |
| 19 | `POST /schedule/rescue/apply` | Bearer | Header: `Idempotency-Key?`; Body: `day`, `baselineVersion`, `strategy`, `triggerReason`, `urgentTask?`, `expectedOptionHash?` | `snapshotId`, `strategy`, `baselineLocalDay`, `baselineVersion`, `appliedItems[]` | **禁止客户端传 `afterItems[]`**；单事务锁 `users` 行、校验 48h `baselineVersion`（过期返 `409 STALE_BASELINE_VERSION`）、服务端确定性重算并落库日程与 `rescue_snapshots` |
| 20 | `POST /schedule/rescue/undo` | Bearer | `snapshotId` | `snapshotId`, `status` (`'reverted'`), `baselineLocalDay`, `baselineVersion`, `restoredItems[]` | 单事务校验 `status == 'applied'`（已撤销返 `409 ALREADY_REVERTED`）且还原 `before_items` 不与新增 `hard_locked / meeting` 冲突（冲突返 `409 SNAPSHOT_RESTORE_CONFLICT`） |
| 21 | `GET /schedule/rescue/history` | Bearer | Query: `limit?` (`1..50`, 默认 `20`), `cursor?` | `snapshots[]`, `nextCursor?` | 分页查看近期救援采纳与撤销历史记录 |

#### 个人日程与救援契约细则

#### 多模态 AI 快速录入（只读草稿）

新增认证 `GET /schedule/capture/capabilities` 与 `POST /schedule/capture/parse`，归入 Schedule Tag。唯一 DTO 源为 `internal/api/capture.go`，Web 和 Kotlin 都从导出的 OpenAPI 生成；JSON 请求包含 `text`、最多 3 个 `{kind,mimeType,dataBase64}`、RFC 3339 `clientNow`、IANA `timezone` 与最多 20 个 `previousDrafts`。该 POST 与助手普通消息、流式消息精确路径使用 `AI_CAPTURE_MAX_BODY_BYTES`（默认 6 MiB），全局 `MAX_REQUEST_BODY_BYTES` 保持 2 MiB。单附件解码后最多 3 MiB；仅 JPEG/PNG/WebP 和 MP4/M4A/MPEG/WebM/OGG/WAV 音频。

capabilities 返回真实 Provider、启用状态、文字/图片/音频能力、非空 `supportedAudioMimeTypes` 数组及媒体数量/大小/60 秒时长限制。Gemini 支持白名单音频；OpenAI 原生 input_audio 仅 WAV/MP3，配置独立 ASR 后可接收手机 MP4/M4A 等容器。双端按实际容器能力启用录音，不将不支持的格式伪装成支持。未配置 Provider 或密钥返回 `enabled:false`，parse 返回 `503 AI_CAPTURE_DISABLED`。按认证 user_id 令牌桶默认每分钟 12 次，超限 `429 TOO_MANY_REQUESTS`；上游失败 `502 AI_UPSTREAM_FAILED`，超时 `504 AI_UPSTREAM_TIMEOUT`；载荷超限 413，输入/枚举/时区无效 422。错误遵循 RFC 9457，不暴露密钥、媒体或上游响应原文。

响应为 `{transcript,drafts,warnings}`。`CaptureDraft` 复用日程创建字段，增加非空数组 `missingFields`、`conflicts`，可选 `energyAdvice` 与 `rescuePrefill`，以及 `suggestedAction`。模型只能提供原始草稿，服务端拒绝未知/重复字段、非法枚举和时间，统一 UTC，重新查询用户日程的半开 `tstzrange` 重叠及已存最新 `energy_snapshots` 整点曲线；不生成穿戴分数。无快照时省略 energyAdvice，已有基线/回放来源保留原始 dataFreshness。服务端以账号时区识别精力快照 local_day。

无冲突 `create_direct`；普通重叠 `confirm_overlap`，需用户明确允许；紧急或硬锁定的新任务重叠固定/会议或可移动日程 `trigger_rescue`。可执行的 Rescue 预填直接使用既有 `RescueOptionsRequest`，不提交方案结果。时长不在 15–480 分钟内或截止已过时，保留草稿、发出 warning 并禁用救援入口，引导调整后重新解析。草稿之间重叠通过 warnings 提醒。previousDrafts 仅保留编辑字段，忽略并重新生成客户端带回的冲突、精力及动作建议。修改草稿后双端重新请求解析以更新建议。

附件和草稿不落库；parse 不写入日程、快照或实时事件。双端显式确认后逐条复用 `POST /schedule/items`，创建接口再次执行事务冲突检查。救援始终走 options → 显式 apply → undo，禁止解析时静默移动或覆盖已有安排。失败保留输入；无法确认是否已提交时停止后续批次并要求核对日历，不能自动重试创建。

- **日程显示属性**。`SchedulePresentation` 随个人日程、变更回执和救援快照返回。`attributeTag` 取 [OpenAPI 枚举](../contracts/openapi.json) 值，颜色在客户端映射。`goalId` 和 `goalTitle` 成对传递。PATCH 省略 `presentation` 时保留现有值，传对象时整体替换，传 `{}` 时清除全部显示属性。Android 编辑标签时保留已有的目标关联，团队托管日程只发送允许修改的字段。

1. **`PATCH /schedule/items/{id}` 状态枚举与团队会议边界（修复枚举冲突）**：
   - `schedule_items.status` 严格对齐数据库 `CHECK` 约束，仅允许 4 个枚举值：`'planned' | 'in_progress' | 'completed' | 'cancelled'`（**不存在 `'declined'`**）。
   - 对于由团队协同排会生成的日程（`meetingProposalId != null`）：
     - 参会人接受或拒绝会议**必须**通过 `POST /workspaces/{id}/meetings/{proposalId}/respond` 执行（当 `responseStatus = 'declined'` 时，由服务端在同一事务内将该用户的 `schedule_items.status` 置为 `'cancelled'`）；
     - 组织者或管理员取消会议**必须**通过 `POST /workspaces/{id}/meetings/{proposalId}/cancel` 执行；
     - 个人在 `/schedule/items/{id}` 仅允许修改 `notes`、`reminderMinutes` 或将状态标记为 `'completed'`。
2. **`POST /schedule/rescue/options` 的 `RescueOption` 结构定义**：
   - 固定返回 3 个方案（`strategy` 分别为 `'protect_deadline'`、`'protect_recovery'`、`'minimize_changes'`），每个 `RescueOption` 结构如下：
     - `strategy`: `'protect_deadline' | 'protect_recovery' | 'minimize_changes'`
     - `optionHash`: `string`（方案 `diffItems` 的确定性 SHA-256 指纹）
     - `feasible`: `bool`（无逾期且满足全部硬约束时为 `true`）
     - `movedCount`: `int`（在当日内调整起止时间的任务数）
     - `deferredCount`: `int`（顺延至次日工作窗的任务数）
     - `recoveryMinutes`: `int`（方案保障的恢复缓冲总分钟数）
     - `overdueRiskCount`: `int`（存在晚于 `deadlineAt` 风险的任务数）
     - `summary`: `string`（可读方案权衡摘要）
     - `diffItems[]`: 每项包含 `{ op: 'create' | 'move' | 'defer' | 'unchanged', itemId?: UUID, title: string, category: ScheduleCategory, cognitiveLoad: CognitiveLoad, flexibility: Flexibility, beforeStartAt?: RFC3339, beforeEndAt?: RFC3339, afterStartAt: RFC3339, afterEndAt: RFC3339, reasonCode: string, reasonLabel: string }`
3. **`POST /schedule/rescue/apply` 安全重算事务（修复客户端传 `afterItems[]` 漏洞）**：
   - 客户端**只允许**传 `{ day, baselineVersion, strategy, triggerReason, urgentTask?, expectedOptionHash? }`，**严禁**由客户端直接上传修改后的 `afterItems[]` 数组。
   - 服务端在单个 PostgreSQL 事务中执行：
     1. `SELECT id FROM users WHERE id = $1 FOR UPDATE` 锁定当前用户行；
     2. 查询用户目标 48h 窗口内有效日程并重算当前 `baselineVersion`，若与请求 `baselineVersion` 不一致，立即回滚并返回 `409 STALE_BASELINE_VERSION`；
     3. 调用 `RescueEngine.BuildOptions` 纯函数确定性重算指定 `strategy` 的方案（若请求携带 `expectedOptionHash` 且与重算出的 `optionHash` 不匹配，同样返回 `409 STALE_BASELINE_VERSION`）；
     4. 原子更新 `schedule_items` 并插入 `rescue_snapshots (status = 'applied', before_items, after_items)`。

---

### 2.4 团队空间与协同排会 (`/workspaces/*`)

| # | 方法与路径 | 鉴权 | 核心请求字段 (Query / Path / Header / Body) | 核心响应字段 | 语义与关键状态码 |
| --- | --- | --- | --- | --- | --- |
| 22 | `POST /workspaces` | Bearer | `name` (`1..64`), `description?`, `privacyLevel?` | `Workspace`（含 `inviteCode`、`myRole='owner'` 及 `myPrivacyLevel`） | 创建团队工作区并自动将创建者设为 `owner` |
| 23 | `GET /workspaces` | Bearer | — | `workspaces[]`（含 `memberCount`、`myRole` 与 `myPrivacyLevel`） | 列出当前用户已加入的全部工作区 |
| 24 | `POST /workspaces/join` | Bearer | `inviteCode`, `privacyLevel?` | `Workspace` | 凭邀请码加入工作区；无效码返 `404 INVITE_CODE_NOT_FOUND`，已加入返 `409 ALREADY_WORKSPACE_MEMBER` |
| 25 | `PATCH /workspaces/{id}/me` | Bearer | Path: `id`; Body: `privacyLevel` (`'busy_only'\|'energy_tier'\|'full_title'`) | `WorkspaceMember`（含 `workspaceId`, `userId`, `displayName`, `role`, `timezone`, `privacyLevel`, `joinedAt`） | 修改个人在该团队公开的隐私投影级别，触发 `workspace.availability_changed` |
| 26 | `GET /workspaces/{id}/members` | Bearer | Path: `id` | `workspaceId`, `members[]`: `{userId, displayName, role, timezone, privacyLevel, joinedAt}` | **工作区成员名册**：供排会选人组件独立加载；非成员返 `403 FORBIDDEN_NOT_WORKSPACE_MEMBER` |
| 27 | `GET /workspaces/{id}/availability` | Bearer | Path: `id`; Query: `from` (RFC3339), `to` (RFC3339), `memberIds?` | `workspaceId`, `from`, `to`, `members[]`: `{userId, displayName, timezone, privacyLevel, workStartMinute, workEndMinute, slots[], energyBuckets[]?}` | **强制校验 `to - from <= 14 days`**（超限返 `422 RANGE_TOO_LARGE`）；**严格脱敏投影**：绝不含精力 `score` 或生理原值 |
| 28 | `POST /workspaces/{id}/meetings/recommend` | Bearer | Path: `id`; Body: `title`, `description?`, `durationMinutes` (`15..480`), `cognitiveLoad`, `participantIds[]`, `optionalIds[]?`, `searchFrom`, `searchTo`, `respectFocusShields?`, `maxResults?` (`1..10`, 默认 `3`) | `recommendations[]`, `blockingDiagnostics[]` | **强制校验 `searchTo - searchFrom <= 14 days`**；求解黄金协同窗口，返回结构化 `explanationTags: Array<{code, tone, label}>` |
| 29 | `POST /workspaces/{id}/meetings/confirm` | Bearer | Path: `id`; Header: `Idempotency-Key?`; Body: `proposalId?`, `title`, `description?`, `cognitiveLoad`, `participantIds[]`, `optionalIds[]?`, `startAt`, `endAt`, `recommendationMeta?` (`MeetingRecommendationMeta`) | `proposal`, `createdScheduleCount` | **单事务按 UUID 字典序锁全体参会人 `users` 行**，二次校验无 `hard_locked / meeting` 冲突（必选成员冲突返 `409 CONFLICT_MEMBER_BUSY`），原子落库提案与必选及可用可选成员的 `schedule_items`（时长由 `startAt`/`endAt` 推导，不再传冗余 `durationMinutes`） |
| 30 | `GET /workspaces/{id}/meetings` | Bearer | Path: `id`; Query: `status?` (`'draft'\|'confirmed'\|'cancelled'`), `from?`, `to?`, `limit?` (`1..50`), `cursor?` | `meetings[]`（含 `participants[]: {userId, displayName, required, responseStatus}`）, `nextCursor?` | 查询团队会议提案列表及每位参会人的回执状态 |
| 31 | `POST /workspaces/{id}/meetings/{proposalId}/respond` | Bearer | Path: `id`, `proposalId`; Body: `responseStatus` (`'accepted'\|'declined'`) | `proposalId`, `userId`, `responseStatus`, `scheduleStatus`, `updatedAt` | 受邀参会人回执；当为 `'declined'` 时，**同事务将该用户对应的 `schedule_items.status` 置为 `'cancelled'`**（释放 GiST 忙碌区间） |
| 32 | `POST /workspaces/{id}/meetings/{proposalId}/cancel` | Bearer | Path: `id`, `proposalId`; Body: `reason?` | `proposalId`, `status` (`'cancelled'`), `cancelledScheduleCount`, `updatedAt` | **仅会议 `organizer` 或工作区 `owner/admin` 可调用**（否则返 `403 FORBIDDEN_INSUFFICIENT_ROLE`）；同事务将提案与关联的全员 `schedule_items.status` 置为 `'cancelled'` |

会议确认保留全体邀请，并为必选成员及当前无硬冲突的可选成员创建个人日程；忙碌的可选成员可在冲突释放后再接受。`createdScheduleCount` 统计实际日程行，幂等重试保持同一口径。参会人 ID 去重，同一人同时出现在必选和可选列表时以必选为准。

救援历史与会议列表的 `cursor` 均为不透明游标，包含排序时间戳与 UUID。服务端按 `(applied_at, id)` 或 `(created_at, id)` 双键倒序分页，避免同一事务时间戳的记录在翻页时被跳过；客户端应原样回传，不能自行解释或拼接。

#### 团队协同与隐私隔离契约细则

1. **`GET /workspaces/{id}/availability` 跨时区结构化脱敏契约**：
   - `slots[]` 每项为 `{ startAt: RFC3339, endAt: RFC3339, kind: 'busy' | 'focus_shield' | 'soft_busy', title?: string }`：
     - `privacyLevel == 'busy_only'`：`hard_locked`、`meeting` 与 `focus_shield` 统一折叠为 `kind: 'busy'`，不输出 `soft_busy`，不输出 `title`，不输出 `energyBuckets`。
     - `privacyLevel == 'energy_tier'`（默认）：区分 `'busy' | 'focus_shield' | 'soft_busy'`，输出 `energyBuckets[]`，但**绝不输出 `title`**。
     - `privacyLevel == 'full_title'`：在 `energy_tier` 基础上额外输出 `slots[].title`。
   - `energyBuckets[]?` 每项为 `{ hourStartAt: RFC3339, tier: 'peak' | 'steady' | 'strained' | 'depleted' }`：
     - 采用带 UTC `hourStartAt` 的结构化时间桶，天然支持跨时区与最多 14 天多日网格对齐；
     - **物理隔离红线**：Go DTO 结构体层面不包含 `score`、`hrvRmssd`、`heartRate`、`sleepMinutes` 字段，从类型系统根源杜绝生理隐私泄漏。
2. **`POST /workspaces/{id}/meetings/recommend` 的 `explanationTags` 结构**：
   ```json
   {
     "code": "ALL_PARTICIPANTS_PEAK_OR_STEADY",
     "tone": "positive",
     "label": "全员处于精力峰值或平稳期，契合高认知负荷研讨"
   }
   ```
   - `tone` 枚举固定为 `'positive' | 'neutral' | 'warning'`，前端直接映射语义徽标色，无需正则解析文案。

---

### 2.5 个人规划与主观心境 (`/goals`, `/microtasks`, `/mood/entries`)

DTO、枚举与路由由 [`api/planning.go`](../services/server/internal/api/planning.go) 定义，全部走 `AuthMiddleware`。独立 App 字段与时间约定见 [共享后端联调指南第 8 节](app-integration-guide.md#8-目标微任务与主观心境跨端持久化)。

| 方法与路径 | operationId | 语义 |
| --- | --- | --- |
| `GET /goals` | `listGoals` | 当前用户目标 `{items: GoalDTO[]}` |
| `POST /goals` | `createGoal` | 创建，返回 201 |
| `PATCH /goals/{id}` | `updateGoal` | 部分更新；`deadline:null` 清除日期，`steps` 整体替换 |
| `DELETE /goals/{id}` | `deleteGoal` | 204；微任务关联置空 |
| `GET /microtasks` | `listMicrotasks` | `{items: MicrotaskDTO[]}`；`includeArchived` 默认 true |
| `POST /microtasks` | `createMicrotask` | 创建，返回 201 |
| `POST /microtasks/batch` | `createMicrotasksBatch` | `{items:[1..100]}`，单事务全成 / 全回滚，返回 201 |
| `PATCH /microtasks/{id}` | `updateMicrotask` | 部分更新；`goalId:null` 解除关联，服务端维护 `completedAt` |
| `DELETE /microtasks/{id}` | `deleteMicrotask` | 204 |
| `GET /mood/entries` | `listMoodEntries` | `{items: MoodEntryDTO[]}`；`from` / `to` RFC 3339 含端点；`limit` 默认100、最大500；按记录时间倒序 |
| `POST /mood/entries` | `createMoodEntry` | 创建主观记录，返回 201；`recordedAt` 可用于显式旧记录导入 |
| `DELETE /mood/entries/{id}` | `deleteMoodEntry` | 204 |

所有资源仅本人可访问；跨账户 ID 更新 / 删除返回 404；关联不存在或他人的 `goalId` 返回 422。非法枚举、空白标题、超长文本、非法范围或超量批次返回 422 RFC 9457。`Priority`、`CognitiveLoad`、`Emotion`、`MoodEntryKind` 为生成契约的枚举组件。目标与微任务按创建时间倒序。心境只独立保存，不写生理数据或精力分数；这些操作不发送新增 WS 事件，跨端回到前台时重新查询。

### 2.6 周期复盘与穿戴摘要

`GET /review/summary?from=YYYY-MM-DD&to=YYYY-MM-DD` 使用 Bearer 鉴权。查询日期按账号时区解释，包含起止日，最多 62 个自然日。返回日程完成与计划时长、已存每日精力、完整周期救援统计以及穿戴同步摘要。没有精力快照的日期不生成数据点，没有日程时完成率为 `null`。

0005 新增同样受 AuthMiddleware 保护的 `GET/POST /focus/sessions`、`GET/PUT /auth/preferences`，operationId 分别为 listFocusSessions、recordFocusSession、getUserPreferences、updateUserPreferences。专注列表以 startedAt 的 RFC 3339 半开范围过滤，limit 默认100上限500。记录支持每用户幂等键，相同键同载荷返回原记录201，不同载荷409，关联越权422；偏好PUT全量替换并UPSERT。新增 `review.focus` 包含周期实际分钟 / 片段数 / 每日点 / 目标分钟、截至to完整历史连续日期数及实际/计划时长比（任一为零时null）。所有现有字段保持原语义，跨午夜专注整体归本地开始日期，不拆到结束日期。完整字段、默认与错误语义见[联调指南第9节](app-integration-guide.md#9-实际专注片段工作台偏好与浏览器提醒)。

穿戴最近同步和最近采样时间是全历史真实穿戴数据的服务器入库时间和设备采样时间。周期计数按采样时间筛选，测试回放单列。Android 在「精力 → 周期复盘」查询此接口，页面前台收到日程、精力或团队会议推送及重连信号时重新读取。详细字段语义见[共享后端联调指南](app-integration-guide.md#4-周期复盘与真实同步摘要)。

## 3. 统一错误规范（RFC 9457 Problem Details）

`Huma v2` 统一返回 `Content-Type: application/problem+json`，所有业务异常均携带机器可读的顶层 `code` 枚举与可选的字段级 `errors[]`：

```json
{
  "type": "https://shixu.app/errors/conflict-member-busy",
  "title": "Schedule Conflict",
  "status": 409,
  "detail": "成员 张伟 在 2026-11-19T06:00:00Z ~ 07:00:00Z 已有锁定日程，无法确认会议预约。",
  "code": "CONFLICT_MEMBER_BUSY",
  "errors": [
    {
      "location": "body.startAt",
      "message": "conflicts with existing hard_locked or meeting block",
      "value": "2026-11-19T06:00:00Z"
    }
  ]
}
```

### 标准业务错误码字典（Error Code Dictionary）

| HTTP 状态码 | 标准业务 `code` 枚举 | 触发场景说明 | 客户端（Web & Android）强制处理规范 |
| --- | --- | --- | --- |
| `400` | `BAD_REQUEST` | JSON 语法损坏或无法解析请求体 | 提示请求格式错误，记录诊断日志 |
| `401` | `UNAUTHORIZED` | 缺失或无效的 `Authorization: Bearer` 令牌 | 触发单飞（Single-Flight）`POST /auth/refresh` 自动刷新并重放原请求 |
| `401` | `INVALID_CREDENTIALS` | 登录邮箱不存在或密码校验失败 | 在登录表单展示“账号或密码错误”，不触发刷新拦截器 |
| `401` | `INVALID_REFRESH_TOKEN` | Refresh Token 不存在、已过期或已主动注销 | 立即清空本地会话态，跳转至登录页（**禁止当作空业务列表渲染**） |
| `401` | `TOKEN_REUSE_DETECTED` | 检测到已轮换的旧 Refresh Token 被重放（整族已被吊销） | 立即清空本地凭证，弹窗提示“检测到会话异常，请重新登录”并跳转登录页 |
| `401` | `INVALID_WS_TICKET` | WebSocket 握手 `ticket` 不存在、已过期（>30s）或已被消费 | 重新调用 `POST /auth/ws-ticket` 获取新票据后再发起重连 |
| `403` | `FORBIDDEN` | 通用权限不足兜底错误 | 提示无权执行当前操作 |
| `403` | `FORBIDDEN_NOT_WORKSPACE_MEMBER` | 访问未加入的 `workspaceId` 资源 | 提示“您不是该团队工作区成员”并跳回工作区列表 |
| `403` | `FORBIDDEN_INSUFFICIENT_ROLE` | 非会议 `organizer` 且非工作区 `owner/admin` 尝试取消会议 | 禁用取消按钮并提示“仅会议发起人或工作区管理员可取消会议” |
| `403` | `FORBIDDEN_NOT_MEETING_PARTICIPANT` | 非该会议提案的受邀参会人调用 `/respond` | 提示“您不在该会议受邀名单中” |
| `404` | `NOT_FOUND` | 通用资源不存在（如 `schedule_items.id` 不存在或不属于当前用户） | 提示目标记录不存在或已被移除，刷新当前列表缓存 |
| `404` | `INVITE_CODE_NOT_FOUND` | 团队工作区邀请码无效或已失效 | 在加入团队输入框下方标红提示“邀请码无效，请核对后重试” |
| `404` | `MEETING_PROPOSAL_NOT_FOUND` | 指定的 `proposalId` 在该工作区下不存在 | 提示会议提案不存在，刷新团队会议列表 |
| `404` | `SNAPSHOT_NOT_FOUND` | 指定的救援快照 `snapshotId` 不存在 | 提示救援快照不存在，刷新救援历史列表 |
| `405` | `METHOD_NOT_ALLOWED` | 请求 HTTP 方法不被该路径支持 | 检查请求方法与客户端生成代码版本 |
| `409` | `CONFLICT` | 通用资源状态冲突兜底错误 | 刷新最新资源状态后重试 |
| `409` | `EMAIL_ALREADY_EXISTS` | 注册邮箱已被占用 | 在注册页邮箱字段标红提示“该邮箱已注册，请直接登录” |
| `409` | `ALREADY_WORKSPACE_MEMBER` | 用户已在该工作区中，重复调用 `/workspaces/join` | 直接引导跳转进入该工作区视图 |
| `409` | `CONFLICT_SCHEDULE_OVERLAP` | 新建/修改个人日程与既有 `hard_locked` 或 `meeting` 重叠（且 `allowOverlap != true`） | 高亮展示冲突的日程时段与标题，询问用户是否改期或开启强制重叠 |
| `409` | `CONFLICT_MEMBER_BUSY` | 确认团队会议事务加锁复检时，某必选成员时段已被并发占用 | 展示具体冲突成员昵称，自动重新请求 `/meetings/recommend` 刷新候选窗口 |
| `409` | `MEETING_MANAGED_BY_PROPOSAL` | 尝试通过个人 `/schedule/items/{id}` 直接删改团队会议的时间或状态 | 提示“团队会议请通过会议回执（接受/拒绝）或由组织者取消” |
| `409` | `MEETING_ALREADY_CANCELLED` | 对已处于 `cancelled` 状态的会议提案再次调用 `/respond` 或 `/cancel` | 刷新会议状态为“已取消”，关闭操作弹窗 |
| `409` | `STALE_BASELINE_VERSION` | 调用 `/schedule/rescue/apply` 时，用户 48h 日程基线已变化或 `expectedOptionHash` 不匹配 | 提示“您的日程刚刚发生了更新，正在为您重新生成最新救援方案”并重拉 `/rescue/options` |
| `409` | `ALREADY_REVERTED` | 对 `status == 'reverted'` 的救援快照重复调用 `/schedule/rescue/undo` | 置灰撤销按钮并提示“该救援方案已撤销” |
| `409` | `SNAPSHOT_RESTORE_CONFLICT` | 撤销救援快照时，原 `before_items` 时段已被快照之后新确认的锁定日程/团队会议占用 | 展示冲突的新会议详情，阻止静默覆盖，引导用户手动调整 |
| `422` | `VALIDATION_FAILED` | 通用字段格式、枚举或长度校验失败 | 解析 `errors[].location` 紧贴对应表单字段展示错误提示 |
| `422` | `RANGE_TOO_LARGE` | `/schedule/items` 跨度超过 62 天，或 `/availability`、`/meetings/recommend` 跨度超过 14 天 | 自动收敛查询日期范围或提示“单次查询时间跨度过大” |
| `422` | `INVALID_TIME_RANGE` | `endAt <= startAt` 或 `to <= from` | 在起止时间选择器下方标红提示“结束时间必须晚于开始时间” |
| `422` | `DEADLINE_IN_PAST` | 紧急救援任务 `urgentTask.deadlineAt <= now` | 标红截止时间字段，提示“紧急任务截止时间必须晚于当前时间” |
| `422` | `INVALID_BIOMETRIC_SAMPLE` | 穿戴样本物理值越界（如 HR < 30 或 > 220、HRV > 250ms） | Android 端从 `pending_biometrics` 队列剔除该异常坏点并记录本地诊断日志，避免死循环重传 |
| `422` | `INVALID_WORK_HOURS` | `workEndMinute <= workStartMinute` 或 `preferredFocusWindows` 越界 | 在节律设置表单标红提示工作时段与心流窗口区间错误 |
| `422` | `PARTICIPANT_NOT_IN_WORKSPACE` | 排会请求的 `participantIds` 或 `optionalIds` 含有非当前工作区成员 | 刷新工作区成员列表（`GET /workspaces/{id}/members`）并提示移除非成员 |
| `429` | `TOO_MANY_REQUESTS` | 触发限流保护 | 退避后重试并提示用户稍后再试 |
| `500` | `INTERNAL_SERVER_ERROR` | 未捕获服务端异常 | 展示通用错误提示并上报诊断请求 ID |
| `503` | `SERVICE_UNAVAILABLE` | 数据库连接池不可用或服务停机维护 | 展示非阻塞连接中断横幅，Android 端转入 Room 离线缓冲模式 |

---

## 4. WebSocket 实时协同协议 (`GET /api/v1/ws`)

### 4.1 握手鉴权、心跳与断线补偿

1. **短效票据握手（避免 URL 泄露 JWT）**：
   - 客户端先携带 Bearer Token 调用 `POST /api/v1/auth/ws-ticket`，获取 30 秒有效、单次消费即销毁的 `ticket`；
   - 随后连接 `wss://<host>/api/v1/ws?ticket=<ticket>`；若票据无效或过期，服务端拒绝升级并返回 `401 INVALID_WS_TICKET`。
   - 票据仅以 SHA-256 摘要存入迁移 `0002_ws_tickets.sql` 创建的 `ws_tickets`；API 启动前须执行该迁移。握手通过带有效期条件的 `DELETE ... RETURNING` 原子消费，因此签发与握手落到不同 API 实例时仍保持单次有效。
   - 升级前的票据拒绝使用 `application/problem+json` 的 RFC 9457 `ProblemDetail`；浏览器 `Origin` 必须在 `CORS_ALLOWED_ORIGINS` 中，否则返回 `403 FORBIDDEN` 且不消费票据。Android 等原生客户端可不发送 `Origin`，仍必须提供有效票据。
2. **心跳保活与重连补偿**：
   - 服务端每 `30s` 发送 WebSocket `Ping` 控制帧（客户端 `10s` 内未回 `Pong` 则判定断开）；
   - 客户端断开后按指数退避重连（`1s -> 2s -> 5s -> 15s` + 随机抖动）；
   - **重连成功后状态对齐**：客户端必须立即重拉一次 `GET /energy/today` 与当前可见时间窗的 `GET /schedule/items`（Android 端据此核对 `baselineVersion` 并对账本地提醒闹钟）。

### 4.2 标准 JSON 消息信封（Event Envelope）

所有服务端下行消息均采用统一 JSON 信封结构：

```json
{
  "version": 1,
  "eventId": "01933e6a-8c3b-7000-8000-000000000001",
  "type": "schedule.updated",
  "occurredAt": "2026-11-18T14:30:00Z",
  "payload": {}
}
```

### 4.3 八大下行事件契约清单（Server → Client）

| # | 事件类型 (`type`) | 触发时机 | 投递目标范围 | `payload` 结构定义 |
| --- | --- | --- | --- | --- |
| 1 | `energy.updated` | 穿戴样本批量入库、测试回放注入、修改 `EnergyProfile` 或日程变动引起精力重算完成 | 当前用户全部在线端（Web + Android） | `{ userId: UUID, localDay: 'YYYY-MM-DD', score: int, tier: EnergyTier, dataFreshness: DataFreshness, computedAt: RFC3339 }` |
| 2 | `energy.overload_alert` | 精力重算触发穿戴疲劳 (`wearable_fatigue`) 或会议连续过载 (`team_meeting_overload`) 阈值 | 当前用户全部在线端（Web + Android） | `{ userId: UUID, localDay: 'YYYY-MM-DD', triggerReason: RescueTriggerReason, severity: 'warning' \| 'critical', currentScore: int, tier: EnergyTier, message: string, recommendedStrategy: RescueStrategy }` |
| 3 | `schedule.updated` | 个人日程增删改、救援方案采纳 (`rescue_applied`)、救援撤销 (`rescue_reverted`)、团队会议确认/拒绝/取消引起个人日程表变更 | 当前用户全部在线端（驱动 Web 刷新日历，驱动 Android 秒级刷新 Room 缓存并重排本地闹钟） | `{ userId: UUID, baselineLocalDay: 'YYYY-MM-DD', baselineVersion: string, reason: 'item_created' \| 'item_updated' \| 'item_cancelled' \| 'rescue_applied' \| 'rescue_reverted' \| 'team_meeting_synced', affectedFrom: RFC3339, affectedTo: RFC3339, itemIds: UUID[] }` |
| 4 | `workspace.meeting_confirmed` | `POST /workspaces/{id}/meetings/confirm` 事务提交成功 | 该会议全体必选与可选参会人的在线端 | `{ workspaceId: UUID, proposalId: UUID, organizerId: UUID, title: string, cognitiveLoad: CognitiveLoad, startAt: RFC3339, endAt: RFC3339, participantIds: UUID[] }` |
| 5 | `workspace.meeting_cancelled` | `POST /workspaces/{id}/meetings/{proposalId}/cancel` 事务提交成功 | 该会议全体参会人的在线端（驱动 Android 立即注销该会议的本地提醒闹钟） | `{ workspaceId: UUID, proposalId: UUID, cancelledByUserId: UUID, title: string, startAt: RFC3339, endAt: RFC3339, reason?: string }` |
| 6 | `workspace.meeting_responded` | `POST /workspaces/{id}/meetings/{proposalId}/respond` 参会人接受或拒绝会议 | 会议发起人及该工作区在线成员端 | `{ workspaceId: UUID, proposalId: UUID, userId: UUID, displayName: string, responseStatus: 'accepted' \| 'declined', respondedAt: RFC3339 }` |
| 7 | `workspace.availability_changed` | 工作区成员增删改日程、采纳/撤销救援、修改 `privacyLevel` 或精力档位跨级变化（2 秒节流合并） | 同一工作区全体在线成员端（**零隐私详情**，仅通知前端按需静默刷新 `/availability`） | `{ workspaceId: UUID, userId: UUID, reason: 'schedule_changed' \| 'privacy_changed' \| 'energy_tier_changed', affectedFrom?: RFC3339, affectedTo?: RFC3339 }` |
| 8 | `planning.updated` | 目标创建 / 更新 / 删除、微任务创建 / 批量创建 / 更新 / 删除、心境创建 / 删除成功后；批量写入须完成事务提交 | 仅操作用户自己的全部在线端，禁止投递团队成员或其他用户 | `{ userId: UUID, scope: 'goals' \| 'microtasks' \| 'mood' \| 'focus' \| 'preferences', action: 'created' \| 'updated' \| 'deleted' \| 'batch_created', itemIds: UUID[] }` |
| 9 | `assistant.updated` | 会话创建/删除、完整消息轮次、提案终态、个人 Provider 变更成功提交后 | 仅当前操作用户的全部在线端 | `{ userId: UUID, scope: 'sessions' \| 'messages' \| 'providers', sessionId?: UUID }` |

`PlanningUpdateScope` 与 `PlanningUpdateAction` 均在 OpenAPI 中注册；客户端类型应从契约生成。`itemIds` 为本次变更记录 ID，批量创建仅发一次事件并包含全部新 ID。写入失败或事务回滚不发事件。收到事件先校验当前会话与 `userId`；`goals` 静默刷新目标与微任务，`microtasks` 只刷新微任务，`mood` 只刷新心境，不额外弹 Toast。重连后同时通过 REST 对齐这些个人规划域。

#### 典型事件 Payload 示例：`schedule.updated`

```json
{
  "version": 1,
  "eventId": "01933e6a-8c3b-7000-8000-000000000002",
  "type": "schedule.updated",
  "occurredAt": "2026-11-18T14:32:10Z",
  "payload": {
    "userId": "6ba7b810-9dad-11d1-80b4-00c04fd430c8",
    "baselineLocalDay": "2026-11-18",
    "baselineVersion": "9a8b7c6d5e4f3a2b",
    "reason": "rescue_applied",
    "affectedFrom": "2026-11-18T00:00:00Z",
    "affectedTo": "2026-11-19T23:59:59Z",
    "itemIds": [
      "550e8400-e29b-41d4-a716-446655440000",
      "550e8400-e29b-41d4-a716-446655440001"
    ]
  }
}
```

### 自动专注偏好契约

GET/PUT /api/v1/auth/preferences 的 Huma DTO 新增必填 autoStartScheduledFocus 与 focusLeadNoticeMinutes。未保存默认值分别为 true、5；PUT 为完整替换，提前时长仅接受 1..30（0、31 返回 422）。更新 SQL 的 IS DISTINCT FROM 比较包含两列，重复保存不改变 updatedAt、不重复发布 planning.updated。接口类型以 contracts/openapi.json 生成，Web 与 Android 均已重新生成。

日程自动开始沿用 PATCH /api/v1/schedule/items/{id}，提交 status=in_progress，并携带 X-Expected-Updated-At 避免旧日程快照覆盖另一端改期/完成。服务端继续按当前 user_id 校验对象归属。请求失败不会启动本地计时或自动重试该 occurrence；用户可手动重试。


## 邮箱验证码注册

POST /api/v1/auth/registration-code 接收 email，返回 retryAfterSeconds 和 expiresInSeconds，失败状态为 422、429 或 503。POST /api/v1/auth/register 新增必填字段 verificationCode，必须为六位数字字符串，错误或过期返回 422。

## 忘记密码
匿名 POST /api/v1/auth/password-reset-code 提交 email，返回重发间隔与有效期，未注册邮箱收到相同响应但不发信。匿名 POST /api/v1/auth/password-reset 提交 email、verificationCode（六位字符串）、newPassword（8–128 字符）。成功返回 ok，重新登录。注册与重置共用发送额度，重置码绑定用户 ID，五分钟过期，五次错误失效。改密、销毁验证码和撤销全部刷新令牌在同一事务完成。已签发的访问令牌在原有效期内仍可用。
