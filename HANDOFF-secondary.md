# 二级界面样板交接
工作区 G:/study/c.C++/cproject/.dart/lib/Ruanchuang-main，开始时 HEAD b0068c3，git status 干净。保留现有修改，勿 reset。中文沟通，用 impeccable，不重跑全量评审。
方向：深青品牌、白色为主，统一浅灰信息区，深青点睛，避免大块彩色背景。先双端日程详情、精力详情、复杂菜单。其余分批覆盖。只在本机验证，不联网、不用真实账号。
证据位置 .appdata/qa/secondary/{before,after}，Web 使用 5173 已有本地服务、Edge 游客模式，Android 用 visual-tests/V2VisualTest.kt specimen* 和 Robolectric API 34。
完成：Web styles/secondary-surfaces.css + components/ui/secondary-surfaces.tsx，日程详情、精力分数弹窗、日历显示筛选；Android core/ui/theme/SecondaryPalette.kt + components/SecondarySurfaces.kt，ScheduleDetailSheet、EnergyScoreHero 弹窗、FocusHeroCard 任务菜单。GlacierDropdownMenu 共用底色/边线也随之改变。未改业务和 API。
证据：.appdata/qa/secondary-compare.html 内嵌改前改后 36 张，按终端、浅深色和样板切换。Web Edge 390/1440 模拟触摸，Space 改选，Esc 返回筛选，页面无横溢；Android V2VisualTest 29 项通过，独立窗口截图非真机，未实测外接键盘。Android 样板用 .\\gradlew.bat -I visual-tests/visual.gradle -Pkotlin.incremental=false :app:testDebugUnitTest --tests app.shixu.visual.V2VisualTest.specimen* --offline。Web 拍照用本机 5173 访客，避免固定 Playwright 时钟导致浮层动画停在透明状态。
下一步：先核对三组样板；分批迁移 Web Select/Popover/Drawer/Dialog、表单与导入救援，再迁移 Android 其余下拉项、编辑 Sheet、日期选择和确认弹窗。专注沉静，精力柔和，日历清爽，复盘突出数据。每批关注键盘、焦点返回、触控、长内容、大字、两种主题，保持用户现有改动。不要重新进行全量评分。

最终 Web 863/863、类型检查及生产构建通过；Android 266/266 常规单测、29/29 视觉交互测试通过，Lint 0 errors, 76 warnings。未提交。

最新反馈已执行：双端样板改白底，上一版与白底对照 .appdata/qa/secondary-white.html。白底增量验证 Web 231 项，Android specimen 3 项。后续以白底版为准。
白底深青扩展轮：Web Dialog/Drawer、登录、助手、下拉与表单，Android 共享面板、弹窗、选择和 24 处输入框。Web 863 项通过，最后 CSS 微调后补测 122 项，tsc 和构建通过。Android 266 单测、29 离线渲染通过，lint 0 错误 76 警告。对照 .appdata/qa/unified/index.html，未验真机和全部业务状态。后续优先真机检查软键盘及长表单。
Web 优先轮：专注页区分加载、失败、缓存与空数据，支持重试。日程列表和 48 小时基线用同一只读可重复读事务，已测并发插入修改。Web 865/865，503 文案补测 72 项，tsc/build 通过；临时 PostgreSQL 16 下 go vet ./... 及 go test -race -ldflags=-linkmode=external ./... 通过（默认链接报 0xc0000139），测试库已停。截图 .appdata/qa/unified/{390,1440}-{error,retry}.png。待办：复盘历史范围与目标失败态。
续轮已完成：复盘复用现有历史 API 游标（首批10、按需50），账号/会话隔离、周期过滤、去重与重试，标记导出完整性。目标未载入不再显示零或无到期目标。新增后定向 245/245、tsc、build、git diff --check 通过，未重复全量。截图 .appdata/qa/unified/workflow.html，模拟 API，未部署。下一步用重叠短日程验证 390px 周视图与键盘可达性，再检查撤销误移除。

