# 07 · 安全边界、测试验收标准与工程交付规范

Web 语音自动发送仅在当前账号偏好读取成功、未失效且没有待完成请求时生效。收到另一端的偏好变更后，刷新等待或失败期间录完的音频保留为本地附件，必须手动发送；后续刷新成功不会追溯自动上传这段录音。

## 助手偏好与交互增量边界（2026-12-06）

个人习惯与语音设置使用独立助手偏好表和认证属主，不改变专注偏好或精力算法；习惯视作不可信用户文本，不能覆盖系统规则、只读工具、权限校验或确认事务。偏好实时事件只向本人连接发送，客户端继续校验账号与会话代际。会话重命名SQL强制属主，不能通过猜测ID修改他人标题。

录音自动发送只在用户显式开启偏好且媒体完成后发生，仍由现有发送与提案确认链处理。快捷时间偏移必须重新取得服务端冲突和精力建议；失败、过期、硬冲突、未同意软重叠继续阻止执行。日历定位不写业务记录，内存请求在账号变化时清空。重试按钮必须为显式用户动作，不能自动重发结果不明的轮次或业务写入。实测与未验范围集中在 [本轮实施与验收](plans/2026-12-06-assistant-experience-v2.md)。

## 助手规划/复盘、批量与撤销边界（2026-12-06）

`list_planning_backlog` 和 `get_review_summary` 复用真实领域服务、按认证用户查询，不能修改目标、微任务、复盘或日程。微任务默认仅未完成且截断50条；复盘日期严格校验、闭区间最多31天，不将无数据伪装成真实穿戴读数。模型建议的目标关联须核验属主并回填真实标题，非法ID剥离，不泄漏其他用户目标。

批量按钮是对同消息安全新建/更新提案的一次显式确认，逐项串行执行、逐项重检；冲突/软重叠、超过5分钟、待重检编辑、救援/取消/会议及回执不明项都不能自动纳入。每项保留稳定幂等键、精确日程版本和原有回执，单项失败继续其他安全项，账户变化终止后续写入。批量写入携带 `X-Require-Conflict-Free: true`，既有用户锁事务内额外阻断所有软/硬重叠，避免仅按提案生成时的冲突列表判断批内后续项。普通请求保持原语义，客户端不计算调度或冲突。

撤销先执行真实业务删除或救援快照回滚，再标记 `reverted`；服务器行锁拒绝 pending/dismissed 直接撤销或 reverted 重执行。成功但 PATCH 失败的回执仅重试状态同步；发送中进程退出或网络丢失不能自动认为失败并重发。日程删除保留版本防线，真实404允许同步；原时间范围列表缺失不作为已删除证据。救援撤销保留原快照版本/冲突校验。日志与回执不包含媒体、正文或密钥。

验证需覆盖两工具的真实PG隔离与只读、日期边界、目标ID幻觉剥离、提案状态机与重放；Web/Android批量跳过、串行与失败隔离、真实删除与快照撤销路由、状态同步失败恢复、账户隔离、精确版本和持久回执。浏览器固定数据只证明界面/客户端流程；真实Provider与Android真机仍需独立验收。

## SSE 与情境联动安全边界（2026-12-06）

此次增量修改后端契约并重新导出 OpenAPI、生成双端类型。`AssistantUIContext` 的 `activeRoute`、`focusedDay`、`selectedItemId`、`selectedItemTitle`、`activeWorkspaceId` 全部可选，仅作为本轮用户提供的非权威提示；选中标题不证明真实日程事实，UUID 不授予访问权。模型仍通过现有只读工具查询，SQL 继续按 `user_id` / 工作区成员关系限制，不在客户端新增精力、冲突或重排算法。事件字段及六种 payload 见 [SSE 契约](04-api-and-realtime-contracts.md)。

流式 POST 复用 Bearer JWT、请求校验和每用户限流；精确消息 stream 路径使用默认 6 MiB，上游媒体仍不落库、不写日志。Handler 清除单连接 WriteDeadline，逐事件 Flush，15 秒注释心跳；两级 Nginx 精确路径同时关闭响应/请求缓冲并保留内存 body 配置，全局仍为 2 MiB，不扩大其他接口上限。流建立前返回标准 ProblemDetail，已开始后发送安全 `error` 信封，不把密钥或上游原始响应混入错误。

