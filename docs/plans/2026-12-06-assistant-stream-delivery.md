# SSE 实时对话与日历情境联动交付记录

日期：2026-12-06（Asia/Shanghai）。本轮实现用户要求的 Go + Web + Android 增量能力，保留任务开始前的全部未提交内容；未提交、推送或部署，未修改 `project_plan.docx`。以 `.appdata/qa/assistant-stream-20261206/baseline-status.txt` 为工作区基线。[逐文件清单](2026-12-06-assistant-stream-files.md) 共 99 个文件，含 20 张重新生成的浏览器截图；APK 与验证日志另列。

## 已实现的闭环

| 场景 | 本轮结果 |
| --- | --- |
| Go 增量接口 | 新增已鉴权 `POST /api/v1/assistant/sessions/{id}/messages/stream`；原 JSON POST 的参数和响应兼容，复用相同限流、校验、只读工具和最终事务 |
| 上游真流式 | Gemini `streamGenerateContent?alt=sse`；OpenAI `stream:true`，按 index 拼接分片 tool arguments；网关返回普通 JSON 时兼容一次文本增量 |
| 实时事件 | ASR 完成即发转写，工具前后发进度与安全摘要，回复文本边收边发，完整消息对提交后发 done |
| 取消 | Web AbortController / Android Job 取消立即停止网络等待，清除临时文本/工具/气泡并恢复原输入与附件；事务提交前不留半轮历史或提案 |
| Web 情境 | route、日期、选中日程、团队通过内存 bridge 同步；输入区有可清除的日期/日程胶囊；发送时带可选 uiContext |
| Web 预览 | 五类提案悬停预览或点击固定并导航目标日；日/周地图显示只读虚线时间块；编辑草稿/切救援策略同步预览，执行/忽略/关闭/换账号清理 |
| 一键拉起 | Web 日程详情预填调整请求；真实精力过载在精力页、日历与壳层提供自动发送减负请求。Android 日历日期、详情/编辑、精力过载和顶部入口共用助手宿主 |
| Android 流 | 同一认证 OkHttp 克隆长流客户端，readTimeout=0；有界 SSE 行解析、立即取消、实时转写/工具/Markdown、“停止”和保留草稿的历史核对 |
| Android 情境 | 生成的 AssistantUIContext、可关闭 Chip；自动发送请求通过进程内一次性令牌交接，绑定 user:epoch，导出的 Activity 意图不携带可直接自动执行的明文请求 |
| 部署 | 两级 Nginx 对 stream 精确路径开放 6 MiB，关闭请求与响应缓冲/缓存，HTTP/1.1 与长超时；保留全局大小限制 |

日历幽灵块只复制服务端提案时间和 Diff，复用时间投影，不计算冲突或调度；CSS 和元素本身都设置 `pointer-events: none`。新建/会议为主色“拟新增”，改期/救援为删除线原时段及目标时段，取消为红色“拟取消”。点击预览导航日视图便于定位；移动端助手保持模态，用户可关闭面板再查看日历。

## SSE 与情境协议

完整字段与示例以 [API 规范](../04-api-and-realtime-contracts.md) 和 [生成 OpenAPI](../../contracts/openapi.json) 为准。Huma `RegisterExtraSchemas` 导出 `AssistantUIContext`、`AssistantStreamEvent`、`AssistantStreamPayload`，已运行 Web / Kotlin 代码生成，客户端未手写替代 DTO。

`AssistantSendMessageRequest.uiContext` 可选；其中 `activeRoute`（最长100）、`focusedDay`（本地 date）、`selectedItemId`（UUID）、`selectedItemTitle`（最长200）、`activeWorkspaceId`（UUID）均可省略。这些字段只作为本轮非权威提示；模型对“这天”“这个日程”仍需工具核验，所有数据访问继续按当前用户/成员关系校验。

每帧形如：

```text
event: delta
data: {"type":"delta","payload":{"content":"正在核对安排"}}

```

| type | payload |
| --- | --- |
| transcript | `{text}` |
| tool_start | `{name,label}` |
| tool_done | `{trace: AssistantToolTrace}` |
| delta | `{content}` |
| done | `{response: AssistantSendMessageResponse}` |
| error | `{code,message}` |