Web 日历轮：390px 四条重叠从 23×27 改为 44px 高以上的选择入口，支持 Esc、逐条详情、并排拖动（97px 宽）。误移除记录后 12 秒内可在提示中找回，受原 30 分钟、5 条、账号会话与版本限制，不触发 API。已核对 PATCH 版本与冲突保护。定向 211/211、tsc、build、diff 检查通过。模拟 API 截图 .appdata/qa/unified/overlaps.html。待办：综合验收时检查跨日、极密集日视图、真实触控拖动与跨端冲突；未部署。

跨日轮：已修复次日片段拖动截短、触控取消与旧版本覆盖、午夜结束被截为23:55。日/周密集同名选择增加序号、日期、地点。复用 undo-recovery.pw.ts 的本地接口，新增触控/键盘、版本冲突用例4项通过；预览与请求一致性追加断言2项通过（重复项不累加）。Vitest定向54项及增量31项有重合；tsc/build通过。临时PG16 TestOvernightMove... -race 通过，库已停。截图 .appdata/qa/unified/overnight.html。仅模拟触控/接口；下步核查夏令时回拨重复钟点的编辑保存是否保留原偏移，未验真机。

回拨与专注：纽约第二次 01:15→02:15 原显示120，现60；编辑保留原始微秒及起止/截止偏移，重复钟点可选，版本冲突不覆盖。专注完成补版本检查和冲突刷新，不把失败的完成请求计为完成。定向58项、最终4个桌面/移动模拟 E2E（修正选择器为combobox），两个独立临时PG16 -race 测试、tsc/build通过。无契约变动。截图 .appdata/qa/unified/fold.html。下步：补查回拨时段拖动与导入的偏移处理；未验真实跨端。

Android 启动收尾：原生启动主题衔接 Compose，600ms 后仍在加载才提示，就绪即绘制，160ms 淡出，关闭动画时跳过。Robolectric API34 明暗/快慢/热启动/减少动效 5 项、会话 6 项通过。后将浅色导航栏属性限至 API27+，assembleDebug、lintDebug 通过（0 错误 40 警告），v2 验签通过。预览、测试 XML、未安装的 2.0.0 debug APK 在 .appdata/qa/startup/（打开 index.html）。无设备，未验原生交接、真机冷暖启动帧率。下一轮 Web 回拨拖动与导入，calendar-layout.test.ts、schedule-import-parser.test.ts 各已复现一项失败。

Web 回拨拖动/导入：复现 4 项失败，移动/改结束沿用原偏移；ICS TZID 重复钟点取第一次、UTC 可指定第二次，保留秒，按来源时区区分 P1D 与 PT24H。表格/JSON 歧义行提示补偏移。定向 45 项、tsc、Chromium 桌面/390px 模拟 4 项通过（模拟 API），截图 .appdata/qa/unified/{desktop,mobile}-fold-import.png。临时 PG16 隔离库 Go HTTP/服务层 -race 通过（本机需 -ldflags="-linkmode=external"），含旧版本拒写与读回，库已停。未改线上数据。
下批优先验证 schedule-import.tsx 逐行 POST 没有 Idempotency-Key，服务端已支持重放，模拟已落库后 503 再点重试；其次核对 schedule-course-parser.ts 周日重复钟点仍直接使用 localDateTimeToISO。

Web 导入重试：已复现 2 行中第二行落库后 503，重试变 3 行。现同一预览逐行复用随机 Idempotency-Key，503 锁定来源可手动重试，断网无确认仍提示核对，账号/会话切换清空预览并停止余行。键仅在本次预览内有效，刷新或重新选文件不保证重放。课表回拨起止歧义按周拦截并提示偏移。定向 72 项（71 + 新增切账号用例）、tsc，桌面与 390px 模拟 API 4 项通过，截图 .appdata/qa/unified/{desktop,mobile}-course-retry.png。临时 PG16 Go -race 外部链接模式 ImportRetryAfterLostResponse 通过（同键重放、跨账号隔离、异载荷 409），库已停。未接线上。

Web 选择器：实测悬停 6px 引起年份漂移 672/528px。Select、ComboboxInput 移除悬停强制居中，键盘只滚当前列表；DateTimeField 单焦点环，小时/分钟列独立滚动。Vite 去重 Radix focus-scope，解决弹窗滚轮被锁和移动助手丢焦。77 项定向、16 项桌面/390px Chromium 模拟、tsc/build 通过。截图 .appdata/qa/unified/{desktop,mobile}-section{,-before}.png。未验真机。