取消会沿请求上下文中止上游和尚未提交的事务。用户消息、助手消息、trace 和提案只在完整成功后一起提交，提交前取消不留残缺轮次或半成品提案；流式生成本身不执行日程/救援/会议写入，不产生业务回执。事务提交与客户端收到 `done` 之间存在断连窗口，不能把“点击停止”或“未收到 done”解释成肯定未保存；双端恢复原输入并引导核对服务端历史，不自动重发或自动改用普通消息 POST。原非流式接口仍保持兼容。

Web 使用同一 `apiClient` 的认证中间件、Cookie、401 单飞刷新和 owner/sessionEpoch；等待刷新时已中止的请求不重放，账号切换不接收旧凭据或旧事件。临时 transcript/tools/content 不写正式 Query Cache，只有完整且匹配当前会话/角色/消息 ID 的 `done.response` 才写入。关闭、卸载和切账号取消当前 reader；Markdown 仍为安全 React 文本。上下文、幽灵预览和 launch 仅存内存，身份变化同步清空。

日历幽灵块只使用提案/Diff 及现有时间投影，`pointer-events: none`，没有交互控件和业务写入。悬停/固定预览可导航日期，执行/忽略/关闭及账号切换等终态清空；只有服务端真实 `overloadAlert` 触发减负入口。Android 从既有带认证拦截器/Authenticator 的 OkHttpClient 派生长流客户端，`readTimeout(0)`、关闭连接失败重试/重定向，绑定 TokenStore generation；协程取消执行 `call.cancel()`。情境拉起通过内存桥接的用户/会话绑定一次性 token，导出的 Activity Intent 不直接承载可信自动发送指令。

本轮保留 5 分钟重新核对、软重叠明确同意、硬冲突阻断、修改/取消版本校验及原有业务幂等/回执规则。业务成功但提案标记失败只同步回执，保存结果不明仍阻止重复执行；媒体与密钥生命周期不因实时显示而持久化。

验证范围包括：Go mock Gemini/OpenAI 真分片、工具参数聚合、JSON 网关回退、认证/6 MiB/心跳/取消及真实 PostgreSQL 原子轮次；Web UTF-8/CRLF/多行/心跳/未知和错误事件、完成归属、取消及认证竞态、上下文和只读预览；Android SSE 分帧/取消/会话隔离、流式状态机和情境拉起。浏览器 `assistant-stream.pw.ts` 使用本地 HTTP 分段流，`ai-assistant.pw.ts` 使用固定业务数据；截图 `apps/web/.impeccable/review/assistant-stream-{desktop,mobile}.png` 不代表外部 Provider 连通或 Android 真机体验。实际门禁输出、完整文件清单及设备验收步骤集中在 [SSE 与情境联动交付记录](plans/2026-12-06-assistant-stream-delivery.md)，此处不推测通过数量。真实 Provider 和 Android 真机验收仍需单独执行。

## BYOK / 对话助手安全与验收（2026-12-06）

`AI_CONFIG_ENCRYPTION_KEY` 必须为解码后32字节的 hex/base64 AES-GCM 密钥；开发有确定性默认值，production 缺失/默认值拒绝启动。生产 Compose 要求显式变量并固定 AI_ALLOW_PRIVATE_URLS=false。密钥必须备份；直接更换会使既有用户配置不可解密，不支持静默丢弃或回退明文。

用户模型和 ASR URL 默认仅 HTTPS，禁止 userinfo/query/fragment；Transport 禁用代理和重定向，在每次 DialContext 内解析 DNS、校验所有返回 IP 后连接已验证 IP，拒绝回环/私网/链路本地/元数据/组播/未指定及特殊用途网段。只有开发环境显式 AI_ALLOW_PRIVATE_URLS=true 才允许 HTTP/内网（例如 Ollama/vLLM）。连接测试同样经过此保护与用户限流，不回显密钥或上游响应体。

模型只能调用八种只读工具（含本轮规划与复盘），所有写操作都是待确认数据。工具查询带用户属主/成员校验；团队输出不含原始 HRV/心率/睡眠或越权标题。助手轮次不保存原始媒体，trace 只保存名称、耗时、安全摘要。日程新建具备持久幂等指纹，修改/取消用精确更新时间检查，防止另一设备执行旧提案。用户更改后的草稿和过期救援/会议不能绕过重新核对。