响应为 `text/event-stream; charset=utf-8`，事件与15秒注释心跳立即 Flush；清除本连接 WriteDeadline，设置 no-cache/no-transform 和 X-Accel-Buffering=no。流建立前错误使用标准 Problem Details，建立后使用 error。客户端只接受完整成帧 done，将正式消息/提案写入当前会话；Web 和 Android 检查消息角色及会话归属。

取消和断网不能证明服务端尚未提交。完整事务已提交但 done 丢失时，以刷新后的服务端历史为准；两端提示核对历史，保留输入，不自动重发 POST 或尝试非流式重复轮次。提案执行继续保持稳定幂等键、精确版本、5分钟过期重检、硬冲突阻断、软重叠显式同意和已有回执机制。

## 实测门禁与证据

| 检查 | 最终实测结果 | 本地证据 |
| --- | --- | --- |
| Huma 导出与双端生成 | 已执行；重复导出 OpenAPI 哈希一致 | `contracts/openapi.json`、Web schema、Android 生成文件；Go contract 测试 |
| Go vet | exit 0 | `.appdata/qa/assistant-stream-20261206/go-vet-verified.log` / `.exit` |
| Go 全量 race + 真实 PG | 394 条通过结果（含子用例），94 条真实 PG 结果；18 个测试包通过，0测试失败/跳过，exit 0 | `go-race-verified.jsonl`、`go-summary-verified.json`、`.exit` |
| Web typecheck | 通过 | `web-typecheck.log` |
| Web build | 通过，exit 0；8.54s | `web-build.log` |
| Web 全量 Vitest | 71 个测试文件、719 项测试全部通过；0失败/跳过，179.99s，exit 0 | `web-test.log`、`web-vitest.json` |
| 浏览器最终回归 | 12/12 通过，38.3s，exit 0 | `web-browser-final.log` |
| 双层代理静态检查 | 18/18 通过，exit 0 | `deploy-green.log` |
| Android unit/lint/assembleDebug | exit 0，4m23s | `android-gates.log` |
| Android JUnit XML | 28 套件、109 测试；0失败/错误/跳过 | `apps/android/app/build/test-results/testDebugUnitTest/` |
| Android Lint | 0 errors / 46 warnings，与此前基线数量一致 | [Lint HTML](../../apps/android/app/build/reports/lint-results-debug.html) |
| 独立审查 | 两处发现均修复并独立复核，无剩余实质发现 | `.appdata/qa/assistant-stream-20261206/review.md` |

上表省略前缀的日志均在 `.appdata/qa/assistant-stream-20261206/`。Go 运行命令为 `go vet ./...` 和 `go test -race '-ldflags=-linkmode=external' -p 1 -count=1 -json ./...`，真实数据库为既有隔离 QA PostgreSQL 16（127.0.0.1:54743），没有使用开发业务数据。`cmd/export-openapi` 没有测试文件，因此 Go JSON 另记录1条包级 skip；没有跳过测试用例。Web 运行 `npm run typecheck`、`npm run build`、`npm test -- --maxWorkers=2`；Android 使用 JDK21 执行 `gradlew.bat testDebugUnitTest lintDebug assembleDebug --max-workers=2`。

最终[机器汇总](../../.appdata/qa/assistant-stream-20261206/summary.json)记录门禁结果与未验范围；[SHA256 清单](../../.appdata/qa/assistant-stream-20261206/sha256-manifest.json)记录本轮99个文件的最终内容。隔离测试数据库和Web预览已停止，见[清理记录](../../.appdata/qa/assistant-stream-20261206/cleanup-verified.json)。

浏览器使用真实本地 HTTP chunk server + 固定接口数据，在桌面1440×1000与手机390×844验证：done前转写/步骤/增量已可见、停止断连并恢复、error/非法/截断无重复POST、上下文清除、预览日期导航/只读/零写入/执行后清除、明暗主题、溢出及页面异常；同时回归旧单次快录。全部12项最终结果来自重定向的原始日志。`web-browser.log` 另保留早期8项成功的控制台转录并明确标注来源。