### 助手本机直连（未部署）
Web / Android 助手可选服务器或本机直连，默认服务器。直连仅内存、文字最近五轮、OpenAI 兼容和 Gemini 原生。学校 GLM 本地 Chromium（模拟应用登录，真实上游）与 Android 编译客户端 JVM 均收到预期流式回复。Web build、助手 134、Playwright 桌面/手机模拟 2、Android 单测 40 和 Debug APK 签名均通过。产物在 .appdata/qa/unified/direct-setup.png、shixu-direct-debug.apk。待授权 Android 真机、其他供应商及正式域名跨域验收。未安装、未变更线上配置。

### 本机直连智能调度（未部署）
从直连连接成功页「开启智能调度」进入共享助手工作区。密钥、模型地址只在客户端，消息、附件和原始模型回复经过时序，复用原会话、工具、安全校验和提案确认。/messages/stream 接受 {directProtocol,input}，device_request SSE 后同路径 POST {replyId,raw}，一次性、账号会话绑定、进程内等待，部署多实例需会话粘性。每轮收齐再回传，首字较慢。需前后端同版本。
学校 GLM + 临时 PG16 + 本地 Go：Chromium 与 Android 编译客户端 JVM 均查询蓝鲸实验课、生成一条提案；Web 确认并撤销 Android 生成的方案后数据库 cancelled，原课 planned。未用真实日程。Web build、137 单测、4 Playwright、Android 助手/采集 140、Go 定向 -race -ldflags=-linkmode=external 均通过。临时服务已停。产物 .appdata/qa/unified/{device-final.png,device-mobile.png,shixu-direct-schedule-debug.apk}。待真机与多模态、其余工具实测。

### 生产更新 2026-12-28 17:47 CST
已授权上线 https://121.196.242.174/ ，版本 e3f066b-working-20261228T1738 为工作区构建，发布包 SHA256 6fa6462ad0892286ac7e89fa4049eed0c77f9ccbf3f6196fda1086899b46efe7。systemd shixu-api + Nginx，独立 shixu-postgres 容器，原 shixu_v2 / shixu_pg_data，不要新建 Compose 生产库。原环境、JWT、AI 加密配置与 TLS 保留。Android BuildConfig 指向同一 HTTPS，服务器 latest-app.apk 与本地签名调试包同哈希。
备份 /opt/ruanchuang/v2/backups/e3f066b-working-20261228T1738/ 含 pre.dump（已隔离恢复）、final.dump、旧版归档、配置及 rollback.sh。旧版已在隔离库启动验证，未在生产执行回滚。25 表计数一致，1 账号、108 日程、1 AI 配置；迁移均为 10。隔离 smoke-prod 17 项全过，外网严格 TLS、首页/日历/JS/CSS、health、匿名 401×5 通过。修正手机视图与新增日程测试定位和 smoke 时钟偏差，Web 904、构建预览 39 通过 / 3 桌面跳过，部署脚本 31 通过。未验证真机离线数据，学校上游 403 独立待解决。后续核对证书续期及提案状态与业务写入一致性。

### 本地后续，未部署
- 编辑草稿仅上传 previousDrafts 时由 Go 校验并重算冲突和精力，不再请求模型；日程查询工具限制发送字段。双端单条确认对未同意的重叠沿用严格写入检查，Android 相关 140 项通过。
- 提案回执核对资源归属、幂等键、版本变化及撤销结果；隔离 PostgreSQL 下 aiassistant、aicapture、cmd/api 三包 -race 通过。Web 冲突后收起预览、禁止重复确认并提供重新核对，助手与采集 158 项通过。需前后端配套发布，未修改生产。
提案返回模型端只含摘要与确认状态。模拟 API 的桌面/手机明暗 Playwright 4/4，覆盖 409 重新核对、预览移除及显式确认；截图 .appdata/qa/unified/assistant-conflict-{desktop,mobile}.png。最后两包定向竞态通过，临时库已停。