对话助手与 BYOK 基础能力的运行说明、真实门禁输出、变更清单和真机步骤记录在 [助手交付记录](plans/2026-12-06-ai-assistant-delivery.md)。此前 P0/P1/P2 纯 UI 升级的文件清单、实测门禁和真机验收范围另见 [助手 UI 升级交付记录](plans/2026-12-06-assistant-ui-delivery.md)。Mock Provider 测试验证原生协议，不代表外部服务商可用性；浏览器固定数据验证 UI，不代表真实模型推理；Android JVM/Lint/APK 不代替真机麦克风、分享、悬浮窗权限和厂商后台限制验收。

### 助手 UI 升级的安全不变量与验收范围

此前纯 UI 升级只修改 Web 与 Android 界面及对应测试、文档，未修改当时的后端或 OpenAPI；本节保留该轮安全不变量，此次 SSE 契约增量见上节。工作区名称从 Web workspace 查询缓存与 Android `WorkspaceRepository.cachedWorkspaceNames` 映射，缺失显示“当前团队工作区”，不展示 UUID，也不新增 `workspaceName` 契约字段。预设 DeepSeek `deepseek-chat` 与 DashScope `qwen-vl-plus` 是可编辑示例，默认视觉等配置不能替代实际服务验证。

提案仍需用户明确确认，解析、对话和乐观气泡均不触发业务写入。微调后重新核对，超过 5 分钟重检，硬冲突阻断，软重叠显式勾选，修改/取消继续校验版本。Web `receipts.ts` 和 Android `ActionReceiptStore` 保留保存结果：业务成功但状态标记失败只能同步回执；结果不明阻止重复提交并要求核对日历或团队。Android 普通新建/修改由卡内确认提交，取消、救援和团队会议增加二次确认；减少弹窗不减少原有校验。

双端主密钥和 ASR 密钥的显隐只对本次输入有效，编辑已保存配置只显示掩码，留空保留密钥。Web 取消、关闭、保存及账户切换清理表单，Android 离开调用 `clearProviderSecrets()`；不得把明文写入浏览器存储、查询 key、日志、回执或截图。乐观发送失败恢复当前账号的文字和媒体，旧账号的迟到响应不得恢复到新会话。Web Markdown 通过 React 文本节点，Android 通过 `AnnotatedString` 绘制有限子集，不执行 HTML、链接或媒体标记。Web 语音试听仅用本地 Blob URL，卸载撤销；两端历史只持久化既有文字、转写、附件元数据和提案，原始媒体不因预览而持久化。

- **Web 必跑门禁**：`cd apps/web` 后运行 `npm run typecheck`、`npm run build`、`npm test`。现有 Vitest / Testing Library 用例覆盖侧栏/宽屏切换和手机模态语义、快捷问题直发、乐观发送及失败恢复、安全 Markdown、拖拽/48px 缩略图/音频 URL 释放、Provider 列表与空态/编辑/两种密钥显隐及清理，以及编辑后复核、硬冲突和回执防重；实际 430/760px 布局由浏览器检查。
- **此前 UI 浏览器验收**：`apps/web/e2e/ai-assistant.pw.ts` 使用固定接口数据，在桌面与 390px 手机、浅/深主题中检查确认前零业务写入、确认后单次写入、桌面左侧可交互和 430/760px 切换、手机模态、API 列表/编辑与密钥行为、横向溢出和页面错误。该轮截图为 `apps/web/.impeccable/review/assistant-ui-*.png`。脚本中的连接成功反馈为固定数据，不能表述为真实 Provider 连通；减少动态效果下的截图也不能证明真实动效或设备手势通过。新增流式/预览验收见本文 SSE 小节。
- **Android 必跑门禁**：`cd apps/android` 后运行 `./gradlew testDebugUnitTest lintDebug`。JVM 用例覆盖账号时区格式化、跨日/DST 选择、Markdown 解析、Provider 预设、缓存工作区名称、乐观轮次直发/失败恢复/账号隔离、冲突与回执状态，以及悬浮球关闭目标几何、拖动/长按/取消、3 秒待机和系统禁用动画策略。门禁结果只以本轮交付记录的实际输出为准，单元与 Lint 不等于 Compose 真机视觉验收。
- **Android 真机待验**：浅/深主题与大字号下两行头部、折叠微调、日期/时间选择器和输入法；普通与高影响提案确认、软重叠/硬冲突、5 分钟重检和回执重试；48dp 图片及语音时长/60 秒录音、独立 ASR 说明与真实容器兼容性；悬浮权限授予/撤销、3 秒半隐贴边、触摸恢复、拖动吸附和底部圆形关闭目标、取消手势、旋转/屏幕尺寸改变、通知关闭与设置重启、系统关闭动画及厂商后台限制。没有设备或真实凭据时保持“未执行”，不得用浏览器截图替代。

