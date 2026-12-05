# 05 · Web 与 Android 双端应用架构规范

> **对应目录**：[apps/web](../apps/web/README.md)、[apps/android](../apps/android/README.md)
> **目标**：让 React Web 与 Kotlin Compose Android 在工程层级保持对等的严谨度——表现层各自发挥端优势，业务契约与状态流严格收口于后端 OpenAPI。

---

## Part A · Web 工作台架构 (`apps/web`)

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
│   └── auth-store.ts        # 当前用户会话与主题模式（Zustand，不存业务日程列表）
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
- **服务端状态全归 TanStack Query**：按结构化 Query Key 管理，禁止把后端数据复制到 Zustand（Zustand 仅保留内存态 `accessToken`、`user` 档案与主题状态；Web Refresh Token 交由 `HttpOnly` Cookie 自动托管，`openapi-fetch` 必须启用 `credentials: 'include'` 并实现单飞 `401 -> /auth/refresh` 队列）：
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

### 1. 模块组织（Clean Architecture + Jetpack Compose）

```text
apps/android/
├── app/                     # Application (Hilt), MainActivity, NavHost, 通知渠道初始化
├── core/
│   ├── network/             # Retrofit + OkHttp + Token Authenticator + OpenAPI 生成 DTO
│   ├── datastore/           # EncryptedSharedPreferences/DataStore（存令牌与 Health Connect ChangesToken）
│   ├── database/            # Room 离线缓冲库（仅缓存待补传的生理样本队列 + 今日只读日程快照）
│   ├── health/              # Health Connect SDK 封装、权限声明与增量拉取器
│   ├── ble/                 # BLE GATT 扫描与 0x180D 心率/RR 间期 RMSSD 计算管道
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
2. **BLE GATT 心率直连管理 (`BleHeartRateManager`)**：
   - 运行在独立协程作用域，维护清晰状态机：`Disconnected -> Scanning -> Connecting -> Streaming(hrBpm, latestRmssd)`。
   - 每 60 秒将去噪后的有效 RR 间期窗口计算为 `hrv_rmssd` 与平均 `heart_rate`，生成确定性 `externalId = ble:{deviceHash}:{metricType}:{recordedAtEpochSec}` 推入上传队列；蓝牙断开时自动进入指数重连或提示切换回 Health Connect。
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
| 精力 | 分数与来源、服务端节律曲线、Health Connect 和 BLE 诊断 | `GET /energy/today`、`POST /biometrics/samples/batch`、`POST /biometrics/replay-seed` |
| 周期复盘 | 精力页进入。周度、月度、自定义日期，查看计划完成、精力趋势、日程分类、救援与穿戴摘要 | `GET /review/summary?from=…&to=…`。使用账号时区与服务端统计口径。 |
| 团队 | 工作区切换、授权后的成员状态、排会与回执 | `/workspaces/*` 成员、可用性、排会及回执接口，详见[团队契约](04-api-and-realtime-contracts.md) |
| 我的 | 修改名称与时区、选择主题、工作节律与团队共享设置 | `GET /auth/me`、`PATCH /auth/me`、`GET /energy/profile`、`PUT /energy/profile`、`PATCH /workspaces/{id}/me` |
| 连接诊断 | 登录页与「我的」检查服务；「我的」显示实时通道状态与本机穿戴待上传队列 | `GET /health`、`POST /biometrics/samples/batch` |

Android 调用当前 OpenAPI 声明的 33 个 REST 操作。登录后的自动续签与实时通道由拦截器及连接管线处理，分别调用 `POST /auth/refresh` 与 `POST /auth/ws-ticket`，实时事件走 `GET /api/v1/ws`。退出账户调用 `POST /auth/logout`，离线采集补传由 WorkManager 及手动入口共用同一队列。

复盘仅在当前页面处于前台时接收刷新信号。切换账号、时区或日期范围时重新查询，相同范围刷新失败时保留该范围的最近结果并明确提示。图表保留无精力快照的断点，选择日期后显示相应来源。

Android 日历根据活动视图计算账户时区的半开区间 `[from, to)`。周以周一为起点，月视图包含两端补齐的日期，甘特图可在当地自然日与整周之间切换。时间地图和甘特图使用实际经过时间裁剪跨日事件，并处理夏令时日期。周时间地图支持横向滑动，精力色带对应所选日期。月网格与周时间地图下方提供所选日期日程清单，所有视图复用同一详情及编辑面板。

浏览结果按账号、时区和查询范围保留在当前页面状态。日历在前台显示时，日程／会议变更与 WebSocket 重连触发当前范围重查。今日精力、Room 滚动快照与本地提醒使用独立的同步窗口。断网后显示缓存并提示范围可能不完整。Room v2 的可空 `presentationJson` 保存日程显示属性，已有日程与待上传生理样本经 `1 → 2` 迁移保留。日历可编辑 Web 的属性标签，已有关联目标以服务端返回的名称展示。

Android 导入支持 XLSX、CSV、TSV、分隔文本、ICS 和 JSON，每个文件最多 5 MiB，每次最多 2000 条。表格填写 `日程名称,日期,开始时间,结束时间,属性标签,备注` 或对应英文字段，结束时间也可用 `时长` 代替。XLSX 自动选取首张含有效日程的可见工作表，可切换工作表并重新核对预览。日期和时间支持 Excel 数值单元格。JSON 可使用日程数组，或含 `events`／`schedules`／`items`／`data` 数组的对象。ICS 的重复事件需先在来源日历展开。无时区的本地时间使用账户时区，时钟切换造成的歧义需在文件中显式给出偏移。文件内容在设备上解析，用户确认后才提交所选条目的表单字段。

导入前按标题、开始和结束时刻比对文件内和服务端的重复项。保存继续遵循现有日程冲突规则。写入途中遇到连接中断或 5xx 时暂停，将该条标记为待核对并保留已成功条目的反馈。重新选择文件时会重新核对服务端已存在的日程。

## 4. 双端能力边界对照（严禁越界）

| 能力项 | React Web | Android Compose | 共同唯一后端 (Go) |
| --- | --- | --- | --- |
| 穿戴硬件读取 (Health Connect / BLE) | 不支持（明确显示“由 Android 端采集同步”，可看结果与触发测试回放） | **主力采集与上报** | 存储清洗与基线计算 |
| 团队大屏排会时间轴矩阵 | **主力操作台**（多成员并排甘特/时间轴对比） | 简化版会议邀请、确认与移动发起 | 协同求解与冲突加锁 |
| 精力曲线与日程重排算法 | 仅渲染服务端方案与发送确认 | 仅渲染服务端方案与发送确认 | **100% 算法归属** |
| 离线能力 | 断网展示只读提示，禁止假装保存成功 | Room 缓存待传生理样本与今日只读视图 | 事务幂等兜底 |
