# 05 · Web 与 Android 双端应用架构规范

## 助手体验增量（2026-12-06）

双端模型胶囊打开轻量菜单，保存的个人模型与系统默认可直接切换，完整 API 与习惯管理保留独立入口。会话列表显示标题和账号时区的相对时间，重命名使用生成的 `PATCH /assistant/sessions/{id}`。偏好 GET/PUT 使用生成 DTO，示例习惯与自由输入最多8条，语音自动发送默认关闭，保存后通过 `assistant.updated/preferences` 跨端静默刷新。正在编辑的习惯和密钥保留本地草稿，网络错误不能伪装成空配置。

Web 输入框单行44px起步，随内容增高至128px；Android单行起步最多4行。`+` 菜单承载选图、手动创建与单次快录等次级操作，隐私说明通过轻量说明入口访问。流式进度只展示最新温和状态，历史工具明细继续可核对。录音停止并转码成功后，若本轮账号、会话及已保存偏好仍匹配，直接发送语音；失败恢复输入，结果不确定时保留同步历史入口。Android悬浮球录音与普通录音复用相同入口与归属校验。

`create_schedule` 摘要支持推后30分钟、1小时、明天同一当地时间。按钮只改草稿起止时间并自动调用现有服务端 capture parse 复核冲突与精力，复核失败继续阻止执行；没有客户端调度算法或隐式日程写入。时区和夏令时通过既有时间转换处理。已执行的新建、修改、救援、会议提案可定位日历；日历日期来自真实提案或执行结果。Web通过内存桥 `calendarFocus {id,day,highlightItemId?}` 导航日视图并一次性消费，已知日程ID柔和高亮2.5秒并滚至可见区域；减少动态效果时使用静态描边和直接滚动。救援快照ID和会议提案ID不当作日程ID。

没有可用模型时，空态提供服务商与 API Key 两步配置，真实连通测试通过后保存并启用；协议、地址和独立 ASR 放入高级选项。发送错误显示可执行恢复提示：网络慢或超时可显式重试，模型/密钥异常可检查API；停止或可能已保存的轮次仍保留同步历史，禁止后台自动重发。

实际门禁、文件清单与人工验收路径见 [本轮实施与验收](plans/2026-12-06-assistant-experience-v2.md)。单元测试、真实 PostgreSQL 和固定数据浏览器验收分别记录，不能替代真实服务商密钥或Android设备麦克风/悬浮窗验收。

## 助手跨端安全刷新（2026-12-06）

`assistant.updated` 和模型上下文预算见 [API 契约](04-api-and-realtime-contracts.md)。Go 导出后已重新运行 Web `gen:api` 与 Android `gen-api.ps1`，使用生成的 `WsAssistantUpdatedPayload`；客户端不定义另一套业务 DTO。

Web 在已有 WS 连接中验证 scope/UUID，并同时核对当前用户、socket 生命周期与 sessionEpoch。sessions 静默失效 `['assistant', ownerId, epoch, 'sessions']`；messages 失效对应消息 key（sessionId 缺省时为消息前缀）及会话列表；providers 失效当前账号的配置与 `['capture', 'capabilities', ownerId, epoch]`。不产生 Toast、不清理草稿、不取消 SSE。当前会话显式固定，另一设备更新会话排序不会把输入或流式回复切到另一会话；已删除会话在空闲并取得新列表后释放选择，未发送文字/附件仍保留。配置表单使用本地编辑状态，列表重查不重建表单字段。

Android `WsEventParser` 从生成模型解析事件，WebSocket listener 绑定连接 generation，迟到的旧连接回调不能进入新会话。`RealtimeSyncCoordinator.assistantInvalidations` 是轻量 SharedFlow，信号同时带 `userId:sessionEpoch` 账号标识，生成 payload 不变；协调器校验 userId 与 token generation 后再发信号。AssistantRepository 暴露该流，AssistantViewModel 按账号订阅。

Android 按 scope 刷新会话列表、当前匹配会话消息或 Provider/能力。sending、executing、providerBusy、初次加载、配置表单编辑期间合并待刷新标记，回到空闲且关闭表单后统一处理；异步结果落地前再次核对账号/会话和忙碌状态。只更新服务端字段，不覆盖未发送输入、附件和配置编辑内容，不自动重发对话或执行提案；切账号清除待办并取消旧任务。

回归覆盖：BYOK 添加→掩码→连通测试→启用；真实 HTTP 分段 SSE 与停止；悬停幽灵预览；安全批量确认与创建/救援原位撤销；浏览器 WS 事件触发静默刷新，流持续、草稿及配置字段保留。浏览器后端为明确的固定数据和流式测试服务，Go 另以真实 PostgreSQL + 两个本人 WS 连接/一个其他账号连接验证广播与提交时序；不将这些结果标记为真实 Key 或真机联调。最终结果及人工验收清单见 [封版报告](plans/2026-12-06-assistant-hardening-delivery.md)。

## 助手安全批量确认与原位撤销（2026-12-06）

助手的规划/复盘只读工具和 `reverted` 状态以 [API 契约](04-api-and-realtime-contracts.md) 为准。两端快捷问题增加高优微任务按精力安排、近7天复盘，流式进度与折叠溯源使用相同中文工具标签。

每条消息独立组织批量确认。只有至少2项 `pending` 新建/更新同时满足5分钟内、无硬/软冲突、无需额外软重叠同意、无编辑待重检、无待同步/结果不明回执，才出现“一键确认 N 项无冲突提案”。已跳过项数明确显示，救援、取消和会议仍单独确认。批量按顺序调用单条确认的同一执行链，发送稳定幂等键、精确版本和 `X-Require-Conflict-Free: true`；每项执行前重新核对，并由服务端事务阻断批内或并发新增的软/硬重叠，失败留在对应卡片并继续其他安全项，显示进度与完成汇总。批量结束刷新日程、精力、规划及相关查询并清除幽灵预览。客户端不新增排程或冲突算法。