此前纯 UI 升级未触发契约变更门禁；此次 SSE 增量已修改后端契约，必须执行 Huma 导出、Web/Android 双端代码生成与后端 `go vet ./...`、`go test -race ./...`，并完成 Web `typecheck/build/test`、Android `testDebugUnitTest/lintDebug`。本节定义检查范围，不记录或推测通过数量。

> **对应目录**：`services/server/`、`apps/web/`、`apps/android/`  
> **关联文档**：四人职责边界与开发环境工具链已独立拆至 [08-team-division-and-workflow.md](08-team-division-and-workflow.md)  
> **目标**：把认证安全合规、生理隐私防护与可验证的自动化测试门槛固化在工程基线中，防止重构后期失控。

---

## 1. 安全与隐私防护基线

### 1.1 认证与令牌安全（修复 V1 所有已知漏洞）
1. **密码哈希**：废弃 V1 的单轮 SHA-256，全量采用 **Argon2id**（建议参数：`m=65536 KiB (64MB)`, `t=3 iterations`, `p=1`）。
2. **双令牌机制**：
   - `Access Token`：无状态 JWT（HS256 或 EdDSA），有效期 **15 分钟**，仅承载 `sub (user_id)` 与过期时间。
   - `Refresh Token`：高熵随机字符串（32 字节以上），服务端仅存 SHA-256 哈希，有效期 **14 天**。
   - **重放检测（Token Rotation Reuse Detection）**：每次刷新作废旧记录并继承 `family_id` 签发新记录；若已作废的旧 Refresh Token 再次出现，立即吊销该 `family_id` 全部会话并返回 `401 TOKEN_REUSE_DETECTED`。
3. **双端 Refresh Token 自适应存放策略**：
   - **签发**：`register` / `login` / `refresh` 同时在 JSON Body 返回 `refreshToken`（供 Android 存入硬件 Keystore 背书的 `EncryptedDataStore`）并写入 `Set-Cookie: rc_refresh_token=...; HttpOnly; SameSite=Lax; Path=/api/v1/auth`（HTTPS 下加 `Secure`）。
   - **提取**：`/auth/refresh` 与 `/auth/logout` 优先读取 Body 中的 `refreshToken`（Android 显式传参），若未传则回退读取 `rc_refresh_token` Cookie（Web 内存态持 15 分钟 `accessToken`，零 `localStorage` 持久化长效密钥）。
4. **鉴权失败与基础设施失败必须区分**：只有不存在账号、密码不匹配、令牌不存在或过期等真实凭据问题才返回对应 `401`。登录及刷新两次令牌查询的数据库错误必须保留原始原因，交由既有 RFC 9457 错误处理返回 `500 INTERNAL_SERVER_ERROR`，不得伪装成密码错误或登录失效；请求上下文取消同样保留原因。刷新查询失败时事务回滚，不签发或作废令牌，数据库恢复后原有效令牌可以重试；失败响应不得重置会话 Cookie 或暴露 SQL 细节。

### 1.2 生理与团队隐私威胁防护

实际专注与偏好同样按认证user_id隔离；新增专注关联日程/目标必须在SQL限定同用户并持有链接锁。幂等键按用户唯一，相同载荷只产生一条计次和一次首次写入事件，冲突载荷409；内部请求摘要不可输出。偏好默认关闭自动启动、免打扰和浏览器提醒。浏览器通知授权只能由显式用户动作触发，云开关不是本机授权凭证，游客不请求权限且写入本地403。