## 本地复盘与日历（未部署）
- 日程明细 503 可单独重试，恢复前禁导出。笔记按账号、时区与周期保存，旧笔记手动复制，未保存内容仅页内保留并随当前报告导出。模拟 API 桌面/手机 Playwright 2/2（含刷新、旧笔记、导出），截图 .appdata/qa/unified/review-retry-{desktop,mobile}.png。
- Web 日历与 Go 复盘按当地日期分别求起止，覆盖跳过及重复午夜。Web 定向 222/222、类型检查、隔离 PostgreSQL review -race 通过。下一步核对调整历史分页搜索及故障恢复。

## 调整历史与撤销恢复（本地）
- Go history 可选 from/to 同复盘 local_day 闭区间，最多 62 天，先过滤再游标分页，旧客户端不传仍可用。已同步 OpenAPI、Web 类型。搜索覆盖调整前后和方案，Esc 清空，导出包含本周期已加载明细，不随搜索过滤。手机行内详情，截图 .appdata/qa/unified/review-history-{desktop,mobile}.png。
- 撤销 409 刷新状态及中文提示，复盘抽屉跟随最新记录，切周期中止旧日程、历史请求。Web 292/292、类型检查、模拟 API Playwright 4/4、隔离 PG schedule/api 定向与 apiadapter 包 -race 通过。未部署。待验证大数据量查询计划与真实多端并发。

- 历史负载：新增 0011 周期索引，先分页键再取 JSON。隔离 PG16 10 万条合成数据，每组 15 次首屏服务方法中位耗时，旧周 12.57→0.54ms、旧月 10.43→1.40ms。RUN_HISTORY_LOAD=1 定向 RescueHistory -race 含 8 并发读通过。非线上延迟，未部署。
- 目标编辑与步骤勾选发送可选 expectedUpdatedAt，Go 行锁内比较，冲突 409。抽屉保留草稿，显式载入仅替换云端变动字段。旧客户端仍可无条件更新。Web 定向 68/68、类型检查、隔离 PG planning/apiadapter/api -race（两路并发保存）、模拟 409 桌面键盘与手机触控 2/2 通过，截图 .appdata/qa/unified/goal-version-{desktop,mobile}.png。需后端先发布，当前仅本地。下一步关注同字段冲突对照与微任务并发。
- Web 专注待确认片段与新建目标草稿按账号暂存 sessionStorage，恢复期限 24 小时，退出/换号清除。恢复只手动提交。专注原键重试，未覆盖运行中计时及已有目标编辑。Web 专注/状态 115 项、修改后定向 54 项（有重叠）、类型检查、隔离 PG focus 重放 -race 通过。桌面/手机模拟网络中断与 503 后刷新 4/4，截图 .appdata/qa/unified/{focus-retry,goal-draft}-{desktop,mobile}.png。下一步复现创建目标已落库但响应丢失后的重试去重，现仅提示先核对列表。未部署。

## 目标重试及专注刷新（仅本地）
- 0012 新增账号级目标创建回执，原键同内容返回现有目标，不重复广播，改内容或目标已删除返回 409。Web 新建保留原键与步骤 ID，修改后需显式选择新目标。先迁移及更新 Go 再发 Web。隔离 PG planning/api/apiadapter -race 通过，含 8 并发、跨账号、删除后重放及事件单发。Web 规划 69 项，手机新建保存按钮可见比例从 23% 提升到至少 99%。
- 同标签页 24h 内恢复运行/暂停，沿用原键和起点，过期按计划或倒计时截止点保留合格片段，仅手动重试。修复开场一分钟内自动重启暂停计时。Web 专注及状态 119 项、类型检查、模拟 API 桌面/手机 8/8。截图 .appdata/qa/unified/{focus-live,goal-draft}-{desktop,mobile}.png。未做真机或生产验收。后续可看存储不可用时的计时提示及多标签页独立操作。

