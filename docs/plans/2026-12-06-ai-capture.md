# 跨端多模态快速录入实施记录

依据用户提供的四阶段规格实施。仓库已有 README、CI 和文档移动的未提交变更须保留。

## 设计

Huma DTO 是唯一协议来源。独立 capture 认证处理器提供 capabilities 与 parse；parse 只读，不写入附件、草稿或日程。Provider 只接收输入、当前本地时间与上一轮草稿，服务端严格校验后通过现有 schedule.List 和用户私有 energy_snapshots 增强。客户端确认后复用现有创建接口；重排通过现有 Rescue 预览与确认协议。

缺 Key 时 capabilities 明确 disabled。全局请求体仍为 2 MiB，仅 POST capture/parse 使用配置的 6 MiB。Provider 网络请求限时，错误使用 RFC 9457，不暴露 Key、媒体或上游响应原文。模型不支持 JSON Schema 时仅对明确的格式不支持错误回退 JSON object。

Web 沿用工作台令牌、模态框与账户会话边界。Android 沿用 Compose/Hilt/Room/提醒路径，录音权限和采集在可见 Activity 中完成，悬浮服务仅使用 specialUse 前台类型。

## 执行顺序与验证

- [x] 阶段 1：补配置、Huma 契约及路由；导出 OpenAPI 后锁定客户端接口。
- [x] 阶段 1：实现 Gemini、OpenAI 兼容、独立 ASR、严格校验、按用户限流、冲突与精力增强。httptest 覆盖协议；真实 PG 覆盖区间、隔离与精力匹配。运行 vet / race。
- [x] 阶段 2：生成 Web 类型，媒体采集与压缩，编辑和确认卡片，多轮与 Rescue 预填，壳层快捷键。运行 typecheck / build / test。
- [x] 阶段 3：生成 Kotlin API，透明 Activity、分享、磁贴、悬浮服务及权限状态，编辑确认、缓存和闹钟刷新。运行 testDebugUnitTest / lintDebug，构建 APK。
- [x] 阶段 4：更新 docs/04、05、07，记录配置、真实验证结果和真机清单，列出变更文件。

## 并行边界

后端契约完成前不实施客户端调用。锁定契约后 Go、Web、Android 在各自目录内工作；根代理负责集成与文档，审阅并重新运行各端门禁。不得手改生成产物、跳过断言或把未执行的门禁标为通过。

## 配置示例

默认 `AI_PROVIDER=disabled`，缺相应 Key 时也返回 enabled:false。Key 只注入服务端进程环境；客户端不接触 Provider 凭据。下列模型名是配置示例，按部署账号实际开通的模型调整；本次未调用任何付费模型。

Gemini 原生多模态：

```dotenv
AI_PROVIDER=gemini
AI_TIMEOUT=20s
AI_CAPTURE_MAX_BODY_BYTES=6291456
AI_RATE_LIMIT_PER_MINUTE=12
AI_GEMINI_API_KEY=<服务端密钥>
AI_GEMINI_BASE_URL=https://generativelanguage.googleapis.com
AI_GEMINI_MODEL=gemini-2.5-flash
MAX_REQUEST_BODY_BYTES=2097152
```

DashScope 通义千问兼容接口（文本/图片）：

```dotenv
AI_PROVIDER=openai_compat
AI_TIMEOUT=20s
AI_CAPTURE_MAX_BODY_BYTES=6291456
AI_RATE_LIMIT_PER_MINUTE=12
AI_OPENAI_API_KEY=<DashScope密钥>
AI_OPENAI_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode/v1
AI_OPENAI_MODEL=qwen2.5-vl-72b-instruct
AI_OPENAI_SUPPORTS_VISION=true
AI_OPENAI_SUPPORTS_AUDIO=false
MAX_REQUEST_BODY_BYTES=2097152
```

此 DashScope 组合默认不启用录音；图片/文字仍可使用。若需语音，给该 LLM 配置任意实际支持 OpenAI `/audio/transcriptions` 协议的 ASR，例如：

```dotenv
AI_ASR_API_KEY=<独立ASR密钥>
AI_ASR_BASE_URL=https://api.openai.com/v1
AI_ASR_MODEL=whisper-1
```