运行配置须在数据库连接和 HTTP 监听前通过 `Config.Validate()`：非空但格式错误的 Cookie 开关、TTL、请求体上限不得静默变成默认值；CORS/WS 共用白名单只能包含精确 HTTP(S) Origin，不接受通配符、路径、凭据、查询或片段。错误不得回显原始环境值。该校验不替代 TLS 配置；开发默认值和显式 HTTP 内网测试入口继续保留。

- **对象级越权防护（BOLA/IDOR）**：所有 `/schedule/*`、`/biometrics/*`、`/energy/*` 查询强制在 SQL `WHERE` 子句中绑定从 JWT 提取的 `user_id`；所有 `/workspaces/{id}/*` 接口先验证调用者在 `workspace_members` 中的成员资格。
- **团队生理脱敏边界**：团队相关 Handler 只允许调用脱敏后的投影函数，禁止在任何团队 DTO Struct 中包含 `hrv_rmssd`、`heart_rate`、`sleep_duration` 或未授权成员的日程标题字段——在类型系统层面切断越权泄漏可能。
- **个人规划与心境隔离**：`goals`、`microtasks`、`mood_entries` 的全部 SQL 读取、变更和删除绑定认证 `user_id`；微任务关联目标也校验同一用户，拒绝跨账户引用。心境接口不得写入生理数据、精力快照或调度输入。游客读操作只返回本地演示，所有写操作本地 403，禁止绕过只读边界。
  `planning.updated` 必须在数据库写入 / 批量事务提交成功后仅投递 `[]uuid.UUID{userID}`；失败与回滚不投递，团队成员无权订阅他人的目标、微任务与心境变更。真实 PG + WS 回归覆盖各变更、批量回滚及其他用户连接的零事件边界。

---

## 2. 分层测试金字塔与验收门禁

### 多模态快速录入边界与验收

- Provider 优先使用用户激活的加密 BYOK 配置，随后回退 Go 环境变量默认配置；两者均无密钥时明确禁用。单次 capture parse 不持久化正文或草稿；对话助手按上述规则保存文字、转写和提案历史。两种模式均不将 Base64、原始模型响应或密钥写入日志或媒体文件；数据库只保存用户密钥的加密密文。Android 录音仅使用 app cache 的短期采集文件，停止/取消立即清理。
- AI 模型输出严格校验（字段、枚举、重复 JSON key、时间、非空数组），忽略客户端伪造的上一轮业务建议。附件文本视为非可信用户内容，不授予任何写入或救援应用权限。上游 HTTP 请求限时、限制响应大小，拒绝重定向，错误不回显上游正文。
- Go 使用 httptest 验证 Gemini inlineData/Schema、OpenAI Data URI/input_audio、ASR 内存 multipart、明确不支持 schema 时的唯一回退、错误/拒答/超时/非法输出；真实 PostgreSQL 验证 user_id 隔离、半开 tstzrange、固定/软冲突、按整点和本地日匹配最新精力快照、来源诚实以及解析零写入。路由测试验证认证、标准错误和单路径 body 上限，全量 vet / race 不跳过 PG。
- Web Vitest 覆盖压缩、WAV 头与权限失败、禁用/粘贴/多条确认/多轮/编辑后复核/冲突同意/Rescue/账号切换/不确定保存。Playwright 的固定界面样本仅用于验收，验证桌面 1440px 与手机 390px 浅/深色无横向溢出、无页面错误、解析零写入、Rescue 参数正确；不把样本当真实 AI 识别。
- Android JVM 测试覆盖 ViewModel 状态、仓库 API 透传和确认创建、草稿映射、UTC/时间边界、冲突同意、会话隔离、失败/不确定保存与多轮回执。必须实际运行 testDebugUnitTest / lintDebug，APK 构建不替代真机验收。
- 真机待验：系统悬浮权限授予/撤销、拖动/吸附/输入法、麦克风拒绝/重授/60秒停止/离开前台清理、相册和微信/钉钉文字/图片分享、快捷磁贴、通知停止操作、账号切换，以及国产 ROM 后台限制。无设备时明确列为未执行。