## 手机日历与快录（本地）
- 日程编辑器跟随 VisualViewport，模拟 390×490 键盘可见区，保存、错误与备注输入均可见。新增同一抽屉内按内容复用幂等键，编辑保留原版本。快录按草稿单独重试未确认项。复用 Go 现有去重，未改生产。
- Web 68 项、类型检查、桌面/手机模拟 API 6/6、隔离 PG Go 日程并发/版本等 4 项 -race 通过。截图 .appdata/qa/unified/{calendar-new,calendar-edit,capture-retry}-mobile.png。未验证真机键盘及关闭后重开重试。

## 精力、心情、日历（仅本地）
- 预测失败时心情表单和记录独立可用，重试及本地午夜切日不丢输入。慢保存区分旧记录成功与当前未提交内容。日历原地重试预测，切日取消旧请求。Go 精力与复盘共用本地日界，历史样本及心情不含下一日零点。
- Web 精力 39、日历定向 14、类型检查、桌面/手机模拟 API 6/6、隔离 PG engine/review/biometrics 定向 -race 通过。截图 .appdata/qa/unified/{energy-recovery,calendar-energy}-{mobile,desktop}.png。未部署，未做真机、实际穿戴数据或生产性能验收。

### 首次进入与返回用户
- 游客新目标登录失败/取消保留输入，登录后仅交接当前内存草稿、需手动保存。拒绝残缺成功会话，支持原路重试。专注空日程改常用入口，修复目标抽屉关闭后返回又弹开。
- Web 定向 120+36，导航改动后复验 41，类型检查、模拟 API 桌面/手机 6/6（补直达关闭复验 2/2）、隔离 PG Go 鉴权定向 -race 通过。截图 .appdata/qa/unified/{guest-goal,empty-focus}-{desktop,mobile}.png。未部署、未验真机。下一步核查其他抽屉返回历史。

### 导入响应丢失
- 文件导入与粘贴 ICS 共用预览级请求快照。断网或缺确认后暂停，用户单独重试原行，成功后需另行确认其余条目。切账号、关闭、刷新不延续，重导先核对日历。
- Web 53 项、类型检查、桌面/390px 模拟断开 4/4。调整按钮间距与再断网断言后复验 34 项和 ICS 2/2。隔离 PostgreSQL Go TestPostgresScheduleCreateIdempotencyAcrossClients -race -ldflags=-linkmode=external 通过。截图 .appdata/qa/unified/import-paused-{file,ics}-{desktop,mobile}.png。模拟浏览器与真实库分层验证，未部署。

### 偏好恢复与大屏 Web
- Web 旧会话迟到保存不回写，账户与个人中心验证资料，畸形 200 保留输入可重试。时区大小写纠正，拒绝纯偏移；Go 拒绝空更新与 Local，保留注册省略时区的默认值。大屏显示分区导航，键盘跳转后 Tab 进入表单。
- Web 定向 106、1440/1920 模拟 API 键盘重试 2/2、隔离 PostgreSQL auth 注册/时区 -race 通过。截图 .appdata/qa/unified/settings-{1440,1920}.png。后续重点大屏与原生 Android，不单独做手机 Web。
- Android 复现退出后旧资料响应重建登录态，修复 profile 读写串行、代次与缓存校验。资料保存不夹带主题，迟到不覆盖输入，503 不再声称离线保存，时区错误就地提示。AuthOfflineBootstrapTest 9、V2VisualTest.settings* 4、assembleDebug、Web tsc 通过。apps/android/build/reports/v2-ui/screenshots/settings-zone-error.png 为 Compose 组件渲染。未部署/安装真机。下一步可查 Android 专注进程重建恢复。

### Android 专注与日程归属
- 未找到原生目标创建界面或写入口，仅有生成模型。专注保留已有暂停，显式确认才切换；按日程实际截止毫秒计时，恢复到期显示计时结束。重建后自由专注或已消失任务不再绑定无关日程，完成操作只在匹配任务写入或离线排队成功后复位，防重复提交。跨午夜按账号时区半开区间读取。
- Go 沿用既有版本契约，无需改接口。临时 PostgreSQL -race 验证过期完成不能重开已取消项、跨日移动版本与边界。截图 apps/android/build/reports/v2-ui/screenshots/focus-{paused-light,expired}.png。
- 本批 Android 定向 45 项、assembleDebug 通过。Compose/Robolectric 与离线队列模拟，未做真机杀进程、真实跨端同步或部署。下一步大屏 Web 日历与复盘信息层级。