此前重负载并行检查出现过原有5秒用例超时；没有放宽断言或超时，保留初次日志并降低并发重跑。Web中途全测恰好加载了独立审查新增的预览回归测试，在修复落盘前观测到1失败，证据保留为 `web-vitest-before-preview-fix.json`；最终结果以上表为准。JSDOM导航、React act 等已有提示没有被静默屏蔽。

独立审查修复证据：上游已发终止帧但HTTP连接不关闭时，原先会等到超时；现在完整终止帧即关闭读取，Gemini/OpenAI回归通过。固定幽灵预览原先不随草稿/救援选择变化；新增真实组件回归先失败，修复后同步，且不会覆盖其他提案或重建已清除预览。Web认证刷新等待期间停止的重发竞态、错误done会话归属也有定向测试。Android测试覆盖延迟Flow账户代际、阻塞读取取消、协议错误、停止恢复、历史核对和一次性情境交接。

一次设计检测仍提示此前保留的两项样式：用户指定的3px提案语义条、单面板430/760px宽度过渡。本轮沿用既有视觉和减弱动效支持，没有关闭规则或修改配置来掩盖提示；新增幽灵块未报出检测项。记录为 `web-design-detector.json`。

## 安装包与截图

[Android Debug APK](../../apps/android/app/build/outputs/apk/debug/app-debug.apk)：22,904,502 bytes。

SHA256：`4D207AD484DA7CF40A04FC51C0BEF27B49BBE61A8DF008C5CF6EAF41C17E6FFC`

流式过程：[桌面截图](../../apps/web/.impeccable/review/assistant-stream-desktop.png)、[手机截图](../../apps/web/.impeccable/review/assistant-stream-mobile.png)。幽灵预览：[桌面浅色](../../apps/web/.impeccable/review/assistant-ui-desktop-light.png)、[桌面深色](../../apps/web/.impeccable/review/assistant-ui-desktop-dark.png)。其余截图见文件清单。截图使用测试数据/减弱动效，不代表真实模型或 Android 外观。

## 桌面浏览器与真机端到端验收

实际设备尚未连接，真实供应商凭据未用于本轮验收；以下为待执行步骤。Nginx仅做静态验证，未在本机启动代理实例。

1. 启动真实Go/数据库与Web，配置本人Provider。选择非今日日期打开助手，确认上下文日期；从日程详情进入，确认选中标题。清除胶囊后发送，查看请求不再带选中项。
2. 分别使用Gemini/OpenAI兼容端点，发送文字/图片/语音；观察转写、工具步骤耗时和逐段增长的回复，确认生成期间日历无业务变更，done后才出现可确认提案。兼容网关普通JSON返回也能完成。
3. 在模型回复中途点击停止，确认上游断开、临时回复清除、输入和附件恢复、无半成品提案。点击核对历史；额外测试刚完成时断网，以历史识别已提交轮次，避免盲目重发。
4. 桌面悬停/固定五类提案，确认日/周列的新增/原/目标/取消样式和目标日期导航；修改草稿或救援策略，核对幽灵块随之更新。点击地图底层仍为正常日历操作，幽灵块本身不可拖动/点击。
5. 显式确认、忽略和关闭助手分别检查预览清理；确认才落库，日历/精力/团队刷新，回执重试不重复业务操作。覆盖硬冲突、软重叠、过期、精确版本变化。
6. 等待真实服务端过载预警或显式标记的回放测试源，在精力/日历减负入口拉起；确认仅一次自动发送，提示日期正确，没有预警时不出现该入口。
7. 安装上述APK，使用日历顶部/详情/编辑与精力入口验证Chip、一次性拉起、工具/文本流、停止和历史核对；覆盖真实麦克风/分享、旋转、大字号、明暗主题、系统关闭动画、前后台和悬浮权限。
8. 两端生成中切换账号/退出，确认旧流取消，旧情境/媒体/预览清空，迟到结果不会出现在新账号。真实双层代理部署下等待超过全局WriteTimeout，确认15秒心跳与逐帧输出持续有效。

手动验收需记录所用Provider/模型/设备/版本与真实观察；Mock协议、PG、浏览器和JVM门禁通过不替代这些结果。