生产 Nginx 两层代理均为精确 capture parse、assistant 会话 messages 及其 `/stream` 路径提供 6 MiB，Go 仅对这些 POST 路径放行；开启 HTTP/1.1 并关闭代理请求缓冲、设置内存 body buffer，避免媒体临时落盘；stream 另关闭响应缓冲并保持长连接超时。其余路径仍为 2 MiB。站点 Permissions-Policy 仅对同源开放麦克风；摄像头与定位仍关闭。Compose 显式传递 AI 环境变量，Provider/ASR Key 允许留空以保留 disabled 降级，BYOK 加密主密钥在生产必须配置。修改自定义 capture 大小或超时须同步代理配置，不提高全局上限。静态部署配置测试验证这些规则；未以静态检查代替实际 Nginx 启动和线上代理验收。

配置示例、实际门禁结果及变更清单见 [2026-12-06 AI 快速录入交付记录](plans/2026-12-06-ai-capture.md)。

### 2.1 Go 服务端 (`services/server`)

GitHub 门禁入口为 `.github/workflows/v2-backend.yml`（V2 PR/push/手动触发）。每次运行创建独立 PG16 服务，开启 CGO/race 并检查依赖；`cmd/check-test-results` 拒绝任何被跳过、失败或未完成的测试报告，且要求真实 PostgreSQL 测试通过，避免缺失 TEST_DATABASE_URL 导致“全绿假象”。OpenAPI 重导出必须与版本文件一致；测试证据限期保存，不携带生产配置。token 仅 contents:read，Actions 固定完整 SHA，不使用 pull_request_target，不运行部署。需要管理员另行将检查设置为受保护分支必需项。
- **引擎纯函数黄金测试（Unit + Table-Driven）**：
  - 精力模型测试：覆盖正常睡眠、连续熬夜（$S_{\text{sleep}}$ 骤降）、HRV 低于基线 $-1.5\sigma$ 触发 `wearable_fatigue`、缺失穿戴数据降级 `baseline_only` 等边界向量。
  - 协同排会求解器测试：覆盖跨时区交集、避开 `focus_shield`、高/低认知负荷会议匹配不同精力窗口、防碎片化打分、完全无解时输出精准 `blocking_diagnostics`。
  - 个人救援事务测试：验证 3 种策略产出的确定性差异、硬约束不可突破以及采纳/撤销后状态一致性。
- **PostgreSQL 集成测试（开启 `-race` 竞态检测）**：
  - 使用真实 PostgreSQL 实例（CI 起 PG 16 Service / 本地 Docker PG）验证：`tstzrange` GiST 冲突查询精度、两个并发请求同时抢占同一成员同一时间段确认会议时，必然一个成功一个返回 `409 Conflict`、Refresh Token 轮换重放吊销整族。
- **门禁命令**：`go test -race ./...` 与 `go vet ./...` 必须 100% 通过。

### 2.2 Web 工作台 (`apps/web`)

Batch 2 门禁增加真实PG的0001–0005迁移及0005 Down/Up、专注同键并发幂等/冲突/链接越权、秒精度与跨午夜/DST连续天数、偏好默认及并发UPSERT、提交失败零WS事件与其他用户零投递。Web覆盖运行片段与暂停/恢复、同键重试、账户epoch切换、真实三页指标、显式权限/拒绝/不支持、日程和倒计时去重及游客零网络。全量命令采用 `go test -count=1 ./...` 与 `go test -race -count=1 ./...`；部署检查需包含0001–0005，不放宽原有断言、构建阈值或界面检测。

GitHub 门禁入口为 `.github/workflows/v2-web.yml`，V2 PR、V2 分支 push 与手动触发；Ubuntu 24.04、Node 22、`npm ci`，20 分钟超时，并按 PR / 分支取消旧运行。流程依次重新生成临时 TypeScript schema 并与 `src/api/schema.d.ts` 比对、typecheck、生产构建并拦截 `Some chunks are larger than 500 kB` 警告、全量 Vitest、安装 Chromium、针对构建版 `vite preview` 执行 `guest-preview` / `mobile-accessibility` / `motion` Playwright（桌面与移动端，2 workers）。预览先等待 HTTP 就绪，退出时由 trap 关闭进程。schema diff、构建 / 预览日志和失败浏览器证据保存 7 天；上传显式包含隐藏的 `.impeccable` 目录。与后端门禁同样只授予 `contents: read`，固定官方 Action 完整 SHA，不部署；分支保护需管理员另行配置。

