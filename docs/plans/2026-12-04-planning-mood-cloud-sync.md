# 方向 3：个人规划与主观心境云端同步验收

日期：2026-12-04（Asia/Shanghai）。工作分支 `refactor/v2-rebuild`，基准与收尾 HEAD 均为 `f4df4c3`。本次未执行 `git commit` / `git push`，未修改 `apps/android/`，未部署服务或迁移现有开发库。

## 已交付

- 新增 `0004_personal_planning_and_mood.sql`：`goals`、`microtasks`、`mood_entries`，用户外键、内容约束、索引、更新时间触发器与可执行的 Goose Down。测试迁移器自动按文件顺序应用全部四份迁移；Down / 再 Up 在隔离测试 schema 验证。
- 新增 Go `internal/planning` 与 API adapter，运行时装配到现有认证路由。全部资源查询、更新、删除按 SQL `user_id` 隔离，关联目标也校验归属。删除目标保留微任务并置空关联。
- 导出 `contracts/openapi.json` 并生成 Web `schema.d.ts`，包括 `Priority`、`CognitiveLoad`、`Emotion`、`MoodEntryKind`、可空字段与批次限制。
- 微任务、目标、专注摘要、专注页快速体感、心境打卡与呼吸完成记录切换到云端。支持完成 / 恢复 / 归档 / 编辑、确认删除、批量微任务与里程碑勾选；保留日历跳转、草稿和未接入自动算法的真实说明。
- 新查询按账户与会话 epoch 隔离，写入前后复核身份，前台重新读取。离线写入拒绝；失败或异常响应保留输入，不伪造成功。
- 旧本机数据仅在用户点击并确认后导入，保留目标关联映射与确认进度。部分失败保留原数据；结果未知或异常 2xx 保留 pending 防止盲目重复上传；成功前验证完整 DTO、账户归属、编号与批次数量。
- 游客三组接口返回带演示标识的本地固定样本，所有写操作统一返回 `403 GUEST_PREVIEW_READONLY`，零真实 fetch / WS。
- 修复浅 / 深色 select 箭头平铺：共享深色规则补齐不重复 / 右侧 12px 居中，微任务、诊断、表单、日历抽屉、团队与设置局部背景改用 `background-color`。诊断残留 SQLite 文案改为数据库内部延迟，并更新保存范围说明。
- 更新独立 App 联调指南第 8 节、服务端 README、领域 / API / 客户端 / 设计 / 安全文档及 Web DESIGN.md。

## 新接口

全部路径前缀为 `/api/v1`，均需 Bearer；列表返回 `{items: [...]}`。

| 方法与路径 | operationId | 成功状态 |
| --- | --- | --- |
| `GET /goals` | `listGoals` | 200 |
| `POST /goals` | `createGoal` | 201 |
| `PATCH /goals/{id}` | `updateGoal` | 200 |
| `DELETE /goals/{id}` | `deleteGoal` | 204 |
| `GET /microtasks` | `listMicrotasks` | 200；默认包含归档 |
| `POST /microtasks` | `createMicrotask` | 201 |
| `POST /microtasks/batch` | `createMicrotasksBatch` | 201；1–100 条单事务 |
| `PATCH /microtasks/{id}` | `updateMicrotask` | 200 |
| `DELETE /microtasks/{id}` | `deleteMicrotask` | 204 |
| `GET /mood/entries` | `listMoodEntries` | 200；from / to 含两端，limit 默认100、最大500 |
| `POST /mood/entries` | `createMoodEntry` | 201 |
| `DELETE /mood/entries/{id}` | `deleteMoodEntry` | 204 |

心境独立云端保存，不写入生理样本、精力快照或调度算法输入。目标自动拆解与微任务自动排期继续保持未接入说明。

## 实跑门禁与证据

Go 工作目录为 `services/server`，工具来自仓库 `.appdata/toolchains/go/bin`，实际版本 `go1.27.4 windows/amd64`。PostgreSQL 实际版本为 **16.16**；`TEST_DATABASE_URL` 指向 `postgres://shixu@127.0.0.1:55432/shixu_v2_test?sslmode=disable`，每个集成测试只创建 / 删除随机测试 schema。

| 命令 | 退出码 | 最终结果 / 本机日志 |
| --- | --- | --- |
| `go vet ./...` | 0 | `.appdata/qa/planning-go-vet.log` |
| `go test -count=1 ./...` | 0 | 13 个有测试的包全部通过；`.appdata/qa/planning-go-test.log` |
| `go test -race -count=1 ./...` | 0 | 真实 PG 集成与竞态检查通过；`.appdata/qa/planning-go-race.log` |
| `go run ./cmd/export-openapi -out ../../contracts/openapi.json` | 0 | 重复导出 SHA-256 完全一致 |
| `npm run gen:api` | 0 | 重复生成 SHA-256 完全一致 |
| `npm run typecheck` | 0 | `.appdata/qa/planning-typecheck.log` |
| `npm run build` | 0 | 最大 JS 分包 **223.63 kB**；无 >500 kB 警告；`.appdata/qa/planning-build.log` |
| `npm test` | 0 | **47 文件 / 480 用例通过**；基线45 / 393，增加2文件 / 87用例；`.appdata/qa/planning-web-test.log` |
| Impeccable 全 src 检测（下方完整命令） | 0 | 输出 **`[]`**；`.appdata/qa/planning-design-detect.json` |
| Playwright 指定三个文件（下方完整命令） | 0 | **37 passed / 1 skipped / 0 failed**；`.appdata/qa/planning-playwright.log` |
| `node .impeccable/review/visual-qa.mjs` | 0 | **84 captures / 0 overflow / 0 pageErrors**，6字体均加载；`.appdata/qa/planning-visual-qa.log` |
| `git diff --check` | 0 | 无空白错误；`.appdata/qa/planning-diff-check.log` |