ASR 转写随后送入配置的通义 LLM。不要仅把不兼容的 DashScope ASR 地址填入该字段；它要求标准 multipart transcriptions。OpenAI 原生音频仅 WAV/MP3；Web 本地转换为 16kHz 单声道 WAV，Android 录音为 AAC/M4A，后者需 Gemini 或支持相应容器的独立 ASR。capabilities 新增 supportedAudioMimeTypes 显式表达该差异。

Compose 已转发全部 AI 变量，`.env.prod.example` 提供默认禁用配置；部署前显式加载环境或使用 Compose env-file，程序不会自动读取 `.env`。Nginx 两层保留全局 2m，仅精确 parse 路径允许 6m 并流式转发/内存缓冲。网站麦克风策略为同源 self；录音仍需浏览器安全上下文和用户授权。自定义 body 上限/超时须同步两层代理，不改变全局 2 MiB。

## 实际验证（2026-12-06）

| 范围 | 命令 | 实际结果 |
| --- | --- | --- |
| 契约 | `go run ./cmd/export-openapi -out ../../contracts/openapi.json` | 已导出，重新导出比对一致 |
| Go | `go vet ./...` | exit 0 |
| Go + 真实 PostgreSQL 16 | `go test -race '-ldflags=-linkmode=external' -count=1 -json ./... -timeout 180s` | exit 0；338 条测试/子例通过，包含 77 条 PostgreSQL 结果，零跳过/失败 |
| Go 防漏测 | JSON 报告管道输入 `go run ./cmd/check-test-results` | `Verified 338 passing test results, including 77 PostgreSQL results; no skipped tests.` |
| Web 类型 | `npm run gen:api`、`npm run typecheck` | exit 0 |
| Web 生产构建 | `npm run build` | exit 0；无 500 kB chunk 警告 |
| Web 全量单测 | `npm test -- --reporter=dot` | exit 0；59 文件、634 项通过 |
| Web 浏览器（生产构建） | `E2E_BASE_URL=http://127.0.0.1:4173 npx playwright test e2e/ai-capture.pw.ts --workers=2` | 桌面/手机 × 浅色/深色 4 项通过；桌面快捷键、手机按钮、固定样本、零业务写入、Rescue 预填正确 |
| 生产配置 | `node --test scripts/verify-deploy-config.test.mjs`、`node scripts/verify-deploy-config.mjs` | 15/15 通过；配置检查 PASS |
| Android | `powershell -ExecutionPolicy Bypass -File apps/android/scripts/gen-api.ps1` | OpenAPI Generator 成功生成客户端，ScheduleApi 复用已有 Hilt 提供器 |
| Android 单测 / Lint / APK | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain --max-workers=2` | exit 0，BUILD SUCCESSFUL；17 套件、53 项测试通过，零失败/跳过；Lint 0 错误、45 警告；Debug APK 已构建 |

Android 报告：`apps/android/build/capture-final-gates.log`、`apps/android/app/build/test-results/testDebugUnitTest/TEST-*.xml`、`apps/android/app/build/reports/lint-results-debug.{xml,html,txt}`。APK：`apps/android/app/build/outputs/apk/debug/app-debug.apk`，22,650,503 字节，SHA256 `57B0917FC177DB03211F01F60C305A2410E7E361CFBE143D935B8DA2596F16D4`。最终冻结代码后完整执行门禁，3m5s 结束；45 个警告保留（版本与样式建议等），未设 suppression/baseline、未关闭 Lint。

Android 初轮生成契约补齐既有 focus 字段，修正 ReviewWindow 测试样本并增加相应零值断言；并行编辑曾导致 Lint 源文件快照失效，冻结后重跑。之后真实 Lint 检测到旧版磁贴 `startActivityAndCollapse(Intent)` 调用错误，改为 API34+ PendingIntent collapse / 旧版 PendingIntent.send 后，全量测试、Lint 与 APK 构建通过。

Go 报告：`.appdata/qa/ai-capture-go-tests.jsonl`；Web 报告：`.appdata/qa/ai-capture-web-tests-final.log` 与 `ai-capture-web-build.log`。Windows 当前 Go1.27.4/TDM-GCC9.2 race 首跑有加载错误，使用本次进程的 `CGO_ENABLED=1`、GCC bin PATH、`CGO_LDFLAGS=-lsynchronization` 与外部链接后完整通过；没有更改系统/项目永久工具链。测试库为本地独立 PostgreSQL16 `shixu_batch2_test`，测试各用随机 schema，不使用开发/生产业务表。

本机复跑示例（仓库根目录，独立 PostgreSQL 需先启动；不要指向生产库）：

```powershell
$env:Path = (Resolve-Path .appdata/toolchains/go/bin).Path + ';' + $env:Path
$env:CGO_ENABLED = '1'
$env:CC = 'G:\study\c.C++\Dev_C_v6.3\Dev-Cpp\TDM-GCC-64\bin\gcc.exe'
$env:CGO_LDFLAGS = '-lsynchronization'
$env:Path = (Split-Path $env:CC) + ';' + $env:Path
$env:TEST_DATABASE_URL = 'postgres://postgres@127.0.0.1:54743/shixu_batch2_test?sslmode=disable'
go -C services/server vet ./...
go -C services/server test -race '-ldflags=-linkmode=external' -count=1 ./...
npm --prefix apps/web run typecheck
npm --prefix apps/web run build
npm --prefix apps/web test
$env:JAVA_HOME = 'F:\Download\jdk21'
$env:ANDROID_HOME = 'F:\Android\Sdk'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
Push-Location apps/android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain --max-workers=2
Pop-Location
```

临时测试 PostgreSQL 和 Web 预览进程在验收后关闭；不保留测试监听端口。路径仅代表本机工具位置，其他机器按各自安装位置调整。

Web 首轮全量两项旧测试因并行构建竞争超时，原用例定向 29 项通过。另一次全量仅新快捷键测试的冷加载等待失败；单测预加载被测模块后，保持原超时/断言，实际浏览器覆盖冷加载和快捷键，全量 634 项通过。已有部分 React act 警告仍会输出，不代表测试失败；未过滤警告、跳过测试或放宽断言。

生产构建浏览器测试使用本机 Chromium 路径及 `vite preview`；首次桌面用例在认证恢复完成前发送快捷键，修正为等待已登录悬浮按钮出现，再验证快捷键冷加载，四种组合全部通过。测试时长与断言未放宽。

视觉证据：`apps/web/.impeccable/review/capture-{desktop,mobile}-{light,dark}.png`。机械检查返回 `[]`，独立审阅确认工作台风格、可滚动编辑区与固定确认页脚；这些是明确的界面测试样本，不是实际 AI 识别。无 Android 设备、未真实调用 Gemini/OpenAI/DashScope/ASR，未启动生产 Nginx。

## 已审阅的保护措施

- parse 零日程/精力快照写入；复用既有 schedule 创建及事务冲突检查，救援必须先预览再显式应用。
- 普通重叠需勾选允许；urgent/硬锁定重叠导向救援。时长/截止不适用救援时保留草稿并引导修正。
- 已保存和结果不明条目保留回执且不再作为待创建草稿解析，网络/5xx 不自动重试创建。
- 账号/epoch 切换隔离媒体、旧响应、系统选图、录音授权、排队请求与 401 重试；刷新失败事件不能清除后续登录账号。
- Android 图片准备保留在内存 ViewModel，旋转不会重复导入或丢失准备结果；录音离开前台即取消并清理临时文件。

## 真机手工验收（尚未执行）

1. 设置启用悬浮球、授权/撤销悬浮权限、拖拽贴边、轻点展开与输入法、通知关闭。
2. 麦克风拒绝/重授、长按进入可见录音窗口、60 秒自动停止、退到后台取消及临时文件清理。
3. 从微信、钉钉、相册分享图片/文字，照片选择返回、旋转、选图过程中切换账号。
4. 添加下拉快捷磁贴，在锁屏解锁后进入录入；ROM 限制悬浮窗时磁贴和分享仍可用。
5. 多条草稿编辑/重新解析、部分保存失败核对、紧急冲突进入主界面救援预览/应用/撤销。
6. 创建后检查 Room 今日缓存与提醒闹钟，另一端查看日程和精力查询刷新。
7. 国产 ROM 自启动、电池优化、后台回收、重启后的实际保活行为，避免承诺持续驻留。

当前限流为单进程用户级令牌桶，多实例需要部署层统一配额；服务端按白名单/容器/大小校验，60 秒由端侧采集限制；不声称防止恶意客户端上传伪造时长。本次未提交、推送或部署，已有用户文档/CI 修改保留。

完整新增/修改路径逐项列于 [变更文件清单](2026-12-06-ai-capture-files.md)。独立代码审阅收敛后未发现未解决的 P1/P2；Web 视觉审阅仅覆盖上述四张固定样本，不扩张为真机或真实模型验收结论。
