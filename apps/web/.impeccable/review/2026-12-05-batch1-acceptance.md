# Batch 1 验收记录

日期：2026-12-05（Asia/Shanghai）。分支：`refactor/v2-rebuild`，起始与结束 HEAD 均为 `11c5f1d3e6872ac2d938d318cd92ce0ed3e8373f`。本次未 commit / push。

## 完成范围

- 新增受保护的 `GET /api/v1/auth/sessions` 与 `DELETE /api/v1/auth/sessions/{familyId}`。六项会话审计字段由 Huma 生成契约；按用户隔离查询 / 吊销，与刷新共用用户锁，不输出原始令牌或摘要。空设备名刷新保留旧名称。
- 个人页接入近 7 天复盘、真实精力走势及每日计划点图；缺失日期不补值，计划分钟与实际专注明确区分。新增周报与脱敏账户 JSON 副本，完整遍历心境游标，包含归档微任务、近 62 个本地日期的取消日程。失败不下载部分文件，账户切换中止导出。
- 会话抽屉展示当前设备与远程会话，撤销需二次确认，成功后刷新。已签发 Access Token 仍可使用到自身过期；页面与指南均说明此限制。
- ICS 原文复用现有解析器，读取对应日期日程核对重复 / 重叠，逐项导入选中项，保留失败与未知结果，避免重交已成功项。自然文本保留草稿和微任务录入。
- 清理个人页、复盘、目标、接入、蓝牙及偏好中的指定死控件；保留 Batch 2 番茄钟与通知边界提示。更新云端 / 本地隐私说明。
- 游客新增本地会话示例，两种导出标记 `demo: true`；新增写操作统一由本地只读边界拒绝，无真实 fetch / WebSocket。
- 更新 `docs/app-integration-guide.md`：会话契约、刷新 / 撤销语义、心境分页与导出范围。未修改 Android、SQL 迁移或部署文件。

## 最终实际门禁

Go 使用仓库本地 Go 工具链、隔离 PostgreSQL **16.16**（端口 54742，数据库 `shixu_batch1_test`）。进程内设置 `TEST_DATABASE_URL`，以及本机 TDM-GCC 兼容所需 `CGO_LDFLAGS=-lsynchronization`；未修改项目或系统工具链配置。

| 工作目录 | 实跑命令 | 退出码 / 结果 |
| --- | --- | --- |
| `services/server` | `go vet ./...` | 0 |
| `services/server` | `go test -count=1 ./...` | 0；全部包通过 |
| `services/server` | `go test -race -count=1 ./...` | 0；全部包通过 |
| `services/server` | `go run ./cmd/export-openapi -out ../../contracts/openapi.json` | 0；二次导出哈希相同 |
| `apps/web` | `npm run gen:api` | 0；二次生成哈希相同 |
| `apps/web` | `npm run typecheck` | 0 |
| `apps/web` | `npm run build` | 0；最大 JS 分块 **223.63 kB**，无 >500 kB 警告 |
| `apps/web` | `npm test` | 0；**50 文件、524 测试通过** |
| 仓库根目录 | `node "C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs" --json "G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src"` | 0；`[]` |
| `apps/web` | `npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts --workers=2` | 0；**37 通过、1 按原规则跳过** |
| `apps/web` | `node .impeccable/review/visual-qa.mjs` | 0；**92 状态**，overflow / pageErrors / authRequests 均为空，6 个字体字重加载成功 |
| 仓库根目录 | `git diff --check` | 0 |

Playwright 使用 `vite preview` 的 `http://127.0.0.1:4173` 与本机 Chromium 1187。唯一跳过项是桌面项目不适用的底部抽屉手势；移动项目同一测试已通过。账户切换、快速导航、动画中断、游客审计 / 两种下载 / ICS 只读导入，以及 360px / 390px 浅深色触达检查均通过。

契约 SHA-256：`F256A45532EE6F4FF3E000846B743F90D4E87F9BACBC7DB0D9D2A1CFFEB4B85D`。

Web 类型 SHA-256：`906E1C634B7F27B9BD6B953E05C103A2F5BBE4355A89E8AD4C5983C5D5944943`。

## 回归与视觉复核

覆盖真实 PostgreSQL 的未登录 / 跨用户隔离、当前 Cookie 标记、多端会话、远程吊销后的刷新 401、刷新与吊销并发、刷新设备名保留，以及 501 条相同时间心境记录的完整分页。Web 覆盖缺失能量日期不连线、仅有日程的计划点图、DST 范围、脱敏、分页失败不产出副本、切换账户后中止、会话二次确认与 ICS 部分成功 / 未确认保护。

首轮浏览器暴露的空复盘测试响应和弹窗背景标题定位已同步到真实契约 / 弹窗关闭时机，未删减原断言；实际发现的 34px 会话撤销按钮已改为标准尺寸。最终完整浏览器轮次通过。

视觉完成初次与一次确认检查；确认轮把 ICS 预览滚到结果区域，能同时核对标题、时间、重叠警示及确认按钮。已目检 `profile`、`review`、`goals`、`integrations`、`bluetooth` 的桌面 / 手机、浅色 / 深色截图，并检查新增会话与 ICS 抽屉。未见横向溢出、文字遮挡或控件越界。

保留 **36 个本批相关截图状态**及 `visual-qa-report.json`；其他自动生成但与本批无关的已跟踪截图恢复到任务前版本。完整 92 状态报告另存临时 QA 目录。本地原有 12 个已修改 / 未跟踪文件逐一 SHA-256 核对相同，包含 Playwright 配置、toast、团队排会、部署文档与脚本。