已执行且有资源ID的新建日程和救援卡片提供“撤销本次执行”，Web 使用卡内确认，Android 使用确认对话框。新建调用真实删除接口，救援调用真实快照撤销；业务完成后才同步提案为 `reverted`，显示“已撤销”，不再执行或重复撤销。日程删除继续校验创建回执中保留的精确版本；新浏览器会话、跨设备或旧回执缺少该版本时，禁止用刚查询的当前版本替代，必须到日历核对后处理。已取消的本人日程仍可只同步撤销状态；范围列表缺失不能代替真实删除404。

Web `receipts.ts` 的会话回执与 Android `ActionReceiptStore` 的持久化回执同时记录撤销阶段。撤销发送前先保存回执，业务成功后保存“撤销成功、状态待同步”，然后 PATCH reverted；该 PATCH 失败或重新挂载后仅提供“仅重试撤销状态同步”，不重复删除/回滚。未知结果阻止盲目重发并引导核对。回执仍只存ID、版本和状态，不存模型正文、媒体或密钥。Android 的真实仓库路径继续刷新 Room 与日程闹钟；所有异步阶段复核账户/sessionEpoch，旧账户结果不能刷新新账户缓存。

## SSE 流式对话与情境联动（2026-12-06）

流式端点和 `AssistantUIContext` 的唯一生成契约见 [API / SSE 规范](04-api-and-realtime-contracts.md)。旧消息 POST、单次快录和既有业务确认流程继续可用；流式异常不自动降级重发可能已提交的轮次。停止或断流时移除临时回复、恢复原文字及附件，并引导刷新历史核对。只有完整 `done.response` 进入正式消息列表/查询缓存并显示可执行的提案；提交成功但最终帧丢失时，以服务端历史为准。

### Web 流消费和状态所有权

`queries.ts` 通过生成端点的 `apiClient.POST(..., { parseAs: "stream" })` 读取 Fetch `ReadableStream`，沿用现有 Bearer、Cookie、401 单飞刷新和账户/sessionEpoch 隔离；认证刷新等待期间取消的请求不再重发。`assistant-stream.ts` 处理 UTF-8 分片、CRLF、多行 data、心跳注释、未知事件、格式错误与未完成 EOF；显式 `AbortController` 取消 reader，卸载/关面板/切账号中止当前流。`done` 还校验消息角色、当前会话 ID 和不重复的消息 ID，避免错误结果污染缓存。

转写立即附在临时用户气泡，工具进度以一行显示最新运行标签或整理回复状态，历史工具明细继续可核对；文本增量通过 `AssistantMarkdown` 安全增长；期间发送按钮变为“停止生成”。终态清除临时步骤和文本，保留原有本地媒体预览、录音权限/清理、重挂载隔离与 API 密钥清理。430px 侧栏、760px 宽屏及 900px 以下手机抽屉保持原布局。

`stores/assistant-bridge-store.ts` 仅在内存保存临时桥接状态：生成类型的 `uiContext`，只读 `ghostPreview`，以及带一次性 ID 的 `launchRequest` 和 `calendarFocus`。壳层同步 route，日历同步本地聚焦日和所选日程，团队页同步工作区，精力页同步所查看日期；登出或账号/sessionEpoch 改变立即清空。发送时快照当前五个可选字段。输入框上方有日期/选中项时展示可关闭上下文胶囊；清除保留当前 route，移除日期、选择和工作区提示。

日程详情“让 AI 调整此日程”带日期/选中项拉起并预填；精力页、日历过载横幅和壳层过载提示仅在服务端真实返回 `overloadAlert` 时显示减负入口，写入情境请求并可自动发送。助手观察并消费单次 launch，避免重复发送；页面提示不构造本地过载判断，也不重算精力、冲突或排程。

### Web 日历幽灵预览

五种待确认提案 `create_schedule`、`update_schedule`、`cancel_schedule`、`apply_rescue`、`confirm_meeting` 可在悬停时预览，或用“在日历预览”固定显示并导航到目标本地日期的日视图。预览以服务端提案/Diff 为输入，复用 `calendar-layout.ts` 的时间投影，在日/周时间地图叠加半透明虚线块；新建/会议标“拟新增”，改期/救援展示灰色删除线原时段和主色/琥珀目标时段，取消展示警示红原时段。

幽灵块显式 `pointer-events: none`，不提供拖动、点击、表单或业务写入。未固定悬停离开、取消固定、提案执行/忽略、状态变为已保存或结果不明、提案卸载、助手关闭及账号变更会清除相应预览；完整 `done` 才提供正式提案。日历仅展示服务端时间与差异，不复制冲突计算或重排算法。

### Android 流与情境拉起

`AssistantStreamClient` 从原有带 `AuthInterceptor` / `TokenAuthenticator` 的 OkHttpClient 派生，`readTimeout(0)` 允许长流，保留认证会话绑定，并关闭连接失败自动重试和重定向。`callbackFlow` 在 `Dispatchers.IO` 读取 SSE 分帧；取消/终态通过 `awaitClose` 执行 `call.cancel()` 和 reader Job 清理。`AssistantViewModel` 以 `streamingTranscript`、`liveTools`、`streamingContent` 展示过程，“停止”取消本轮 Job 并恢复输入；账号/会话归属和 pending-turn ID 阻止迟到事件污染新会话，完整结果校验角色和会话后才更新历史。

