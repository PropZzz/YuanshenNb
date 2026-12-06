# 对话式 AI 调度助手与 BYOK 交付记录

日期：2026-12-06。代码位于当前工作区，保留原快录及其他未提交改动；没有提交、推送、部署或修改 project_plan.docx。

## 已实现

- 用户多配置管理、启用/切回系统默认、已保存或未保存表单的真实轻量连接测试；Gemini 与 OpenAI 兼容协议覆盖各服务商可编辑预设和可选独立 ASR。
- AES-256-GCM 加密主/ASR密钥；GET/LIST仅掩码，编辑留空保留；生产强制独立加密主密钥，禁止内网目标。
- DNS解析后检查并固定连接目标IP，禁用代理和重定向，LLM/ASR共用防护。个人配置优先于系统默认，旧capture parse走同一路由。
- 原生Gemini/OpenAI多轮工具调用，最多四轮、统一超时，语音先转写以保存后续上下文；数据库只存附件元数据，不存原始媒体。
- 六种属主隔离工具：查日程、读已保存精力、公开团队信息、真实黄金窗口、真实救援方案、生成五类提案。缺少快照如实返回 unavailable；团队计算复用只读隐私路径。
- Web/Android会话历史、文字/图片/语音、工具来源、五类提案确认、API调配中心；确认复用既有业务事务与缓存/Android提醒。
- 日程新建持久幂等键，修改/取消原子检查精确更新时间；业务成功但提案标记失败只重试标记，未知结果暂停重复执行。
- 0006迁移、唯一OpenAPI及双端生成类型、全局2MiB/指定媒体POST6MiB的双层代理设置和文档同步。

## 本地运行与配置

按[服务端README](../../services/server/README.md)准备PostgreSQL和goose。已有数据库只应用未执行迁移，不手工重复执行原迁移或清空开发数据：

~~~powershell
# 仓库根目录，配置自己的本地数据库与认证设置
$env:APP_ENV = 'development'
$env:DATABASE_URL = 'postgres://shixu:your-password@127.0.0.1:5432/shixu_v2?sslmode=disable'
$env:AI_PROVIDER = 'disabled'  # 仍可登录后添加个人BYOK
$env:AI_TIMEOUT = '60s'       # 含转写和工具循环，上限2m
$env:AI_ALLOW_PRIVATE_URLS = 'false'
# 推荐生成并备份独立32字节密钥；开发不设置则使用开发默认值
$taskKey = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Fill($taskKey)
$env:AI_CONFIG_ENCRYPTION_KEY = [Convert]::ToBase64String($taskKey)
Set-Location services/server
goose -dir migrations postgres $env:DATABASE_URL up
go run ./cmd/api
~~~

从同一环境启动Web：进入apps/web执行npm run dev。Android模拟器沿用http://10.0.2.2:8080/后端地址。生产使用.env.prod.example和docker-compose.prod.yml，加密主密钥必须替换并安全备份；更换主密钥会使原配置不可解密，应先规划密钥迁移。密钥不放进Web构建变量或Android BuildConfig。

BYOK示例：选择Gemini模板，填个人Key和账户可用模型，测试后保存启用；或选择OpenAI兼容模板，填写实际Base URL/Model/Key。能力开关需符合所选模型；手机M4A需要Gemini或支持M4A的独立ASR。预设是可编辑示例，不承诺用户账户已开通对应模型。

本地Ollama/vLLM仅限开发：Go进程设置AI_ALLOW_PRIVATE_URLS=true，选择自定义兼容，Base URL例如http://127.0.0.1:11434/v1，Model填已安装模型，API Key按本地服务要求填写非空值（无鉴权Ollama可用ollama）。需要模型支持工具调用，音频可另配ASR。生产禁止此开关；本机未启动真实Ollama验证。

## 真实验证证据

完整记录位于.appdata/qa/assistant-20261206/，Android记录位于apps/android/build/。

| 范围 | 已执行结果 | 证据 |
| --- | --- | --- |
| Go | vet退出0；完整race 374项通过，其中92项真实PostgreSQL、18包，零失败/跳过，包含协议Schema回归 | go-summary.json、go-race.jsonl、go-race-summary.log、go-vet.exit |
| Web | typecheck/build退出0；63文件/652测试全部通过，零跳过 | web-typecheck.log、web-build.log、web-vitest-final.json |
| 浏览器 | 桌面1440px/手机390px、明暗主题：旧快录+助手8场景通过；紧凑提案后助手4场景再次通过 | web-browser.log、web-browser-final.log；apps/web/.impeccable/review/assistant*.png |
| 部署静态 | 17项通过，含0006、双代理消息6MiB、生产加密变量/禁止内网 | deploy-tests.log |
| 契约 | Huma重新导出与contracts/openapi.json字节哈希相同，TypeScript/Kotlin由脚本生成 | openapi-verified.json |
| Android最终完整门禁 | unit/lint/assemble退出0，BUILD SUCCESSFUL in 5m24s；22套/70测试、零失败跳过，Lint0错误/46警告 | apps/android/build/assistant-final-gates.log、app/build/test-results/testDebugUnitTest/与lint-results-debug.xml |

本机Windows竞态检查使用外部链接器；不带链接选项的竞态二进制因宿主工具链DLL入口不匹配不能启动。实际命令：

