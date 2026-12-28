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