`AssistantHostNavigator` 将日期、选中项和预填/自动发送请求放入进程内 `AssistantLaunchBridge`，按用户 ID 与 auth sessionEpoch 绑定，并只向 QuickCaptureActivity Intent 传随机一次性 token；消费后删除，不通过可导出的 Intent 直接信任任意情境/自动发送文本。日历/日程入口带入生成的 `AssistantUIContext`，精力页仅在服务端存在过载预警时提供减负入口，输入区可清除上下文。已有分享、录音、悬浮窗生命周期及业务回执继续沿用原路径。

验收脚本 `e2e/assistant-stream.pw.ts` 使用本地 HTTP 分段流验证文本在 `done` 前增长、工具/转写、停止断连和错误/截断恢复；`e2e/ai-assistant.pw.ts` 使用固定数据验证提案预览导航、只读幽灵及显式确认。流式截图为 `apps/web/.impeccable/review/assistant-stream-{desktop,mobile}.png`。这些是固定数据和本地流的客户端证据，真实 Provider、Android 真机权限/网络/外观尚未验证。最终实测门禁与文件清单集中在 [SSE 与情境联动交付记录](plans/2026-12-06-assistant-stream-delivery.md)。

## 对话助手与 BYOK 客户端（2026-12-06）

Web 的 `features/assistant/` 使用生成类型与统一 apiClient；右下角 FAB、文案为“打开 AI 调度助手”的命令和 Ctrl/⌘+Shift+A 打开对话助手。`AssistantSurface` 在 `>= 900px` 时使用非模态右侧停靠面板，默认宽 430px，可切换 760px 宽屏；不铺设阻断工作台的全屏遮罩，点击左侧不会关闭助手。`< 900px` 时使用全宽模态底部抽屉，高度为 `min(92dvh, 960px)`。Esc 和关闭按钮仍经过未发送内容的放弃确认。紧凑工具栏合并会话切换、新建和删除，带状态点的模型胶囊打开模型快切菜单；菜单底部进入完整 API 与习惯管理。会话列表展示相对时间、重命名和删除；“单次快录”与手动新建收进输入区 `+` 菜单，隐私通过轻量提示访问。

首屏快捷问题点击即发送。发送立即清空输入框，显示含本地附件的乐观用户消息与“正在查阅日程与精力数据…”状态；失败移除乐观轮次并恢复原文字和附件，提示先核对可能已送达的历史。对话自动滚到底部，减少动态效果时直接滚动。`AssistantMarkdown` 以 React 文本节点支持段落、加粗、行内代码、有序/无序列表和引用，不使用 HTML 注入，不激活模型输出中的链接。图片选择、粘贴和拖放复用快录压缩；输入区显示 48×48px 缩略图、移除按钮和拖拽高亮。语音显示时长与本地 Blob URL 试听，卸载时撤销 URL；录音显示状态与 60 秒倒计时。原始媒体只留当前挂载会话，历史跨端读取文字、转写及附件元数据，不从服务端恢复缩略图或音频。按账户 ID 和 sessionEpoch 隔离缓存、未发输入及请求，过期响应不落入新账户。

提案卡片覆盖五种业务操作，以 3px 左侧语义色条、图标和动作文字共同区分新建、修改、取消、救援和团队会议；精力建议使用服务端 tier 胶囊并保留来源说明。修改与救援用删除线旧时段 → 加粗新时段迁移行展示，救援额外显示原因标签。新建默认折叠“微调日程”，编辑后突出“核对冲突并更新”，必须重新获取服务端冲突/精力建议；超过 5 分钟的旧建议需刷新，硬冲突阻止执行，软重叠需显式勾选。修改/取消比较原版本，事务端再次检查版本。团队会议通过已有 workspace 查询缓存映射工作区名称，缺失时显示“当前团队工作区”，不为显示名称新增 OpenAPI 字段。确认前不写业务数据；确认后刷新日程、精力、团队与会话缓存。回执只保存属主/提案/资源 ID 和状态，不保存正文或密钥。业务已成功但状态标记失败时只允许同步状态；未知结果暂停重复执行并提示核对日历。新建提案跨设备使用同一幂等键。

Android 的 `feature/assistant/AssistantSheetContent.kt` 为主 App、透明 QuickCaptureActivity 和全局悬浮窗共享界面，沿用原截图/分享/录音所有权与生命周期。紧凑两行头部提供模型快捷菜单、带相对时间和重命名的会话选择及常用操作。`AssistantState.pendingTurn` 保存乐观轮次，立即清空输入、失败恢复文字与媒体；快捷问题直发，`LazyColumn` 随消息和 pending 状态滚底。`AssistantMarkdown` 使用 `AnnotatedString` 绘制安全文本子集；本地解码图片为 48dp 缩略图，语音显示时长和移除入口，录音显示剩余秒数。历史只展示服务端附件元数据，Android 当前没有音频试听控件。

`AssistantTimeFormatter` 将原日程、修改、冲突、会议和救援 Diff 按账号时区显示为中文日期、星期与时段；跨日显示两端日期。折叠微调通过 Material 3 日期选择器和 24 小时时间选择器更新内部 `OffsetDateTime`，不存在的夏令时时间明确拒绝，重复时间优先沿用原偏移。提案沿用语义色条、图标、精力分档与时段迁移行；工作区名称来自 `WorkspaceRepository.cachedWorkspaceNames`，无法映射时使用同一文字兜底。普通新建和修改由卡内“确认执行”提交；取消、救援和团队会议增加二次确认，5 分钟重检、硬冲突和软重叠同意仍保留。AssistantApi 来自 OpenAPI 生成并由 Hilt 注入；确认通过现有 ScheduleRepository / WorkspaceRepository，因此 Room 缓存与 ScheduleAlarmScheduler 仍走原路径，`ActionReceiptStore` 继续限制重复执行与仅重试状态同步。

