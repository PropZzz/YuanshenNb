# `apps/android` — Kotlin + Jetpack Compose 客户端

## 技术栈与锁定版本

- **JDK & SDK**：`JDK 17 / 21`（实测 Temurin `21.0.2`）、`compileSdk 36` / `targetSdk 35` / `minSdk 26`
- **构建插件**：`Gradle 8.14`（自带 `gradlew` / `gradlew.bat`）、`AGP 8.9.3`、`Kotlin 2.0.21`、`KSP 2.0.21-1.0.28`
- **UI 与架构**：`Jetpack Compose`（BOM `2024.10.01`, Material 3 对齐 `tokens.css`）、`Navigation Compose 2.8.4`、`Hilt 2.52`
- **穿戴采集与离线缓冲**：
  - **Android Health Connect SDK `1.1.0`**（读取睡眠分期、HRV RMSSD、静息心率、心率、活动消耗）
  - **原生 BLE GATT (`0x180D` Heart Rate Service)**（现场实时心率 & RR 间期通道）
  - **WorkManager `2.10.0`** + **Room `2.6.1`** + **DataStore `1.1.1`**
- **网络与契约**：`Retrofit 2.11.0` + `OkHttp 4.12.0` + `kotlinx-serialization-json 1.7.3`（由 `OpenAPI Generator 7.27.0` 生成 `app/src/main/kotlin/app/shixu/core/network/generated/`）

## 包边界（单 `:app` 模块 Clean Architecture）

```text
apps/android/app/src/main/kotlin/app/shixu/
├── app/                     # ShixuApplication (Hilt), MainActivity, Navigation
├── core/
│   ├── network/generated/   # scripts/gen-api.ps1 自动生成（禁止手改）
│   ├── datastore/           # Android Keystore + AES-GCM 原子加密令牌信封
│   ├── database/            # 按账号隔离的 Room 待传队列与今日只读快照
│   ├── health/              # 最小权限、14 天历史 / ChangesToken 增量 / Worker
│   ├── ble/                 # 0x180D 扫描、0x2A37 解析、60s RR/RMSSD 聚合
│   └── ui/theme/            # ShixuTheme（浅/深色 ColorScheme 对齐 Web tokens.css）
└── feature/                 # energy / schedule / team / settings 页面与 ViewModel
```

## 起步与常用命令

```powershell
# 1. 根据 ../../contracts/openapi.json 重新生成 Kotlin DTO 与 Retrofit 接口
powershell -ExecutionPolicy Bypass -File apps/android/scripts/gen-api.ps1

# 2. 运行单元测试与 Lint 门禁
cd apps/android
.\gradlew.bat testDebugUnitTest lintDebug
```

> 模拟器访问宿主机 Go 服务端默认通过 `BuildConfig.API_BASE_URL`（`http://10.0.2.2:8080/`）。

真机通过 `local.properties` 的 `shixu.apiBaseUrl` 或环境变量 `ANDROID_API_BASE_URL` 指向可达的服务端地址；Debug 支持本地 HTTP，正式部署应使用 HTTPS。`local.properties` 不入库。

## 已接通的产品闭环

