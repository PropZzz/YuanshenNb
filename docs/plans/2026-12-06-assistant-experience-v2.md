# AI 调度助手体验增量实施与验收

## 设计与边界

以用户提供的完整需求作为已授权设计。沿用现有 Go/Huma、React 与 Compose 架构、语义主题、只读工具、显式确认、幂等回执及账号隔离。个人习惯独立存储，仅作为不可信偏好注入提示词，不能改变真实冲突或精力校验。继续在当前含未提交修改的工作副本增量开发，不覆盖已有变更。

偏好 GET/PUT 使用 AssistantPreferencesDTO（schedulingHabits、voiceAutoSend、updatedAt），安全默认值为空列表与 false。会话 PATCH 返回 AssistantSessionDTO。SQL 强制用户归属；偏好广播 preferences scope，会话广播 sessions scope。所有新增 DTO 由 Huma 导出再生成双端类型。

双端保持紧凑输入区，模型和会话使用轻量菜单，完整设置承载模型与习惯；未配置时提供服务商与密钥两步上手。快捷时间偏移只改变草稿并调用既有服务端复核；执行仍要求有效复核和显式确认。执行后定位日历使用账号范围内一次性指令。错误恢复显式重试，禁止自动重发结果不确定的请求。

## 执行任务

- [x] 服务端：新增 0007 独立偏好表、偏好校验/读写、归属限定会话重命名、WS 事件与 Send/Stream 上下文注入；先补回归测试并验证缺失行为。
- [x] 契约：导出 contracts/openapi.json，运行 Web gen:api 与 Android gen-api.ps1；检查新增接口与 scope 强类型。
- [x] Web：菜单与紧凑输入、最新进度、偏好与冷启动、自动发送录音、快捷草稿复核、重命名、错误恢复与日历定位高亮；补对应 Vitest。
- [x] Android：同步模型/会话菜单、偏好与冷启动、自动语音与悬浮球入口、快捷草稿复核、查看日程、错误恢复；补 ViewModel 单元测试。
- [x] 验收：Go vet/test/race 和真实 PostgreSQL；Web typecheck/build/test；Android testDebugUnitTest/lintDebug。记录实际输出，遇到环境限制如实记录并尽可能修复。
- [x] 文档：更新数据库、契约与双端文档，交付改动清单、门禁实测和完整端到端验收路径。

## 实测记录

Go最终复审版：`go vet -p 1 ./...`、`go test -p 1 -count=1 -json ./...`、`go test -race -p 1 '-ldflags=-linkmode=external' -count=1 -json ./...` 全部退出0。普通与race均18包、425条通过结果（包含子用例）、106条真实PostgreSQL结果、0失败/跳过，并通过 `cmd/check-test-results` 完整性校验。独立PostgreSQL16.16集群端口54745，测试使用随机schema，完成后正常关闭并保留数据，未改动开发数据库。Windows race沿用本机GCC外部链接配置。

OpenAPI重复导出SHA256一致，Web与Android生成脚本均退出0。部署守卫增加0007必需迁移检查，`node --test scripts/verify-deploy-config.test.mjs` 为19/19通过，`node scripts/verify-deploy-config.mjs` 退出0。

浏览器最终复审版 `npx playwright test e2e/ai-assistant.pw.ts e2e/assistant-stream.pw.ts e2e/assistant-loop.pw.ts --workers=1` 为16/16通过（桌面1440px与手机390px、浅深主题）。覆盖：两步测试启用、会话重命名、微调服务端复核、确认前零业务写入、确认后单次写入、日历高亮2.5秒、模型菜单切换、API密钥清理与焦点归还，以及既有SSE停止/截断恢复、WS保留草稿、批量与撤销回执恢复。

Web最终复审版：`npm run typecheck`、`npm run build`、`npm test -- --maxWorkers=1` 全部退出0，75个测试文件、788项测试通过；构建Vite阶段11.77秒。曾在Go/Gradle/浏览器与4个Vitest worker并行时，既有日历导入草稿测试触发5秒超时（其余786项通过）；该18项文件保持源码与断言不变单独复跑全部通过，最终全量单worker375.82秒全部通过，不提高超时、不跳过测试。

Android最终复审版：`./gradlew.bat testDebugUnitTest lintDebug --console=plain --offline` 整体 `BUILD SUCCESSFUL`（4分4秒），32 suites、160项单元测试、0失败/错误/跳过，包括WS12项与ViewModel33项；Lint为0 errors、46 warnings（现有项目告警）。该轮同时包含远端终态权威时间、首次会话网络恢复和录音期间远端关闭自动发送的三个先红后绿回归。JDK使用本机 `F:/Download/jdk21`，SDK为 `F:/Android/Sdk`；未更改系统工具链配置。

全部本轮开发检查已完成；测试用Vite5173与独立PostgreSQL54745均已停止，源码保持未提交工作副本。真实Provider与设备步骤仍按下文人工验收，未宣称已完成真机验证。

证据目录：`.appdata/qa/assistant-experience-20261206/`。Go使用 `go-{test,race}-review.jsonl`、对应summary与exit；契约 `contract-review-verification.json`；Web使用 `web-{typecheck,build,test,e2e}-review.*`；Android各轮原始日志单独保留。UI机械检查仅保留三条与既定设计/明确需求一致的告警：既有3px提案语义色条、面板宽度过渡与自动增高输入框高度过渡；减少动态效果时禁用这些动画。日历增量机械检查无告警。