双端 API 调配默认展示已保存配置列表与“添加模型配置”，仅添加/编辑时展开表单，空列表自动展开；加载失败不伪装为空列表。卡片按配置显示图文、语音、ASR 或纯文本能力。API Key 和 ASR Key 各有显隐按钮，只作用于本次输入；保存后只返回掩码，编辑留空保留密钥。Android 的独立 ASR 默认折叠并说明手机 M4A 与服务商容器限制；离开配置调用 `clearProviderSecrets()`，Web 关闭/取消、保存及账户切换清理表单密钥。预设同步使用 DeepSeek `deepseek-chat`、DashScope `qwen-vl-plus` 并默认开启视觉；模板可编辑，不保证账号额度、模型可用性或实际能力。测试、启用和系统默认回退继续使用原接口。

录音容器能力由服务端声明。Web 转为16kHz单声道WAV；Android M4A 需要 Gemini 或支持该容器的独立 ASR，能力不符时明确禁用语音入口。Android14后台麦克风限制继续通过可见 Activity 录音处理，overlay service 只用 specialUse 前台服务，不伪造后台麦克风权限成功。

全局悬浮球使用主题内 `AutoAwesome` 矢量图标；收起且无人触摸时等待 3 秒，再淡至 `alpha=0.65` 并从 8dp 边距贴近屏幕边缘，触摸恢复全亮与可操作位置。拖动松手使用可打断的 `ValueAnimator` 缓动贴边，展开/收起有轻量过渡；拖动时显示独立圆形关闭目标，命中后松手关闭悬浮球、保存停用状态并提示可在设置重新开启。取消手势不会提交关闭。系统禁用动画时直接完成状态变化；销毁和屏幕配置改变清理动画、延迟任务及关闭目标。

此前 P0/P1/P2 纯 UI 升级只修改双端表现层，未修改当时的后端或 OpenAPI；其历史浏览器截图为 `apps/web/.impeccable/review/assistant-ui-*.png` 的固定数据验收材料，不代表真实 Provider 连通或 Android 真机外观、权限与手势结果。该轮门禁、文件清单与真机待验项见 [助手 UI 升级交付记录](plans/2026-12-06-assistant-ui-delivery.md)；后续 SSE 契约增量以上节及其交付记录为准。

> **对应目录**：[apps/web](../apps/web/README.md)、[apps/android](../apps/android/README.md)
> **目标**：让 React Web 与 Kotlin Compose Android 在工程层级保持对等的严谨度——表现层各自发挥端优势，业务契约与状态流严格收口于后端 OpenAPI。

---

## Part A · Web 工作台架构 (`apps/web`)

### AI 快速录入

`features/capture` 提供 capabilities 查询、只读 parse mutation、媒体处理和多草稿确认。全局工作台右下角按钮只在正式登录态显示，命令面板与 `Ctrl / ⌘ + Shift + A` 同步登记；游客通过命令/快捷键打开登录，不请求 AI。面板延迟加载，沿用 tokens、共享 Dialog/DateTimeField、减少动态效果偏好和手机安全区。

图片支持选择、拖拽及 Ctrl+V 截图，缩放至长边 1280px、白底 JPEG 0.8。MediaRecorder 优先 WebM/Opus，回退 MP4；采集请求单声道 16kHz，并在浏览器内解码、重采样为实际 16kHz 单声道 PCM WAV 后上传，避免把浏览器未遵循的采样约束冒充已满足。60 秒自动停止，结束/关闭释放麦克风；媒体仅留内存，转换/权限失败显示原因。

确认卡片可选中、编辑标题/起止/截止/分类/认知负荷/灵活度，展示自动补齐、冲突及真实精力来源。修改后须重新解析；多轮请求排除已保存和结果不明的条目。创建复用日程创建函数并失效 schedule/energy/review 缓存；逐项保存回执保留，网络或 5xx 结果不明时停止剩余批次。`trigger_rescue` 禁止直接创建，通过 calendar rescue 参数预填任务、时长、负荷与截止时间，用户仍需点击生成与应用。账户/会话 epoch 切换清空媒体和草稿，旧响应不能流入新账号。无 AI 时保留手动新建入口。

### 实际专注与云端偏好（Batch 2）

专注页的内存计时跨路由保留，每个运行片段固定幂等键，暂停 / 结束后冻结实际秒数与请求。恢复时建立新片段，休息不计入；保存失败明确显示并用原键重试，不以计划时长推断实际。无日程时可用账户默认时长建立自定义专注并选择关联目标。工作 / 短休息 / 长休息流程使用云偏好；自动下一轮仅按用户已保存的开启意愿、休息完成后执行。

`useUserPreferences` / `usePreferencesEditor` 的 TanStack Query key含 owner与sessionEpoch，生成DTO是唯一类型源；默认值不伪装已保存，失败保留草稿。个人页实际总量标注近7天、目标认知投入标注近62天。复盘新增真实分钟及实际/计划比；缺失专注日期无柱，缺失能量日期断线。复盘缓存同样隔离账户与epoch。

`useBrowserNotifications` 仅在工作台shell挂一次，跨页面处理日程提醒和运行倒计时到期，按账户 / 会话 / 日程发生时间或片段ID去重。读取偏好不会请求权限；只有显式开启时才请求Notification授权，拒绝 / 不支持 / 非安全上下文如实显示。返回前台刷新日程，完成 / 取消 / 过时日程不提醒；关闭页面无后台送达保证。本批不新增Web Push、Service Worker，也不修改Android代码。

### 1. 目录组织（Feature-First 模块化，彻底告别 `router.js` 大泥球）

