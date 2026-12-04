# 方向 A 验收记录 · 2026-12-04

分支：`refactor/v2-rebuild`；开始及结束 HEAD 均为 `f31c238`。未执行 commit / push。

## 本次交付

- Go 新增受保护的 `GET /api/v1/review/summary`（`getReviewSummary`），从已有表只读聚合日程、每日最新精力快照、全部周期救援与穿戴同步。日期闭区间最多 62 个自然日，按用户时区处理 DST；缺失数据保持 null / 空数组。
- OpenAPI 与 Web 类型已重新生成并验证可重复生成；批次上报的 Huma 限额已修正为 2 MiB。
- Web 周/月切换和翻页使用真实聚合，趋势不填补缺失日期，JSON 报告包含 reviewSummary；日程、救援、团队会议、穿戴事件及节律设置更新会失效相关缓存。
- 精力和诊断页共享独立 App 同步摘要，并读取已有网页 WS 的真实连接状态。真实穿戴、回放测试与网页连接三者分别标注。
- 游客新增本地 summary 响应与只读回归；同步来源始终为 none，演示点均为 replay_demo，无真实 fetch / WebSocket 请求。
- `docs/app-integration-guide.md` 以实际代码及契约说明认证、上报、日程兼容、复盘、RFC 9457、7 类 WS 事件和 curl 冒烟步骤。

## Go 与 PostgreSQL

工作目录：`G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\services\server`。

```powershell
$env:TEST_DATABASE_URL='postgres://postgres@127.0.0.1:54741/shixu_review_test?sslmode=disable'
$env:CGO_LDFLAGS='-lsynchronization'
& '../../.appdata/toolchains/go/bin/go.exe' vet ./...
& '../../.appdata/toolchains/go/bin/go.exe' test -count=1 ./...
& '../../.appdata/toolchains/go/bin/go.exe' test -race ./...
```

三个命令最终退出码均为 **0**。使用仓库 PostgreSQL 16 工具链启动隔离数据库，实际执行各包 PostgreSQL 集成测试；并非仅跳过数据库测试的单元测试运行。

覆盖用户隔离、空周期 null、每日最新快照、缺失日期不补分、12 条救援全量统计、62/63 自然日、春/秋 DST、时区回退、真实穿戴与回放隔离、确定性来源并列排序、401 / 422，以及大于 1 MiB 的真实批量上报与超过 2 MiB 的 413。

竞态首跑退出码为 1：本机 TDM-GCC 9.2 将 WakeByAddressSingle / WakeByAddressAll / WaitOnAddress 链接到了不导出这些入口的 kernel32.dll，测试程序以 0xc0000139 无法启动。设置本次进程的 `CGO_LDFLAGS=-lsynchronization` 后，最小测试与完整竞态测试均通过。没有修改项目或系统的永久工具链配置。

隔离数据库已停止。

## 契约重现

```powershell
# services/server
& '../../.appdata/toolchains/go/bin/go.exe' run ./cmd/export-openapi -out ../../contracts/openapi.json
# apps/web
npm run gen:api
```

两条命令退出码均为 **0**。再次导出/生成前后，`contracts/openapi.json` 与 `src/api/schema.d.ts` 的 SHA-256 分别保持不变。

## Web 门禁

工作目录：`G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web`。

| 命令 | 最终退出码 | 实测结果 |
| --- | --- | --- |
| `npm run typecheck` | 0 | 无类型错误 |
| `npm run build` | 0 | 最大 JS 分包 react 223.63 kB（gzip 69.40 kB）；无大于 500 kB 警告 |
| `npm test` | 0 | 45 个文件 / 393 个用例通过；原基线为 43 / 361 |

```powershell
node 'C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs' --json 'G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src'
```

退出码 **0**，输出严格为 `[]`。未屏蔽检测规则，未提高分包告警阈值。

## 构建版浏览器与视觉

预览服务器启动命令（验收结束后已停止）：

```powershell
npx vite preview --host 127.0.0.1 --port 4173 --strictPort
```

```powershell
$env:PLAYWRIGHT_CHROMIUM_EXECUTABLE='C:\Users\33827\AppData\Local\ms-playwright\chromium-1187\chrome-win\chrome.exe'
$env:E2E_BASE_URL='http://127.0.0.1:4173'
npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts --workers=2
node .impeccable/review/visual-qa.mjs
```

两条验收命令退出码均为 **0**。浏览器 **37 passed / 1 existing skipped**。覆盖浅深色、360/390px、游客周/月复盘零网络、账户切换时导航与滚动位置稳定。

视觉脚本重新捕获 **84 个状态**，overflow `[]`、pageErrors `[]`、signed-out authRequests `[]`，6 个字体字重均加载成功。已目检复盘、精力、诊断的桌面/390px 浅深色，并确认调整后的 360/390px 趋势刻度可读。保留 12 张受影响的主页面截图，恢复本次运行产生的其他截图差异。

本地浏览器验收使用明确标注的接口 fixture；没有将其描述为独立 App 真机或生产环境联调。指南的写库 curl 清单未在生产执行。

## 范围与既有改动

原有两个文件的 SHA-256 在任务前后完全一致：

- `apps/web/src/components/shell/workbench-shell.tsx`：`12BFF3E43385AD298140AADB97BCEFFB2D586313A1DBE5D7CCCF427F1C6C5EFD`
- `apps/web/e2e/motion.pw.ts`：`3D8518F74E1E1A3660F0F4AC6145F2A812C36CABD6572D7221445D7FC98E5E9A`

所有差异均位于许可目录；未修改 Android、数据库迁移/表结构、部署配置或归档 DOCX。最终 `git diff --check` 退出码 **0**。