- **单元测试（Vitest）**：时间轴坐标换算、时区边界（跨零点/夏令时）、重叠会议分列算法、OpenAPI 错误码解析。
- **接口模拟与端到端回归（MSW + Playwright）**：覆盖登录失效跳转、日历新增与救援对比三方案确认/撤销、团队排会推荐与 409 冲突提示；校验 `390px` 移动端与 `1440px` 桌面端零横向溢出与浅/深色切换无对比度缺失。
- **门禁命令**：`npm run typecheck && npm run build && npm test`。
- **规划与心境回归**：真实 PostgreSQL 验证三域 CRUD、批量事务回滚、跨用户读写 / 关联拒绝、目标删除后关联置空、心境前后精力分数不变与 422 Problem Details。Web 验证云端 CRUD、失败保留输入、离线拒绝、账号切换延迟响应隔离、显式导入及部分失败保留原记录、游客零网络请求。构建版 Playwright 检查浅 / 深色下拉箭头单一显示以及桌面 / 390px 零横向溢出与零页面异常。
  实时测试还须覆盖第 8 类 `planning.updated` 的三种 scope 精准缓存失效、目标变更联动微任务、无冗余 Toast、不匹配用户与旧会话事件忽略，以及游客 / 未登录 / 锁屏预览零 WS。

### 2.3 Android 客户端 (`apps/android`)
- **单元测试（JUnit5 + Turbine + Coroutines Test）**：
  - BLE `0x2A37` 字节流解析器（含 uint8/uint16 心率、多 RR 间期解析与异常跳变伪影剔除、RMSSD 数学精度验证）；
  - `HealthSyncWorker` 断网入队 Room → 联网批量重传与 `ChangesToken` 过期回退测试。
- **UI 状态测试（Compose UI Test）**：验证精力主卡数据源标签诚实渲染（区分 `live_wearable` / `baseline_only` / `replay_demo`）、过载救援确认 Sheet 交互。
- **门禁命令**：`./gradlew testDebugUnitTest lintDebug`。

---

## 3. 团队四人协作分工与开发环境

四人详细职责矩阵（P1 服务端基座 / P2 算法引擎与联调验收 / P3 Web / P4 Android）、物理接口锁（`contracts/openapi.json` 与 `internal/engine/contracts.go`）、迭代里程碑及各角色工具链版本清单，已独立拆出维护于：

- 👉 [08 · 四人团队协作分工、并行机制与开发环境清单](08-team-division-and-workflow.md)

### 日程自动专注验证

自动专注沿用对象归属 SQL 和乐观版本前置条件。测试需覆盖提前边界、item reminder 优先、跳过/改期、实际计时起点、暂停后不自动重启、已有专注/自定义/休息冲突、失败单次请求与手动重试、账号/epoch 隔离、游客本地计时、旧偏好默认兼容。Android 需同时验证纯状态机与真实 FocusViewModel 的离线入队和注销清理。数据库新增约束、默认值与幂等更新时间须在真实 PostgreSQL 下验证；最终执行 Go vet/race、Web typecheck/build/test、Android testDebugUnitTest/lintDebug。Windows Go race 按既有说明使用外部链接器。


## 邮箱验证码注册

验证码仅存 HMAC-SHA256 摘要，绑定小写邮箱，5 分钟有效，每次最多试错 5 次。验证与开户在同一事务中进行。SMTP 只允许 TLS 465 或 STARTTLS 587，禁止把发信凭据打入客户端。

## 忘记密码
匿名 POST /api/v1/auth/password-reset-code 提交 email，返回重发间隔与有效期，未注册邮箱收到相同响应但不发信。匿名 POST /api/v1/auth/password-reset 提交 email、verificationCode（六位字符串）、newPassword（8–128 字符）。成功返回 ok，重新登录。注册与重置共用发送额度，重置码绑定用户 ID，五分钟过期，五次错误失效。改密、销毁验证码和撤销全部刷新令牌在同一事务完成。已签发的访问令牌在原有效期内仍可用。