```text
apps/web/src/
├── api/
│   ├── schema.d.ts          # openapi-typescript 自动生成（禁止手改）
│   ├── client.ts            # openapi-fetch 实例 + 401 自动 refresh 拦截器
│   └── ws.ts                # WebSocket 连接与断线重连控制器
├── stores/
│   ├── auth-store.ts        # 当前用户会话与主题模式（Zustand，不存业务日程列表）
│   └── assistant-bridge-store.ts # 仅内存 UI 情境、只读预览与一次性拉起请求
├── features/
│   ├── auth/                # 登录/注册视图与路由守卫
│   ├── focus/               # 今日专注计时与实时精力状态条
│   ├── calendar/            # 时间地图网格（日/周视图）、精力曲线叠层、紧急救援侧栏与对比弹窗
│   ├── team/                # 团队 Workspace 切换、脱敏状态网格、黄金窗口排会向导
│   ├── energy/              # 穿戴数据来源诊断、HRV/睡眠驱动因子、节律偏好设置
│   ├── planning/            # 目标与微任务云端查询、变更和显式旧本机记录导入
│   └── settings/            # 账号管理、工作时段与团队隐私颗粒度配置
├── components/
│   ├── shell/               # 260px 桌面侧栏 + 64px 顶栏 + 移动端底部栏
│   └── ui/                  # shadcn/ui 基础原子组件（Dialog, Sheet, Badge, Tooltip 等）
└── styles/
    └── tokens.css           # 承接 V1“时间地图”语义色板与日历基础规则
```

### 2. 状态分层与缓存一致性
- **服务端状态全归 TanStack Query**：按结构化 Query Key 管理，禁止把后端业务列表复制到 Zustand（Zustand 保留内存态认证、主题以及助手临时 UI 桥接提示/预览/拉起请求；Web Refresh Token 交由 `HttpOnly` Cookie 自动托管，`openapi-fetch` 必须启用 `credentials: 'include'` 并实现单飞 `401 -> /auth/refresh` 队列）：
  - `['energy', 'today', day]`、`['energy', 'profile']`
  - `['schedule', 'items', from, to]`、`['schedule', 'rescue', 'history']`
  - `['workspaces']`
  - `['workspace', workspaceId, 'members']`、`['workspace', workspaceId, 'availability', from, to]`、`['workspace', workspaceId, 'meetings']`
- **WS 事件精准失效**：
  - `energy.updated`：失效 `['energy', 'today']`（实现手机穿戴刚同步完、桌面端秒级响应）；
  - `energy.overload_alert`：触发非阻断式“精力保护救援建议”提示条；
  - `schedule.updated`：失效 `['schedule', 'items']` 与 `['schedule', 'rescue', 'history']`；
  - `workspace.meeting_confirmed` / `workspace.meeting_cancelled` / `workspace.meeting_responded`：失效 `['schedule', 'items']`、`['workspace', id, 'meetings']` 与 `['workspace', id, 'availability']`；
  - `workspace.availability_changed`：静默失效 `['workspace', id, 'availability']`。
  - `planning.updated`：先确认 socket 仍属于当前会话且 `payload.userId` 等于当前用户；`scope='goals'` 静默失效 `['goals']` 与 `['microtasks']`，`scope='microtasks'` 仅失效 `['microtasks']`，`scope='mood'` 仅失效 `['mood']`。保留各查询 key 的用户与会话 epoch 隔离，`scope=focus` 静默失效专注历史与复盘（含目标投入），`scope=preferences` 失效当前账户偏好。不为该事件新增 Toast；游客、未登录或锁屏预览不申请票据、不建立 WS。

### 2.1 个人规划与主观心境的云端状态

微任务页、专注摘要、目标页与心境打卡通过生成契约调用 `/goals`、`/microtasks`、`/mood/entries`。TanStack Query key 包含用户 ID 与会话 epoch；每次异步写入前后复核会话，账号切换终止剩余批次并重置编辑器。写入复用 `apiClient` 的离线拒绝，失败保留输入，不显示保存成功。微任务列表包含归档记录，确保累计归档统计准确。

旧 `shixu:local-workspace:v1:${userId}` 的任务 / 目标和 `shixu:mood-journal:${userId}` 仅在正式账号显示导入提示。必须点击并确认后才上传；全部成功后清理对应旧域，保留其他记录与草稿。确认成功的条目记录导入进度，以免部分失败后的重试重复上传。游客只通过 `guest-preview-api.ts` 返回带演示标识的静态样本；写操作统一返回本地 403，零真实 fetch / WS。

心境独立云端保存，不作为生理测量或调度算法输入。目标拆解 / 微任务自动排期继续说明未接入；排入日历仍由用户跳转并显式创建。Web 浏览器保存草稿、偏好、待用户确认导入的旧记录和导入确认进度；专注页的本机辅助记录维持原有边界。

### 3. 时间地图（Time-Map）渲染规范
- **全本地时区投影**：后端返回 UTC `startAt`/`endAt`，前端借助 `Intl.DateTimeFormat` / `date-fns-tz` 按用户选定时区投影到网格分钟偏移，**严禁按像素高度反向持久化时长**。
- **重叠事件分栏算法**：同一天内有时间交集的块采用标准区间贪心分列（Sweep-line Column Packing），按列数等分宽度并保留最小可读高度，避免像旧版那样重叠遮挡。
- **精力热区叠层**：日历时间轴最左侧增加一条细窄的“24h 预测精力色带”（峰区深松绿、平稳浅青、低谷灰蓝、过载琥珀警示），拖放/新建高负荷任务落入低谷时给出非阻断式友好提示。

---

## Part B · Android 客户端架构 (`apps/android`)

