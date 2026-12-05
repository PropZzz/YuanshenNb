# planning.updated 与 Web 契约门禁验收记录

验收日期：2026-12-05。仓库为 `G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main`，分支 `refactor/v2-rebuild`，起始及验收时 HEAD 均为 `ce8b235`。以下记录本地实际执行结果；未执行 `git commit` / `git push`，未触发 GitHub 云端运行。

## 实现范围

- Go 契约新增第 8 类 `planning.updated`、`WsPlanningUpdatedPayload`、`PlanningUpdateScope`（`goals / microtasks / mood`）与 `PlanningUpdateAction`（`created / updated / deleted / batch_created`）。`userId` 与数组项均导出 UUID 格式；OpenAPI 与 Web 类型均通过现有生成命令更新。
- Planning adapter 注入运行时共用的 Hub。目标三种写操作、微任务四种写操作（含 batch）、心境两种写操作成功后只向 `[]uuid.UUID{auth.UserID(ctx)}` 发一次事件。批量事件包含全部新 ID；读取、校验失败、越权、数据库失败与事务提交失败均不发送。
- Web 使用生成的 payload 类型，复核当前连接仍属于当前账号及 `payload.userId`。`goals` 失效目标与微任务根缓存，`microtasks`、`mood` 仅失效各自根缓存；规划事件保持静默。游客、未登录与锁屏预览仍不申请 ticket / 建立 WS。
- 新增 `.github/workflows/v2-web.yml`：V2 PR / push / 手动触发，Ubuntu 24.04、Node 22、20 分钟超时、只读权限、按 PR / 分支取消旧运行。依次执行依赖安装、临时生成 schema 比对、typecheck、带 500 kB 告警拦截的构建、全量 Vitest、Chromium 构建版 Playwright。预览先等待 HTTP 就绪，trap 清理整个预览进程组。证据始终上传并保留 7 天，显式允许隐藏目录中的浏览器失败证据。
- 同步 `docs/04-api-and-realtime-contracts.md`、`05-client-web-and-android.md`、`07-security-testing-and-delivery.md`、`08-team-division-and-workflow.md`、`app-integration-guide.md`、既有 `2026-12-04-v2-backend-ci.md` 与服务端 README。

未改动 `apps/android/`、数据库迁移、依赖清单、分包阈值或检测器规则，未放宽既有测试断言。

## 测试证据与执行环境

本机 Node 为 `v22.22.3`，Go 为仓库 `.appdata/toolchains/go/bin/go.exe` 的 `go1.27.4 windows/amd64`。真实数据库为 PostgreSQL **16.16**；专为本次创建独立库 `shixu_planning_ci_20261205`，每项 PG 测试再隔离到随机 schema 并清理。后端环境：

```powershell
$env:TEST_DATABASE_URL = 'postgres://shixu@127.0.0.1:55432/shixu_planning_ci_20261205?sslmode=disable'
$env:CGO_ENABLED = '1'
$env:CGO_LDFLAGS = '-lsynchronization'
```

Go 命令均在 `services/server` 执行，以下 `go` 实际使用 `../../.appdata/toolchains/go/bin/go.exe`。Web 命令在 `apps/web` 执行。原始构建、普通 Go 测试、race JSON、schema diff 与 Playwright 日志保存到 ignored `.appdata/qa/planning-realtime-web-ci/`。