## 改动清单

| 范围 | 主要文件与行为 |
| --- | --- |
| 数据库 | `services/server/migrations/0007_assistant_preferences.sql`；JSONB数组/长度数据库约束、用户级联、更新时间触发器、可回滚 |
| Go | `internal/aiassistant/preferences.go`、`service.go`、`agent.go`；`internal/api/assistant.go`、`ws.go`；`internal/apiadapter/assistant.go`。偏好/重命名接口与私有广播，每轮只读习惯上下文，执行后真实日程快照 |
| Go测试 | `preferences_test.go`、`applied_proposal_test.go`、`api/assistant_preferences_test.go`、HTTP/WS集成及迁移/契约库存测试 |
| 契约 | `contracts/openapi.json`、Web `src/api/schema.d.ts`、Android生成 `AssistantApi.kt` / 三个新模型 / `WsAssistantUpdatedPayload.kt` |
| Web助手 | `assistant-modal.tsx`、`assistant-surface.tsx`、`assistant-toolbar.tsx`、`assistant-popover.tsx`、`experience.ts`、`preferences-card.tsx`、`quick-provider-setup.tsx`、`provider-center.tsx`、`proposal-card.tsx`、`queries.ts`、`assistant.css` 及对应Vitest |
| Web日历与同步 | `assistant-bridge-store.ts`、`calendar-page.tsx`、`time-map.tsx`、`calendar.css`、`api/ws.ts`、`api/use-realtime.ts`、壳层原始焦点捕获，以及日历/WS回归测试 |
| Android | `AssistantViewModel.kt`、`AssistantRepository.kt`、`AssistantSheetContent.kt`、`AssistantProviderContent.kt`、`AssistantPreferencesContent.kt`、`AssistantProposalCard.kt`、`AssistantCalendarBridge.kt`、`AssistantHostNavigator.kt`、`MainActivity.kt`、QuickCaptureActivity/OverlayService与录音桥，及ViewModel/WS/体验测试 |
| 文档与部署检查 | `docs/01-domain-and-database.md`、`04-api-and-realtime-contracts.md`、`05-client-web-and-android.md`、`06-design-system-v2.md`、`07-security-testing-and-delivery.md`、服务端README；`scripts/verify-deploy-config.*` |

开始任务时已经存在Go工具/流式过滤和双端助手未提交改动；本轮保留并增量接入。工作副本未提交、未推送、未部署，未修改归档 `project_plan.docx`。

## 审查修复与保留边界

- 录音开始/完成绑定当前账号与会话，最新云端开关决定是否自动发送；会话被远端删除、关闭开关或账号切换不能把语音发入另一对话。
- 习惯管理保留未保存编辑，API表单编辑不能冻结消息和偏好跨端刷新。
- 快捷微调仍须服务端重新返回冲突/精力建议，硬冲突/未同意软重叠/过期/结果不明仍阻断；写入必须显式确认。
- 新建提案标记执行时从本人实际日程保存时间快照；跨设备已打开卡片的本地草稿不能覆盖执行事实。撤销核对使用实际保存区间，响应丢失只核对/同步，不重复写入。
- 救援历史未保留实际选择策略时，只定位救援日期，不把任一候选策略的diff猜成真实执行ID；会议通过本人日程的meetingProposalId匹配真实日程。
- 真实服务商密钥、语音设备与Android真机体验不以单元测试或固定数据页面替代；长按悬浮球经可见Activity的窗口切换、首次权限、系统取消和厂商限制仍须设备验收。

## 端到端验收路径

1. 使用未配置模型的正式账号打开助手，选Gemini / 通义千问 / DeepSeek / OpenAI，粘贴测试Key并点“测试并启用”。核对失败提示、成功启用、Key不出现在保存列表明文中。
2. 顶栏模型菜单进入“管理全部API与习惯设置”，添加“午休12:30–14:00不排会”并开启“语音录完自动发送”。另一端确认已同步；编辑中收到云端更新不丢本地草稿。
3. 顶栏点另一个已保存模型或系统默认，直接生效，不必打开完整设置。
4. 录音后停止；Android另测长按悬浮球后松手。确认自动进入当前对话流式状态；另一端关闭开关或切账号后不应误发。网络失败恢复输入，可显式重试/检查API/同步历史。
5. 生成新建提案，在摘要点“推后30分钟”或“挪到明天”，观察复核进行期间不可执行；核对服务端冲突和精力结果。硬冲突继续阻止确认。
6. 明确确认后仅生成一条日程，点“在日历中查看”跳对应日期；Web真实日程块高亮2.5秒，减少动态效果时静态描边。重开助手或另一端已打开卡片收到更新后定位仍正确。
7. 核对幽灵预览、批量确认与原位撤销；模拟撤销回包丢失时只核对取消记录并同步状态，不重复删除。会话菜单重命名后另一端刷新，不丢输入。

代表截图：`apps/web/.impeccable/review/assistant-experience-{desktop,mobile}-{light,dark}.png`、`assistant-experience-wide-{light,dark}.png`、`assistant-experience-cold-{desktop,mobile}.png`、API列表与编辑同前缀截图。均为固定数据浏览器验收，不能称为真实Provider或Android实机结果。