### 系统级快捷录入

`feature/capture` 共用 Compose 录入内容、Hilt ViewModel、生成的 ScheduleApi 和既有 ScheduleRepository；创建后沿用今日 Room 快照与 ScheduleAlarmScheduler 更新流程。设置可显式启用全局悬浮球并跳转系统悬浮权限页；WindowManager 收起态不争抢焦点、拖动贴边，展开态支持输入法。ComposeView 绑定 lifecycle、ViewModelStore 与 saved-state owner，销毁释放。

透明 QuickCaptureActivity 接收 ACTION_SEND 图片/文字，代理系统照片选择和麦克风权限；QuickCaptureTileService 提供下拉快捷磁贴兜底。录音通过可见 Activity 执行，16kHz 单声道 AAC/M4A、最长 60 秒，结束/取消/离开前台清理临时文件；长按悬浮球进入该窗口。仅当 supportedAudioMimeTypes 包含 MP4/M4A 时启用手机录音，否则说明需配置独立 ASR。悬浮 Service 只使用 specialUse 前台类型，避免 Android 14+ 后台麦克风的 while-in-use 限制；Manifest 声明 specialUse|microphone 及 subtype，但不从后台启动麦克风类型。悬浮球被系统回收后不假称持续运行，也不承诺国产 ROM 保活。

图片在本机等比压缩至长边 1280px JPEG 80%，处理 EXIF 方向；附件只在活动录入会话内保存。多轮修正、自动补齐、冲突同意、精力来源和 Rescue 预填沿用服务端契约；已保存/结果不明条目保留回执且不再次解析。编辑 AI 草稿后须重新解析。会话切换取消旧操作、清空媒体/草稿，创建和缓存刷新复核账号与 epoch。网络 Call 在排队前绑定会话 generation，禁止旧请求/401 重试采用新账号令牌；刷新失效事件同样绑定 generation，不能清除随后登录的账号。系统选图及录音授权在启动时绑定会话，回调后再次复核；分享/代理的一次性输入状态留在内存 ViewModel，避免屏幕旋转重复导入。无 AI 仍有手动录入，权限拒绝可继续文字输入或系统分享。

### 1. 模块组织（Clean Architecture + Jetpack Compose）

```text
apps/android/
├── app/                     # Application (Hilt), MainActivity, NavHost, 通知渠道初始化
├── core/
│   ├── network/             # Retrofit + OkHttp + Token Authenticator + OpenAPI 生成 DTO
│   ├── datastore/           # EncryptedSharedPreferences/DataStore（存令牌与 Health Connect ChangesToken）
│   ├── database/            # Room v3 离线缓冲库（生理待传队列 + 完整区间日程缓存 + 离线日程变更队列）
│   ├── health/              # Health Connect SDK 封装、权限声明与增量拉取器
│   ├── ble/                 # 系统蓝牙连接观察；旧 GATT 管道未启用
│   └── ui/                  # Material 3 Theme（对齐 Web tokens.css 深松绿/瓷白语义色）
└── feature/
    ├── energy/              # 穿戴连接状态、实时心率/HRV 面板、测试回放开关
    ├── schedule/            # 今日精力日程时间轴、突发过载救援确认 Sheet
    ├── team/                # 团队会议邀请通知、确认回执与发起轻量协同排会
    └── settings/            # 账号认证、隐私共享颗粒度与同步诊断
```

### 2. 穿戴设备后台采集与容错机制
1. **Health Connect 同步 Worker (`HealthSyncWorker` via WorkManager)**：
   - 触发条件：周期性每 15 分钟（`PeriodicWorkRequest`）+ App 启动/回到前台立即触发一次 `OneTimeWorkRequest`。
   - 失败退避与**强幂等入队**：入库 Room `pending_biometrics` 前**必须先生成确定性 `externalId`**（`Record.metadata.id` 或 `hc:{recordUid}:{subType}:{recordedAtEpochSec}`）；无网络或服务端 5xx 时暂存 Room，等待网络恢复后按每批 $\le 500$ 条补传；若收到 `422 INVALID_BIOMETRIC_SAMPLE`，按 `errors[].location` 剔除坏点避免死循环重传。
   - 权限降级：用户在系统设置撤销部分 Health Connect 权限时，不崩溃，在 `/energy` 顶部明确提示缺失的权限项并引导一键重授。
2. **手机蓝牙已连接设备展示 (`SystemBluetoothMonitor`)**：
   - 精力页只读取系统公开的 GATT/GATT_SERVER、HEADSET/A2DP 已连接列表，并监听连接、断开、名称和蓝牙开关广播；按设备地址去重，展示系统返回的真实名称。仅配对但未连接的设备不列入。系统未通过公开接口报告的设备不推测为已连接。
   - 不扫描、不配对、不建立 GATT 连接，不提供连接或重连按钮；Android 12+ 只请求 `BLUETOOTH_CONNECT`，不再声明扫描或定位权限。旧 `BleHeartRateManager` 保留为未启用代码，精力页和全局同步协调器均不再引用。
   - 蓝牙关闭或无权限时清空设备状态，返回前台重新查询；无设备时明确显示空态。健康读取、入队与上传仍通过 Health Connect 独立呈现，手机已连接手表不能代表已读到健康记录。数据保留期限及现有 15 分钟周期同步配置保持原样。
