# 日程提前提示与到点自动专注交付记录

2026-12-11，本地实现与验证完成，未进行发布。

## 数据库与契约

- 新迁移 services/server/migrations/0009_focus_auto_start_preferences.sql 提供 Up/Down。
- auto_start_scheduled_focus：BOOLEAN NOT NULL DEFAULT TRUE。
- focus_lead_notice_minutes：INTEGER NOT NULL DEFAULT 5，数据库/服务/Huma 均限制 1..30。
- GET/PUT /api/v1/auth/preferences 增加 autoStartScheduledFocus / focusLeadNoticeMinutes；完整替换与 IS DISTINCT FROM 更新包含新字段。
- 已执行 Go OpenAPI 导出、npm run gen:api、apps/android/scripts/gen-api.ps1，重新导出契约逐字节一致。Android 仅保留本需求的两份生成模型变化，未引入本需求以外的 retention 生成文件。

## 实现与状态机

Web 使用 FocusAutoStartHost：AppShell 与独立 FocusPage 共享上下文和 occurrence 记录，自动/手动开始在发起请求前同步认领。Android 使用 Activity 作用域 FocusViewModel + ScheduledFocusAutoStart；设置和首页共用 FocusPreferencesRepository，通过生成 FocusApi 完整读取/保存云端偏好。Android planning.updated/preferences 按 userId 与 socket generation 验证后刷新偏好，偏好加载/变更会重新对账闹钟。

Occurrence 按 ownerId:sessionEpoch:itemId:startAt 标识，状态为 prompted / starting / auto_started / skipped / failed。已开始或跳过的本次 occurrence 不会被 tick 拉起；改期产生新 occurrence；失败只能手动重试。账号/登录批次切换清空记录，异步响应复核身份，Android 同步失效旧闹钟注册，接收器校验当前有效批次。

仅当前用户 planned/in_progress、有效且未过期的日程参与自动专注；recovery 排除，meeting 纳入且可跳过。正数 reminderMinutes 优先，否则回退至默认 5 分钟的偏好。关闭自动开始仍显示提前提示。Web 对 notice/start/end 精确唤醒并监听 focus/visibilitychange；Android 注入 clock，对账间隔不超过最近边界。

跨过开始时刻或到达 60 秒宽限期内自动启动；刚进入且迟到超过 60 秒时询问。其他专注、自定义专注或休息运行中保持原计时，必须明确切换或跳过。Web 切换保留原始测量片段。Web PATCH 携带 X-Expected-Updated-At，避免旧快照推进另一端改期后的日程；Android 复用带版本检查的离线优先仓库。

计时起点为实际启动瞬间，自动目标为 max(60, floor((endAt-now)/1000))，不补记迟到时长。Web 在其他页面启动的倒计时同样保留完成提示音与通知，并与 FocusPage 的完成反馈避免重复；游客仅本地计时，无写接口。系统桌面提醒仍需要用户授权；预提示与原日程通知共用去重 occurrence。

Android 通知点击进入 focus 并按当前账户定位 itemId，已有运行计时不被覆盖；recovery 自身显式配置的普通提醒保留。系统终止应用进程时不承诺后台自动计时，重新打开按晚到确认规则处理。

2026-12-12 提交前审查补充：Android 只有当前身份的云端偏好已成功读取后才允许到点自动开始；延迟或失败的首次查询期间仍可显示提示并手动开始，避免默认开启覆盖用户此前关闭的选择。新增真实 ViewModel 延迟响应和网络失败两项回归，先验证原实现会错误启动，再修正加载门禁。已加载的当前账户偏好在断网后仍可沿用。

本次提交前重新验证（包含 Android V2 UI 的合并工作区）：Go vet、445 项 race 测试（107 项 PostgreSQL，零测试跳过）、OpenAPI 导出比对；Web typecheck、build、80 文件共 829 项单元测试、接口类型比对、31 项部署脚本测试；Android testDebugUnitTest/lintDebug/assembleDebug，39 suites 共 194 项测试，零失败/错误/跳过，Lint 0 errors / 17 warnings，均通过。Web 与云端相同的浏览器测试组 39 项通过、3 项按原有设备条件跳过。本轮原始日志为 ignored `.appdata/qa/submit-20261212-*`；不包含真机完整视觉验收或生产部署。

首次分支云端检查发现游客单测把当地 09:00 写死为北京时间对应的 UTC 时刻，与游客实际使用浏览器时区的规则不一致；设置 `TZ=UTC` 可在本地稳定复现。测试改为根据明确的游客时区构造开始时刻，并覆盖 UTC、Asia/Shanghai、America/New_York，继续断言真实计时起点与零网络请求，未改动运行时代码或放宽断言。

## 实际执行结果

| 端 | 命令 | 结果 |
| --- | --- | --- |
| Go | go vet ./... | exit 0 |
| Go | go test -race -json ./... | exit 0；445 项含子用例通过，107 项 PostgreSQL 测试通过，零测试跳过 |
| Web | npm run typecheck | exit 0 |
| Web | npm run build | exit 0 |
| Web | npm test | exit 0；80 个文件、829 项测试通过 |
| Android | gradlew.bat testDebugUnitTest lintDebug --console=plain --offline | exit 0；38 suites、188 项测试，0 failures/errors/skipped；Lint 0 errors / 17 warnings |