### 大屏 Web 日历、目标与复盘
- 日历工具栏宽屏合行（实测 86px），超宽目标页居中，精力趋势与计划时间分配并排。1440/1920/2560 游客本机夹具验证视图切换、筛选和目标详情 Esc 焦点回归、复盘明细键盘打开，3/3、Vitest 10、tsc 通过。截图 .appdata/qa/unified/wide-{calendar,goals,review}-{宽度}-{before,after}.png，半分辨率。
- 本机前后图索引 .appdata/qa/unified/wide-compare.html（18 张）。
### Android 日程创建回执丢失
- 修前模拟已写入后断网再编辑导致两条，删除会遗失未确认操作。修后保留原 CREATE 键与载荷、确认远端 ID 后再按原始版本 PATCH，未确认先提示同步再删除。未发送的本地创建仍可合并或撤销。
- ScheduleOfflineSyncEngineTest 18/18 及 assembleDebug 通过，隔离 PostgreSQL TestPostgresOfflineEditAfterLostCreateReceipt -race 通过。Go 只补回归，服务契约未改。未实测设备、多端联机或强杀进程。未部署。
Android 编辑器底部保存与冲突确认失效、离线提示已验收（5 状态 + 3 渲染交互，assembleDebug）。Web 精力记录靠近表单，专注曲线可读性调整，1440/1920/2560 三宽通过，32 单测和类型检查通过。截图 .appdata/qa/unified/wide-*。

### 紧急插入预览与回退
- Web 三策略横排，新增与前后时段、影响时长、原因逐行对照。浏览器返回取消旧方案，保留本页输入。Android 新任务置顶，跨日、选择与底部提示，改条件或换日使旧预览失效，双击从 2 次请求降为 1 次，同方案重试沿用键。
- Go 隔离库复现并修复变更方案或撤销后重放旧键误报成功，返回 409。Web 13 单测、4 桌面 Playwright、类型检查，Android 6 状态及 2 明暗 Compose 切换、assembleDebug，Go 24 项 -race 通过。
- 证据 .appdata/qa/unified/urgent-{1440,1920,2560}-{before,after}.png、rescue-app-before.png，apps/android/build/reports/v2-ui/screenshots/rescue-{light,dark}.png。隔离数据，未部署、未安装、未联机跨端。下一步可核对断网后跨端撤销与本地刷新的一致性。

### 执行反馈、撤销与跨日复盘
- Web 修正全量快照误计变动数，提示与历史共用撤销确认，断网可重试，冲突保留新安排。复盘按真实执行日显示，详情按计划日与跨日原/新时段展示，未变项折叠。
- Android 应用后转历史，拦截账号切换与迟到结果，失败可重载，撤销确认防连点，成功后断网保留已撤销状态。Go 新增版本冲突回归，未改接口。
- Web 48 单测、类型检查，三宽撤销及复盘跨日/分页共 5 条浏览器场景。Android 7 状态 + 1 Compose 点击与 assembleDebug，隔离 PG 2 项 -race 通过。截图 .appdata/qa/unified/history-*.png、apps/android/build/reports/v2-ui/screenshots/rescue-history-retry.png。未部署、未安装、未做真实设备联机。后续关注通知跳转离开日历后撤销入口的生命周期。

### 精力、复盘与作息
- Android 精力恢复按账号/时区/本地日筛选，旧无归属缓存须联网重建。迟到响应、跨账号缓存、复盘周期错配加保护。失败重试与加载单独呈现。未见原生独立心情编辑入口。
- 作息时段越界经 Go 复现，Android 默认时段随工作窗收窄，草稿保留且区分提交中的新更改。Web 同步拦截无效 PUT。
- Android 定向 38 项（含 Compose 重试）及 assembleDebug，Web 9 单测、类型检查、1440/1920/2560 键盘纠错，Go 隔离 PG 5 项 -race。截图 apps/android/build/reports/v2-ui/screenshots/{energy-status-retry,rhythm-save-retry}.png 与 .appdata/qa/unified/rhythm-*.png。未联机实测健康设备、真机跨午夜、进程重建或跨端同步，未部署。下一步可核对健康同步权限撤回与待上传记录的反馈。