3. **系统级本地通知与双端日程同步联动**：
   - **认证令牌管理**：从 `POST /auth/login`、`POST /auth/refresh` JSON Body 读取 `refreshToken` 加密写入 `EncryptedDataStore`；OkHttp `Authenticator` 在遇到 `401 UNAUTHORIZED` 时使用互斥锁单飞调用 `/auth/refresh`。
   - **过载保护通知**：接收到 WS `energy.overload_alert` 时弹出高优先级通知，点击直达“精力救援确认页”。
   - **黄金协同会议与跨端日程闹钟联动**：收到 WS `schedule.updated`、`workspace.meeting_confirmed` 或 `workspace.meeting_cancelled` 时，立即拉取 `GET /schedule/items` 更新 Room 今日快照，并同步注册或取消 `AlarmManager` 本地提前提醒闹钟（`reminderMinutes`）。

---

### 3. Android 移动工作台页面与接口

界面沿用 [移动 Web 设计](../apps/web/DESIGN.md) 的专注、智能日历、精力、团队、我的五个入口。顶栏显示 WebSocket 连接状态，精力来源在专注摘要和精力主卡内显示。日历页的新增操作集中在工具栏，其他页面可从顶栏快速新增今日日程。

| 页面或动作 | Android 交互 | 当前 V2 接口 |
| --- | --- | --- |
| 账户通行证 | 登录、注册、密码可见切换、重新认证 | `POST /auth/login`、`POST /auth/register`、`POST /auth/refresh`、`GET /auth/me` |
| 专注 | 今日精力摘要、番茄／正向计时、任务完成 | `GET /energy/today`、`GET /schedule/items`、`PATCH /schedule/items/{id}`。计时使用本机截止时间。 |
| 智能日历 | 日／周时间地图、月网格及当日清单、按日／周缩放的甘特图、日期跳转、详情及编辑底部面板 | `GET /schedule/items?from=…&to=…`、`GET /energy/today?day=…`、`POST /schedule/items`、`PATCH /schedule/items/{id}`、`DELETE /schedule/items/{id}`。 |
| 日程导入 | 系统文件选择器、本机解析与预览、勾选后确认、逐条结果 | 分时间段 `GET /schedule/items` 核对重复，通过 `POST /schedule/items` 逐条提交。 |
| 紧急救援 | 预览和对比方案，显式应用或按历史撤销 | `POST /schedule/rescue/options`、`POST /schedule/rescue/apply`、`GET /schedule/rescue/history`、`POST /schedule/rescue/undo` |
| 精力 | 分数与来源、服务端节律曲线、Health Connect 同步状态与手机蓝牙连接设备名称 | `GET /energy/today`、`POST /biometrics/samples/batch`、`POST /biometrics/replay-seed` |
| 周期复盘 | 精力页进入。周度、月度、自定义日期，查看计划完成、精力趋势、日程分类、救援与穿戴摘要 | `GET /review/summary?from=…&to=…`。使用账号时区与服务端统计口径。 |
| 团队 | 工作区切换、授权后的成员状态、排会与回执 | `/workspaces/*` 成员、可用性、排会及回执接口，详见[团队契约](04-api-and-realtime-contracts.md) |
| 我的 | 修改名称与时区、选择主题、工作节律与团队共享设置 | `GET /auth/me`、`PATCH /auth/me`、`GET /energy/profile`、`PUT /energy/profile`、`PATCH /workspaces/{id}/me` |
| 连接诊断 | 登录页与「我的」检查服务；「我的」显示实时通道状态与本机穿戴待上传队列 | `GET /health`、`POST /biometrics/samples/batch` |

Android 调用当前 OpenAPI 声明的 33 个 REST 操作。登录后的自动续签与实时通道由拦截器及连接管线处理，分别调用 `POST /auth/refresh` 与 `POST /auth/ws-ticket`，实时事件走 `GET /api/v1/ws`。退出账户调用 `POST /auth/logout`，离线采集补传由 WorkManager 及手动入口共用同一队列。

复盘仅在当前页面处于前台时接收刷新信号。切换账号、时区或日期范围时重新查询，相同范围刷新失败时保留该范围的最近结果并明确提示。图表保留无精力快照的断点，选择日期后显示相应来源。

Android 日历根据活动视图计算账户时区的半开区间 `[from, to)`。周以周一为起点，月视图包含两端补齐的日期，甘特图可在当地自然日与整周之间切换。时间地图和甘特图使用实际经过时间裁剪跨日事件，并处理夏令时日期。周时间地图支持横向滑动，精力色带对应所选日期。月网格与周时间地图下方提供所选日期日程清单，所有视图复用同一详情及编辑面板。

浏览结果以 Room `cached_schedule_items` 为单一真相源按账号与时区实时投影，联网拉取区间时执行范围合并（`mergeFetchedRange`），保留区间外缓存及本地 `PENDING_*`/`CONFLICT` 条目；日历在前台显示时，日程／会议变更与 WebSocket 重连触发同步与范围刷新。Room 现已升级至 `version = 3`（保留 `Presentation` 显示属性并将生理样本与日程缓存经 `1 → 2 → 3` 迁移保留），新增 `cached_schedule_items.syncState` 与 `pending_schedule_mutations` 离线增删改队列：普通日程在离线时允许新建、编辑、删除与专注状态切换，同一本地条目的连续变更自动合并，并在网络恢复、WS 重连、回到前台及 `ScheduleSyncWorker` 触发时自动双向同步；团队会议编辑、紧急救援与文件导入仍要求联网。若服务端返回 409/4xx 冲突，单条标记为冲突并在日历页提供重试、强制重叠/覆盖或放弃入口；真机断网/重连全链路与 Room `2 → 3` 实机迁移仍需真机验收。