竞态检查使用以下 Windows 环境，未增加跳过或修改断言：

```powershell
$env:CGO_ENABLED = '1'
$env:CC = 'G:\study\c.C++\Dev_C_v6.3\Dev-Cpp\TDM-GCC-64\bin\gcc.exe'
$env:Path = (Split-Path $env:CC) + ';' + $env:Path
$env:CGO_LDFLAGS = '-lsynchronization'
go test -race -count=1 ./...
```

Go 回归包含45个 HTTP 操作成功路径与41个受保护操作的未登录拒绝；新接口真实 CRUD、跨账号读取 / 更新 / 删除拒绝、关联他人目标拒绝、目标删除置空、批量事务全成 / 回滚、101条批次拒绝、非法枚举 / 空标题 / 超长文本 422 RFC 9457、心境写入前后精力分数不变及迁移约束 / 回退。

Web 工作目录为 `apps/web`。浏览器运行于 **Vite preview 构建版**，使用用户指定的本机 Chromium：

```powershell
node node_modules/vite/bin/vite.js preview --host 127.0.0.1 --port 4173 --strictPort
$env:E2E_BASE_URL = 'http://127.0.0.1:4173'
$env:PLAYWRIGHT_CHROMIUM_EXECUTABLE = 'C:\Users\33827\AppData\Local\ms-playwright\chromium-1187\chrome-win\chrome.exe'
npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts --workers=2
node .impeccable/review/visual-qa.mjs
node "C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs" --json "G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src"
```

唯一 skipped 是原有仅移动端适用的抽屉手势用例在桌面项目中的既定跳过；移动端该用例已通过，本次未增加 skip。Playwright 包含390px / 360px、浅 / 深色、游客零 fetch / WS 与新三域写入拒绝。截图使用只读固定 fixture，不代表生产数据。

人工目检了复盘、诊断、微任务的深色下拉框，以及微任务 / 目标 / 心境页的桌面与390px浅 / 深色布局；未出现箭头平铺或新增布局错位。脚本额外对 **56 个可见 select** 严格检查不重复、右侧12px / 垂直居中与箭头图像，保留原有触控、动效和溢出断言。截图等待目标 / 微任务行入场动画完成。

| 页面 | 桌面浅色 | 桌面深色 | 390px浅色 | 390px深色 |
| --- | --- | --- | --- | --- |
| 微任务 | [查看](../../apps/web/.impeccable/review/desktop-microtasks.png) | [查看](../../apps/web/.impeccable/review/desktop-dark-microtasks.png) | [查看](../../apps/web/.impeccable/review/mobile-microtasks.png) | [查看](../../apps/web/.impeccable/review/mobile-dark-microtasks.png) |
| 目标 | [查看](../../apps/web/.impeccable/review/desktop-goals.png) | [查看](../../apps/web/.impeccable/review/desktop-dark-goals.png) | [查看](../../apps/web/.impeccable/review/mobile-goals.png) | [查看](../../apps/web/.impeccable/review/mobile-dark-goals.png) |
| 心境与精力 | [查看](../../apps/web/.impeccable/review/desktop-energy.png) | [查看](../../apps/web/.impeccable/review/desktop-dark-energy.png) | [查看](../../apps/web/.impeccable/review/mobile-energy.png) | [查看](../../apps/web/.impeccable/review/mobile-dark-energy.png) |

[完整截图指标](../../apps/web/.impeccable/review/visual-qa-report.json)；[深色复盘](../../apps/web/.impeccable/review/desktop-dark-review.png)；[深色诊断](../../apps/web/.impeccable/review/desktop-dark-diagnostics.png)。

重复生成后的 SHA-256：

```text
contracts/openapi.json
06941BFDCB9D952EE2FECFBC19E6BA8139F061F49E1E2484EB32F4141B353FD1
apps/web/src/api/schema.d.ts
811E5A142FD106555641119142906417E48D68E398EC0DF5895E281D387EE3E8
```

## 启用边界

已有开发 / 部署数据库启用新版前，仍需按服务端 README 用迁移工具应用 `0004`；本次只在隔离测试库实跑，没有对现有开发库执行迁移。新资源没有新增 WebSocket 推送事件，客户端回到前台重新拉取。普通 POST 没有通用幂等保证；导入结果未知时暂停并保留原数据和确认进度，需先核对云端，不能盲重试。旧目标 / 微任务创建与完成时间由服务端重新维护，心境导入保留原 recordedAt。

没有更改测试跳过规则、屏蔽检测器或提高 Vite 分包阈值。没有修改 Android，也没有提交或推送。