### 整体验收 24cdcae + 工作区
- .appdata/qa/gate-24cdcae/README.md 及 tested.json 留档。初始 139 条，最终 141 条。Web 930/930、类型与生产构建、桌面 6 场景通过。Go 隔离 PG 全包 -race，284 顶层通过，另补通过 10 万条 opt-in。
- Android 首轮唯一失败为菜单重复 setContent 且截图漏独立窗口，改真实 CalendarToolbar，12 组合验证。非今日精力请求异常与空态混淆已复现并修复，失败保留同日曲线，独立重试。最终 349/349（含 Compose 52），常规离线 assembleDebug 通过。
- 未部署、未安装真机，未联机跨设备验证。后续可核对后台跨午夜后日历自动切日与手选日期保留。

### 全量验收后的增量 · 搜索与清单
- Web 微任务按标题、#标签、优先级和时长统一筛选待办/完成/归档，清除后焦点回搜索。桌面 1440/1920/2560 通过（含视图切换、Esc 详情返回、503 重试），7 定向单测和类型检查通过。
- Android 无独立任务搜索，修复周/月/清单未加载完整时误报 0 项或暂无日程。8 状态 + 3 Compose 与调试构建通过。截图 .appdata/qa/unified/tasks-*-after.png、agenda-before.png 和 apps/android/build/reports/v2-ui/screenshots/agenda-load-failure.png。仅本地，接口未变，未部署、未装机。

### 任务完成与恢复
Web 已归档完成项恢复同时清除两个标志。PATCH 已确认后保留返回值，详情刷新失败可只重试 GET。Android 日历完成状态与待同步/团队并显，长按不再提供重复完成（原有保护）。Web tsc、定向 19 项、1440/1920/2560 模拟浏览器 3 项，Compose agendaCompletionStatus、隔离 PG TestPostgresPlanningHTTPCRUDIsolationAndAtomicBatch 均通过。Windows Go race 默认链接报 0xc0000139，-ldflags=-linkmode=external 通过。证据 .appdata/qa/unified/{transition-*,agenda-completion-*}。未部署，未验真机和跨设备并发，微任务 PATCH 暂无版本前置条件。

### 微任务版本保护
隔离 PG 复现两个旧版 PATCH 改名均成功。现复用 updatedAt，在用户行锁内校验可选 expectedUpdatedAt，过期 409、他人 404。Web 编辑、完成/恢复、归档/取消、批量完成均带版本。冲突保留输入，列出变化，合并后需明确确认，刷新失败只读重试。无迁移。未带版本的旧客户端仍可覆盖，DELETE 未改。Android 无原生微任务编辑入口。
Go -race -ldflags=-linkmode=external 两项隔离测试及契约测试通过。Web tsc、定向 19 项、模拟桌面 6 项通过（含二次冲突）。日志 .appdata/qa/gate-24cdcae/version*，截图 .appdata/qa/unified/version-*.png。未部署，后续发布需先升级服务端。

### Android 日程通知权限恢复
API 34 Robolectric 复现关闭 App 通知或提醒频道仍写 delivered，离线刷新未对账。现在检查权限、总开关、频道，notify 正常返回才记录；编辑器提示并引导系统设置，回前台刷新，网络错误保留错误状态并按账号缓存校准。19 离线同步 + 3 接收器 + 3 Compose 全过（含上海 00:05 提前至前日 23:55、旧广播失效、设置返回）。见 .appdata/qa/gate-24cdcae/reminder.log 及 apps/android/build/reports/v2-ui/screenshots/editor-reminder-blocked-light.png。未验真机投递，未改 Go 或部署。待区分“不提醒”与自动专注提前提示的现有回退语义。
已收尾「不提醒」：仅取消对应日程系统闹钟，专注页独立提示和默认值不变。Robolectric API 34 两项 silentSchedule* 通过，截图 .appdata/qa/unified/silent-preview.png，常规离线 assembleDebug 成功。见 gate-24cdcae/silent{,-apk}.log。未装机、未部署，按用户要求停止自动推进。