Android 导入支持 XLSX、CSV、TSV、分隔文本、ICS 和 JSON，每个文件最多 5 MiB，每次最多 2000 条。表格填写 `日程名称,日期,开始时间,结束时间,属性标签,备注` 或对应英文字段，结束时间也可用 `时长` 代替。XLSX 自动选取首张含有效日程的可见工作表，可切换工作表并重新核对预览。日期和时间支持 Excel 数值单元格。JSON 可使用日程数组，或含 `events`／`schedules`／`items`／`data` 数组的对象。ICS 的重复事件需先在来源日历展开。无时区的本地时间使用账户时区，时钟切换造成的歧义需在文件中显式给出偏移。文件内容在设备上解析，用户确认后才提交所选条目的表单字段。

导入前按标题、开始和结束时刻比对文件内和服务端的重复项。保存继续遵循现有日程冲突规则。写入途中遇到连接中断或 5xx 时暂停，将该条标记为待核对并保留已成功条目的反馈。重新选择文件时会重新核对服务端已存在的日程。

## 4. 双端能力边界对照（严禁越界）

| 能力项 | React Web | Android Compose | 共同唯一后端 (Go) |
| --- | --- | --- | --- |
| 穿戴硬件读取 (Health Connect / BLE) | 不支持（明确显示“由 Android 端采集同步”，可看结果与触发测试回放） | **主力采集与上报** | 存储清洗与基线计算 |
| 团队大屏排会时间轴矩阵 | **主力操作台**（多成员并排甘特/时间轴对比） | 简化版会议邀请、确认与移动发起 | 协同求解与冲突加锁 |
| 精力曲线与日程重排算法 | 仅渲染服务端方案与发送确认 | 仅渲染服务端方案与发送确认 | **100% 算法归属** |
| 离线能力 | 断网展示只读提示，禁止假装保存成功 | Room v3 缓存生理样本、完整日程区间与普通日程离线增删改队列，联网自动双向同步与冲突处理（团队排程/救援仍需联网） | 事务幂等与并发版本校验兜底 |

### 提前提示与到点自动专注

Web AppShell 与独立 FocusPage 通过嵌套上下文共用 FocusAutoStartHost；状态保存在内存，按 ownerId:sessionEpoch:itemId:startAt 标识 occurrence。Android 由 Activity 作用域 FocusViewModel 持有 ScheduledFocusAutoStart，首页和全局提示复用同一实例；settings 与 focus 共用 FocusPreferencesRepository，通过生成的 FocusApi 读取、完整保存云端偏好，网络恢复、前台返回、WS 重连和当前账户 planning.updated/preferences 事件时重读（校验 socket generation），偏好变化会重新对账闹钟。服务端未保存时默认开启、提前 5 分钟；Android 当前账户尚未成功读取偏好时仅显示提前提示、允许手动开始，不能凭默认开启值自动推进日程或覆盖云端设置。已加载的当前账户偏好可在断网期间继续使用。

仅当前账户 planned / in_progress 的有效未过期区间参与，recovery 不自动专注，meeting 纳入并允许跳过。正数 reminderMinutes 优先，否则使用 focusLeadNoticeMinutes；关闭自动开始仍显示提示。Web 对 noticeAt/startAt/endAt 设精确边界，并监听 focus/visibilitychange；Android 使用注入 clock 对账并将休眠间隔限制在最近时间边界。倒计时按实际剩余秒显示。

状态流为 prompted → starting → auto_started，或 skipped / failed；只有手动重试能离开 failed。跳过只作用于本次 startAt，改期重新参与；已启动的 occurrence 不因暂停、休息或完成重新启动。账户/登录批次变更立即清空；旧异步响应不会写入新会话。Web PATCH 使用版本前置条件，成功后更新缓存；Android 使用现有离线优先仓库，成功同步或本地入队后才开始计时。

空闲且跨过开始边界或处于 60 秒宽限期时自动开始；刚进入且迟到超过 60 秒先询问。正在专注、自定义计时或休息时提示冲突，保持原计时，必须显式选择结束当前并切换，或继续当前并跳过。Web 显式切换保留原始测量片段。startedAt 始终取真实启动瞬间；自动倒计时为 max(60, floor((endAt-now)/1000))，不补记迟到时长。后台挂起期间未执行的计时不回填。

Web 提前提示与现有桌面提醒共用 occurrence 去重键；通知权限仍须用户操作授权。Android 通知包含 itemId 与 ownerId，进入 focus 并定位日程，运行中不覆盖选择；认证批次切换同步失效闹钟注册，接收器验证当前有效批次及 occurrence。recovery 已显式设置的普通提醒继续保留。应用被系统终止时仅由系统通知提醒，重新打开后按晚到确认规则处理，不声称保证进程外自动计时。


## 邮箱验证码注册

Android 和 Web 注册时先申请邮箱验证码。切换邮箱后清空输入，提交时保留前导零。已有账号登录流程不变。

## 个人日程删除与撤销

- 两端通过已有日程 PATCH 接口将状态改为 `cancelled`，携带原版本，并以返回的更新时间作为本次删除的精确版本。团队会议仍由团队流程管理。恢复前查询包含已取消记录的原时段，核对账号、日程 ID、时间、取消版本与期限，再以 `X-Expected-Updated-At` 和 `X-Require-Conflict-Free` 恢复原状态。已恢复的记录无需再次写入。
- 已同步删除仅保留最近五条，按客户端保存时间起算 30 分钟，到期即禁止恢复。Web 同一标签页刷新后可继续撤销，sessionStorage 不写入标题、备注或凭证。Android 使用应用私有 DataStore，保留标题但排除备注与展示元数据。退出账号清除记录。两端独立保存，撤销列表不跨设备同步。
- Android 待同步删除随本地队列保留。撤销会以事务恢复缓存及先前合并的待同步编辑。发送中的删除不能并发撤回。同步冲突可从最近删除核对。尚未上传的新建项若被删除，新建与删除相互抵消，不产生云端恢复记录。