| 命令 / 检查 | 退出码 | 实际结果 |
| --- | --- | --- |
| `go vet ./...` | 0 | 全仓静态检查通过 |
| `go test -count=1 ./...` | 0 | 14 个含测试的包通过，含真实 PG 集成 |
| `go test -race -count=1 -json ./...` | 0 | 281 条通过结果（含子测试），其中 61 条 PostgreSQL 结果；零失败、零测试跳过 |
| race JSON 输入 `go run ./cmd/check-test-results` | 0 | 输出 `Verified 281 passing test results, including 61 PostgreSQL results; no skipped tests.` |
| `go run ./cmd/export-openapi -out ../../contracts/openapi.json` 二次导出 | 0 | SHA-256 前后完全一致 |
| `npm run gen:api` 二次生成 | 0 | SHA-256 前后完全一致 |
| `npx openapi-typescript ../../contracts/openapi.json -o ../../.appdata/qa/planning-realtime-web-ci/schema.d.ts`，再 `diff -u src/api/schema.d.ts ../../.appdata/qa/planning-realtime-web-ci/schema.d.ts` | 0 | 临时生成与候选产物一致，`schema.diff` 为 0 字节 |
| `npm run typecheck` | 0 | 类型检查通过 |
| `npm run build`（日志另行检查告警文本） | 0 | 最大 JS 分包为 `react`：223.63 kB，gzip 69.40 kB；无 `Some chunks are larger than 500 kB` |
| `npm test` | 0 | 48 个测试文件、490 项全部通过；新增 10 项规划事件测试 |
| 下述 Impeccable 命令 | 0 | 精确输出 `[]` |
| 下述构建版 Playwright 命令 | 0 | 38 项中 37 通过、1 按既有设备条件跳过，约 1.7 分钟 |
| PyYAML 解析工作流，所有 `run` 内容交给 `bash -n` | 0 | YAML 与全部 Bash 步骤语法合法 |
| `git diff --check` | 0 | 无空白错误 |

两个无测试文件的 Go 工具 / 辅助包不计为被跳过的测试。浏览器唯一跳过项是 `motion.pw.ts` 中桌面项目的移动抽屉手势测试（既有 `test.skip`）；同一手势测试在移动项目实际通过，未修改跳过条件或断言。

```powershell
node "C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs" --json "G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src"

# 在独立终端启动并确认 HTTP 200 后执行浏览器测试；结束后已关闭预览。
npx vite preview --host 127.0.0.1 --port 4173 --strictPort
$env:E2E_BASE_URL = 'http://127.0.0.1:4173'
$env:PLAYWRIGHT_CHROMIUM_EXECUTABLE = 'C:\Users\33827\AppData\Local\ms-playwright\chromium-1187\chrome-win\chrome.exe'
npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts --workers=2
```

## 新增行为验证

先执行新增 Web 测试，观察到 3 个解析与 3 个缓存失效用例因功能缺失失败；实现后该组 22 项通过，再执行上述全量门禁。Go 先观察到缺失契约 / 缺失 `goals/created` 事件的失败，再实现并通过完整验收。

契约测试覆盖全部 scope / action 的信封序列化、用户与 ID、事件类型 / 版本 / UUID / UTC 时间和 OpenAPI 共享枚举 / 字段约束。Adapter 测试以独立数据库连接检查发布时记录已提交，逐次断言唯一接收者、事件数、scope / action / IDs；读取与全部失败路径零发布。

真实 HTTP + WS 测试连接同一用户的两个端与同团队另一用户，验证九种成功操作及批量 ID，只向本人两端投递。批量半途失败不留下记录；测试 schema 中临时创建延迟约束触发器，使九种操作均在 COMMIT 时失败，验证 HTTP 500、零事件与数据库状态未改变。Web 覆盖精确失效、无 Toast、不同 owner 与账号切换旧连接忽略；既有游客 / 未登录 / 锁屏约束保留通过。

## Action SHA 核验与边界

实际通过官方仓库 `git ls-remote` 核实：

| 官方 tag | 固定 SHA |
| --- | --- |
| `actions/checkout` `v6` | `d23441a48e516b6c34aea4fa41551a30e30af803` |
| `actions/setup-node` `v6.2.0` | `6044e13b5dc448c55e2357c09f80417699197238` |
| `actions/upload-artifact` `v6` | `b7c566a772e6b6bfb58ed0dc250532a479d7789f` |

上述 SHA 均为官方 tag 实际返回值，未使用未经核实的占位 SHA。工作流 YAML / 脚本已本地验证；GitHub 云端执行与管理员配置必需检查不在本次本地完成声明内。

OpenAPI SHA-256：`6634ec9f6d2d004b0e22ad6c030167a05179f7a72f99afe4331d8f9f6113eecf`；生成的 `schema.d.ts` SHA-256：`60e95d4c2e4b87ac95ca13b52161f3adaa9297af9042f81e08adada4705d5280`。二次生成及临时文件比对均一致。