~~~powershell
# services/server
$env:TEST_DATABASE_URL = 'postgres://postgres@127.0.0.1:54743/shixu_batch2_test?sslmode=disable'
$env:CGO_ENABLED = '1'
$env:CC = 'G:\study\c.C++\Dev_C_v6.3\Dev-Cpp\TDM-GCC-64\bin\gcc.exe'
$env:PATH = 'G:\study\c.C++\Dev_C_v6.3\Dev-Cpp\TDM-GCC-64\bin;' + $env:PATH
$env:CGO_LDFLAGS = '-lsynchronization'
go vet ./...
go test -race '-ldflags=-linkmode=external' -count=1 -json ./...

# apps/web
npm run typecheck
npm run build
npm test -- --maxWorkers=2

# apps/android，JAVA_HOME=F:/Download/jdk21，ANDROID_HOME=F:/Android/Sdk
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain --max-workers=2

# 仓库根目录
node --test scripts/verify-deploy-config.test.mjs
~~~

QA数据库是独立PostgreSQL16的54743端口实例，测试使用随机schema并清理；未清空开发数据。Mock仅用于外部模型协议与UI样本；数据库并发/归属/真实引擎验证使用实际PostgreSQL。

## 真机端到端验收

1. Web和手机登录同一账户，在API调配中心填个人Key，测试显示真实延迟后保存启用；另一端刷新显示同一配置且只有掩码。编辑模型留空密钥再测试，确认使用修改后的表单；切回默认核对来源。
2. 手机授予悬浮、麦克风和通知权限，语音询问“今天精力如何，有哪些日程”。核对工具来源、数据新鲜度/无数据提示、转写和后续语音上下文；录音期间切会话/发送应被阻止。
3. 系统分享一张安排截图；不点确认前日历没有变化。微调新建提案，重新核对冲突/精力后确认，检查服务端、Web、Room与本地提醒同步。
4. 请求改期或取消，核对前后信息再确认。另一端先修改同一日程后执行旧提案，应被版本校验拒绝。两个设备同时确认同一新建提案只产生一个日程。
5. 说明“今天突发两小时任务，帮我重排”，比较三种真实策略的移动/延后/恢复代价，确认后检查快照及原有撤销；团队工具核对黄金窗口、参与人与隐私后确认。
6. 模拟业务成功但提案标记失败，重试只同步回执；未知网络结果暂停重复执行并核对日历。验证退出/切账户、录音取消、旋转、图片回调不会泄露旧账户内容。
7. 验证麦克风拒绝/重授、60秒截止、切后台、浮球拖拽吸附与输入法、相册/微信分享、锁屏磁贴、通知停止、TalkBack、小屏/深色和厂商后台限制。

未连接真实设备或模拟器，上述真机项目未执行；没有用户模型Key，未进行外部服务商端到端调用；Nginx仅静态配置验证，未在本机启动。APK、Mock测试和截图不能代替这些验收。

## 变更清单

迁移：services/server/migrations/0006_ai_assistant_and_provider_configs.sql。

- Go新增internal/aiassistant的agent/service/tools/profiles/crypto及测试、迁移测试；api/assistant.go及契约测试、apiadapter/assistant.go、cmd/api/assistant_test.go；aicapture的urlguard/resolver/draft、config测试、schedule/assistant_safety_test.go。
- Go修改Huma路由/Schema/原capture能力、capture和personal适配、capture/config/schedule/workspace服务、testutil迁移、runtime/main及其HTTP集成测试。
- Web新增features/assistant的assistant-modal/proposal-card/provider-center、assistant.css、queries/receipts和四个测试文件；新增e2e/ai-assistant.pw.ts；修改FAB、shell/测试、设置/偏好抽屉、旧快录浏览器测试。
- Android新增feature/assistant的ActionReceiptStore、AssistantProposalMapping、AssistantProviderContent、AssistantRepository、AssistantSettingsCard、AssistantSheetContent、AssistantViewModel、ProviderEditorState及五个测试文件；修改capture Activity/overlay、MainActivity、Settings、网络/Hilt、Schedule/Workspace Repository及能力测试。
- 生成：contracts/openapi.json、Web schema.d.ts、Android AssistantApi/新增模型/ScheduleApi及脚本重生成文件，未手改DTO。
- 配置/文档：.env示例、生产Compose、双Nginx、部署校验；docs01/04/05/07、Android README、Web DESIGN、计划与交付记录。

逐文件列表及生成目录说明见[助手文件清单](2026-12-06-ai-assistant-files.md)。

## 审查收尾

Web独立视觉审查结论ship，八张桌面/手机明暗截图已检查，机械检测[]。安全审查发现并修复跨设备幂等/版本检查、会话连接池饥饿、受限存储导致回执崩溃和救援回执被旧策略阻塞。Android审查提出录音会话边界、控件名称、旧建议刷新与编辑表单测试；修复后重新执行完整门禁，22套70测试全过、零跳过，Lint0错误/46警告，APK构建成功；独立审查已逐项确认原发现resolved。未设置抑制或放宽断言。

APK：[app-debug.apk](../../apps/android/app/build/outputs/apk/debug/app-debug.apk)，22,652,228字节；SHA256为184A5B99F8C924C6F6BFC83D65568E60955D2605B24F687FD0BC3A14D02EFB44。构建时间为2026-12-06 13:39:17（客户端Asia/Shanghai）。