- **移动工作台**。底部五个入口沿用移动 Web 的顺序，专注、精力和黄金协作窗口使用深青主卡。页面与接口映射见[客户端架构文档](../../docs/05-client-web-and-android.md#3-android-移动工作台页面与接口)。
- **账号**：真实注册、登录、`/auth/me` 会话恢复、令牌单飞轮换与注销。刷新遇到断网或 5xx 会保留有效的 Refresh Token；服务端明确拒绝时才清除并引导重新登录。
- **专注与日历**：支持按账户时区绘制的日／周时间地图、月网格与日期清单、按日／周缩放的甘特图。各视图共用日期选择、详情和编辑流程。日程属性标签通过服务端同步，已有的目标关联会在详情中展示。番茄计时使用真实时钟截止时间，切换 Tab 后继续计时。服务端救援预览展示三套策略、指标和逐项前后对比，确认后应用，可按快照撤销。
- **日程导入**：在智能日历使用系统文件选择器读取 XLSX、CSV、TSV、TXT、ICS 或 JSON。Excel 支持切换可见工作表，预览显示重复与无效项，确认后提交勾选条目并展示逐条结果。
- **团队**：创建/邀请码加入/切换工作区；成员名册与服务端脱敏状态；本人三档隐私设置；选择参会人后请求黄金窗口，显式确认后创建会议，并可接受/拒绝或按权限取消会议。端侧不计算排程。
- **精力与设置**：仅绘制服务端返回的分数、因子、整点曲线、来源诊断；无样本显示基线估算，显式回放显示 `replay_demo`。账户、时区、主题、工作时段和 chronotype 均调用真实保存接口。
- **周期复盘**：在精力页选择周度、月度或自定义日期。计划完成、精力趋势、救援和穿戴摘要均来自 `GET /review/summary`。连接诊断可在「我的」中检查服务、查看实时连接及补传队列。
- **采集补传**：Health Connect 五类最小读取权限、首次近 14 天、ChangesToken 增量与过期后 48 小时重拉；按系统支持情况单独申请后台读取权限。WorkManager 周期 15 分钟及前台触发，网络可用时每批最多 500 条上传；确定性 externalId + Room 唯一主键防重；422 仅剔除服务端指出的坏点，断网/5xx 保留批次。
- **BLE**：扫描标准 `0x180D` 设备，按 Flags 解析 8/16 位心率、能量字段及 RR 列表；剔除超过 25% 跳变的 RR，60 秒窗口聚合心率与 RMSSD 后入队。保持应用前台进行采集，离开前台自动停止；不提供 RR 的设备不会产生假 HRV。
- **双端联动**：短效票据 WebSocket、指数退避重连、重连后重新拉取状态；日程/会议事件更新今日 Room 快照与本地提醒；精力过载通知点击进入救援页。提醒使用不需特殊权限的非精确 AlarmManager 闹钟，并尊重通知授权。

## 验证与当前边界

`testDebugUnitTest` 覆盖契约反序列化、令牌轮换、离线刷新保留会话、加密持久化与损坏数据、BLE 协议/RR、Health Connect 单位转换、队列账号隔离、500 条上限、422 坏点处理和 5xx 保留。

常规门禁为 `testDebugUnitTest lintDebug`，APK 可另执行 `assembleDebug`。不得跳过失败项、降低锁定版本或手改 `generated/`。

- 尚需在真实 Android 设备验证权限授权流程、系统后台策略、真实设备 BLE/RR、通知到达，以及浅/深色与小屏视觉；本地构建和 JVM 单测不能替代这些验收。
- 冷启动需要服务端恢复账户资料后进入工作台；进入后断网时，可显示按账号隔离的今日只读快照，不能离线假保存。
- Health Connect 不可用、缺少权限或不支持后台读取时会明确提示；已缓存样本仍可补传。当前契约没有删除生理样本的接口，Health Connect 的删除变更不伪装成服务端已删除。
- Android 不持有调度或精力推理算法；会议/救援是否可应用、版本冲突和隐私脱敏以服务端结果为准。

## 核心原则

- Android 端**不重写**精力曲线或团队调度算法，仅负责：
  1. 授权并采集穿戴设备原始生理数据；
  2. 展示今日精力电量、个人日程与团队会议确认/提醒；
  3. 接收服务端推送的疲劳过载保护建议并触发用户确认。
## 对话式调度助手与个人 API 配置

主界面顶栏、系统分享、快捷磁贴和悬浮球现在共用对话助手。支持切换或删除会话、查看跨端历史与工具溯源、发送文字/图片/语音。五种提案均须单独确认，业务调用复用原有日程与团队仓库，成功后同步缓存与提醒。创建使用提案 ID 作为幂等键；修改和取消携带原日程版本，过时提案由服务端拒绝。新建草稿内联编辑后先回传助手重新核对，再确认新的提案。手动录入及原快录 API 保留。

「我的 → AI 模型与 API 调配」及助手顶部可点击的模型胶囊提供 Gemini、OpenAI、通义千问、DeepSeek、火山方舟及自定义预设；模型与地址均可修改。默认显示配置列表与图文／语音／ASR 能力徽标，添加或编辑后展开表单，独立 ASR 默认折叠。密钥显隐仅作用于本次输入，收起表单、离开配置或切换账户会清空输入；服务端仅返回掩码，编辑留空保留原密钥。支持真实连接测试、启用、删除及切回系统默认。预设使用 `gpt-4o-mini`、`qwen-vl-plus`、`deepseek-chat` 等示例，火山方舟需自行填写模型或推理接入点。

助手采用两行紧凑顶栏，首屏建议点击即发送。发送后立即显示本地用户气泡、附件与推演状态并清空输入；失败恢复文字与媒体。对话安全解析加粗、代码、列表和引用；图片显示 48dp 缩略图，语音显示时长，录音显示倒计时。自动滚底和脉冲动画尊重系统动画设置。

提案以语义色条与图标区分五类操作，时间统一按账户时区显示。新增提案默认折叠微调，通过 Material 日期及时间选择器编辑；夏令时不存在的时间会被阻止。修改／救援显示原时段删除线与新时段，精力徽标保留真实来源说明。团队名称只读取当前账户已缓存的工作区列表，无法映射时显示“当前团队工作区”。普通新增直接确认，取消、救援和团队会议仍保留二次确认；软重叠仍须额外勾选，硬冲突不可执行。

本机仅保存提案确认 ID 与结果回执，防止操作成功而对话标记失败时再次执行；回执失败重试只同步状态。超过五分钟的待确认提案须重新核对，已成功执行的回执同步不重复操作。录音期间锁定对话、发送与模型切换，离开前台立即取消并清理临时文件。网络中断或进程中断后的不确定操作须先去日历或团队核对。账户切换清空对话、媒体与密钥草稿，在途响应按会话隔离。真实设备仍需验收：个人 Key 测试/启用、悬浮窗语音查精力、分享图片生成提案、全部五类确认与跨端刷新、旋转和权限恢复。JVM/Lint/APK 门禁不能替代这些验收。完整交付记录见 [对话助手验收记录](../../docs/plans/2026-12-06-ai-assistant-delivery.md)。

## 多模态快捷录入

「我的 → 全局快捷悬浮球」可开启全局浮球或直接打开录入窗口。系统分享支持 `image/*` 和 `text/plain`，下拉快捷设置可添加「快捷录入」磁贴。悬浮服务使用 specialUse 前台通知；录音始终通过可见透明 Activity 获取麦克风权限并采集，禁止从后台仅凭已授权权限启动 microphone 前台服务。离开录音窗口会取消录音并立即删除临时 M4A。

图片在设备内按长边 1280 像素、JPEG 80% 压缩；录音为 16 kHz 单声道 AAC/M4A，最多 60 秒。仅在 capabilities 支持 audio/mp4 或 audio/m4a 时开放录音，原生仅接受 WAV/MP3 的模型提示配置独立语音转写。媒体仅保留在当前窗口内存；关闭、切换账户或退出登录后清空。未启用 AI 时显示真实降级状态并保留手动录入。多条草稿均需确认，软重叠需要额外勾选；AI 草稿编辑后必须重新解析再确认。救援条目预填现有日历救援流程，继续预览并确认后才调整日程。网络中断后的创建结果标为待核对，避免直接重试造成重复。

验证命令（Windows JDK 21）：`./gradlew.bat testDebugUnitTest lintDebug assembleDebug`。真机还须验证：悬浮权限授予/撤销、浮球拖拽吸附与键盘输入、麦克风拒绝/重授/60 秒截止及切后台清理、系统相册选择、微信图片与文字分享、锁屏后快捷磁贴、退出或切换账户时在途请求隔离、Room 与闹钟更新、国产 ROM 后台限制。开发机未连接设备时不得声称这些真机检查已通过。

本轮 UI 还需在小屏／横屏、大字号、浅深色和关闭系统动画的设备上检查：两行顶栏、日期／时间弹窗、折叠编辑、列表表单、密钥显隐及附件恢复；浮球待机 3 秒半隐、触摸恢复、缓动吸边、底部拖动隐藏区、销毁后覆盖层清理。JVM 测试覆盖账户时区与跨日时间、夏令时选择、Markdown、配置预设、缓存名称、乐观发送／失败恢复与在途账户隔离；浮球触控阈值、目标区与边缘计算由纯函数单测覆盖。

## SSE 实时对话与情境入口

助手通过 `POST /api/v1/assistant/sessions/{id}/messages/stream` 接收 SSE；每个事件由 `event: <type>` 与 `data: {"type":"…","payload":{…}}` 组成。`transcript` 立即显示语音转写，`tool_start` / `tool_done` 显示步骤、结果与耗时，`delta` 追加 Markdown，只有 `done.response` 才更新完整消息与待确认提案。`error`、HTTP 错误、内容类型不符或提前断开都会恢复原文字和附件，并提示先核对对话历史；不会自动重新发送 POST。原非流式发送接口与方法保留。

流式连接复用原 AuthInterceptor、TokenAuthenticator 与账户代际标记，仅关闭长流读取超时。解析器支持 CRLF、注释心跳、多行 data 和事件大小限制；点击“停止”立即取消网络调用并清除本轮临时回复及工具状态。停止后可点“核对对话历史”，保留恢复的输入和附件，避免完成结果丢失时盲目重发。实时滚底与工具指示遵从系统动画开关。

主工作台顶栏、日历所选日期、已有日程详情和编辑面板共用助手宿主。情境 Chip 显示当前日期、所选日程或团队，可关闭后再发送。请求中的 `uiContext` 仅使用生成的契约：`activeRoute`、`focusedDay`、`selectedItemId`、`selectedItemTitle`、`activeWorkspaceId`。精力页和日历仅在服务端真实返回 `overloadAlert` 时展示减负按钮，并带当日上下文自动发送。页面上下文和初始指令采用账户代际绑定的一次性进程内交接；对外 Intent 不携带可自动发送的原始指令，旋转不重复发送，切换账户后旧请求作废。

本地回归包含 SSE 分帧/体积保护、真实 HTTP 401 刷新、HTTP 错误保真、非 SSE 拒绝、半途断开不重发、阻塞读取立即取消、延迟收集账户隔离、实时状态提交/回退、历史核对保留输入、上下文透传与一次性交接。完整门禁：

```powershell
$env:JAVA_HOME = 'F:\Download\jdk21'
$env:ANDROID_HOME = 'F:\Android\Sdk'
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --max-workers=2
```

真机验收时：在日历选择非今日日期并从顶栏打开助手，确认 Chip 与日期；在已有日程详情点“让 AI 调整此日程”，确认标题与选中日程上下文；仅在真实过载预警出现时点减负按钮，确认只自动发送一次。观察转写、工具步骤、回复增量，生成中点“停止”，确认未出现半成品提案且输入/附件恢复；点“核对对话历史”检查停止前刚完成的结果。再覆盖切换账户、旋转、断网、关闭系统动画及大字号，最后显式确认提案检查既有回执、五分钟过期与跨端日历更新。JVM/Lint/APK 不能替代这些真实服务和设备验收。