Go 使用仓库便携工具链及真实 PostgreSQL 16，TEST_DATABASE_URL 指向本机 54743 的 shixu_batch2_test，每个测试隔离随机 schema。Windows race 首次遇到 0xc0000139 后，按仓库现有说明设置 GCC 路径及 GOFLAGS=-ldflags=-linkmode=external，重跑全量通过；没有跳过或放宽断言。Android 使用 JDK21 与现有 SDK，offline 仅表示 Gradle 复用已安装依赖，不跳过测试或 Lint。

Web 新增 19 项自动专注专项测试；Android 新增 8 项纯状态机、3 项真实 ViewModel 集成与 1 项实时偏好事件测试。真实 ViewModel 测试验证离线状态入队、实际时钟起点、剩余倒计时、暂停不重拉起、冲突保护、云端保存和注销清理。旧测试仅同步新增契约字段及已改变的零提醒回退语义；保留既有计时、保存和账户隔离断言。

浏览器使用明确标记的测试数据检查 1440px / 390px，两种宽度均无横向溢出和页面脚本错误。截图与量测：.appdata/qa/focus-prompt-1440.png、focus-prompt-390.png、focus-visual-result.json。定向代码审查提出的 4 项问题全部修复，复查无剩余 P1/P2。git diff --check 通过；project_plan.docx 与 HEAD 的对象哈希一致。

原始证据位于 ignored .appdata/qa/：focus-go-vet.log、focus-go-race.jsonl、focus-web-typecheck.log、focus-web-build.log、focus-web-test.log、focus-android-final.log；最终汇总 focus-verification.json。

本次启动的 5178 预览与 54743 QA PostgreSQL 已关闭，原始数据库目录与验收证据保留。

## 修改文件清单

- apps/android/app/src/main/kotlin/app/shixu/app/MainActivity.kt
- apps/android/app/src/main/kotlin/app/shixu/core/data/AuthRepository.kt
- apps/android/app/src/main/kotlin/app/shixu/core/data/FocusPreferencesRepository.kt
- apps/android/app/src/main/kotlin/app/shixu/core/data/RealtimeSyncCoordinator.kt
- apps/android/app/src/main/kotlin/app/shixu/core/network/ShixuWebSocketManager.kt
- apps/android/app/src/main/kotlin/app/shixu/core/network/WsEvent.kt
- apps/android/app/src/main/kotlin/app/shixu/core/network/di/NetworkModule.kt
- apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/UpdateUserPreferencesRequest.kt
- apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/UserPreferencesDTO.kt
- apps/android/app/src/main/kotlin/app/shixu/core/notifications/ScheduleAlarmScheduler.kt
- apps/android/app/src/main/kotlin/app/shixu/core/notifications/ScheduleReminderReceiver.kt
- apps/android/app/src/main/kotlin/app/shixu/core/notifications/ShixuNotificationHelper.kt
- apps/android/app/src/main/kotlin/app/shixu/feature/focus/FocusAutoStartPrompt.kt
- apps/android/app/src/main/kotlin/app/shixu/feature/focus/FocusScreen.kt
- apps/android/app/src/main/kotlin/app/shixu/feature/focus/FocusViewModel.kt
- apps/android/app/src/main/kotlin/app/shixu/feature/focus/ScheduledFocusAutoStart.kt
- apps/android/app/src/main/kotlin/app/shixu/feature/settings/SettingsScreen.kt
- apps/android/app/src/main/kotlin/app/shixu/feature/settings/SettingsViewModel.kt
- apps/android/app/src/test/kotlin/app/shixu/core/network/WsFocusPreferencesEventTest.kt
- apps/android/app/src/test/kotlin/app/shixu/feature/focus/FocusViewModelAutoStartTest.kt
- apps/android/app/src/test/kotlin/app/shixu/feature/focus/FocusViewModelIntegrationTest.kt
- apps/web/src/api/schema.d.ts
- apps/web/src/components/shell/workbench-shell.tsx
- apps/web/src/features/auth/guest-preview-data.ts
- apps/web/src/features/focus/focus-auto-start.css
- apps/web/src/features/focus/focus-auto-start.test.tsx
- apps/web/src/features/focus/focus-auto-start.tsx
- apps/web/src/features/focus/focus-calendar.test.tsx
- apps/web/src/features/focus/focus-cloud.test.tsx
- apps/web/src/features/focus/focus-page.tsx
- apps/web/src/features/focus/focus-session.ts
- apps/web/src/features/focus/focus-timer.tsx
- apps/web/src/features/focus/focus-timing.ts
- apps/web/src/features/settings/focus-preferences-editor.tsx
- apps/web/src/features/settings/preferences-drawer.tsx
- apps/web/src/features/settings/use-browser-notifications.test.tsx
- apps/web/src/features/settings/use-browser-notifications.ts
- apps/web/src/features/settings/user-preferences.test.tsx
- apps/web/src/features/settings/user-preferences.ts
- apps/web/src/guest-preview-app.test.tsx
- contracts/openapi.json
- docs/01-domain-and-database.md
- docs/04-api-and-realtime-contracts.md
- docs/05-client-web-and-android.md
- docs/07-security-testing-and-delivery.md
- docs/plans/2026-12-11-focus-auto-start-delivery.md
- docs/plans/2026-12-11-focus-auto-start.md
- services/server/cmd/api/focus_preferences_test.go
- services/server/cmd/api/integration_test.go
- services/server/cmd/api/planning_websocket_test.go
- services/server/internal/api/focus.go
- services/server/internal/apiadapter/focus.go
- services/server/internal/focus/service.go
- services/server/internal/focus/service_test.go
- services/server/migrations/0009_focus_auto_start_preferences.sql
