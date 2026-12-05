# V2 后端自动门禁

基线 origin/refactor/v2-rebuild 74e03e0；分支 oxygen/p1-v2-backend-ci。用户批准接入 Go vet、真实 PG16 + race、OpenAPI 一致性。PR16 独立保留，不夹带其未合并修改。

实现 GitHub Actions：pull_request 目标 V2、push V2、手动触发；只读 token，固定官方 action SHA，不部署、不使用生产凭据。Ubuntu runner 上 PostgreSQL16 独立服务 + 健康检查，TEST_DATABASE_URL 明确赋值，按 go.mod 选择 Go，缓存 go.sum；全量 vet/race 后解析 JSON，拒绝跳过/失败/空/不完整报告，确认至少一个 PG 测试实际通过；导出 OpenAPI 并比较。失败/成功均保留限定测试产物7天。

按 TDD 在公开报告校验入口验证合法日志、跳过、无PG、失败、坏JSON、未完成测试，再实现最小校验器。仅改 CI、cmd 工具和说明，不改现有业务、依赖、接口或迁移。先本机 PG16 验证，然后推送并创建 base=refactor/v2-rebuild 的 PR，观察真实云端执行；不合并不部署，不修改仓库分支保护规则。

## 本地结果

- 报告校验器测试先编译失败（checkReport 未定义，exit 1），实现后 exit 0；覆盖合法报告、空、坏 JSON、跳过、失败、没有 PG、未完成测试/包和截断 JSON。允许没有测试文件的工具包，但不允许任一测试被跳过。
- `go mod verify`：exit 0，all modules verified；`go vet ./...`：exit 0。
- 在用户此前批准的独立本机 PG16 上运行 `go test -race '-ldflags=-linkmode=external' -json -count=1 -timeout=300s ./...`，exit 0；将实际 JSON 输入 `go run ./cmd/check-test-results`，exit 0，201 条通过结果（包含子例），其中 46 条 PG 结果，无测试跳过。Windows race 使用已有 GCC，CGO_ENABLED=1；GOPATH/GOCACHE 在 ignored .appdata，不新增依赖。
- `go run ./cmd/export-openapi -out ../../.appdata/v2-ci-openapi.json` 后按 LF 比较文件内容：exit 0，OpenAPI 一致。Linux CI 直接 diff，不生成或修改双端类型。
- 仅 gofmt 两个新增 Go 文件，git diff --check 通过。原有 Flutter/Python 残留不动，不提交工具、日志、数据库或生产凭据。
- workflow 的 checkout/setup-go/upload-artifact SHA 来自官方 GitHub tag；服务容器按 GitHub 官方 PG service 模式配置。云端使用 go.mod 声明的 Go 版本；本机安装版本为 Go1.27.4。只读 token、限定报告产物7天，不使用 pull_request_target。

## 云端与运维边界

创建 PR 后以实际 Actions 状态验证 Linux/Go1.24/PG16 跑通；真实 run 链接与最终结果写入 PR 描述，不把本机通过等同云端通过。查询仓库 Actions 设置 API 返回403，未尝试更改设置；以 PR 实际触发为准。

PR17 首轮真实云端运行 47352254795 全绿（1m38s），包括报告校验、OpenAPI diff 和产物上传。独立审查无重要问题。首轮 upload-artifact v4 提示 Node20 弃用，改用官方 v6 完整 SHA 后再触发验证；最终结果以 PR 最新提交的检查为准，不沿用旧提交绿勾。CLI 负向冒烟确认 skipped PG 报告返回非零。

本分支不合并 PR16 的配置修复，不改业务/接口/依赖/迁移、不跑双端或生产部署。门禁进入默认分支前不能宣称已覆盖其他 PR；既有 PR 更新分支后触发新检查。工作流不是服务器发布工具，也不会自动配置分支保护；管理员仍需另行把检查设为必需项。回滚移除本工作流与报告工具即可，不影响业务数据。

## 2026-12-05：配套 Web 与契约门禁

新增 `.github/workflows/v2-web.yml`，与后端检查一起守护 Go DTO → `contracts/openapi.json` → `apps/web/src/api/schema.d.ts`。前半段漂移由既有后端工作流检查，后半段由 Web 工作流临时生成 schema 并 diff；任一差异直接失败，不自动改写版本文件。

Web job 在 Ubuntu 24.04、Node 22 上依次执行 `npm ci`、schema 比对、`npm run typecheck`、`npm run build`（保存日志并拒绝 500 kB 分包警告）、`npm test`，然后安装 Chromium，在 4173 严格端口的构建预览上运行三组 Playwright 回归（2 workers，HTTP 就绪检查与退出清理）。统一设置 20 分钟超时、只读 token、按 PR / 分支并发取消；`if: always()` 上传 schema diff、构建 / 预览日志、浏览器失败证据，保留 7 天并开启隐藏文件上传。

checkout / upload-artifact 复用后端固定 SHA；setup-node 固定官方 `v6.2.0` 的 `6044e13b5dc448c55e2357c09f80417699197238`。本次用 `git ls-remote` 核实三者的官方 tag 均解析到工作流中的完整 SHA。未提交 / 推送前不能声称 GitHub 云端已运行；本地验收记录见 `2026-12-05-planning-realtime-web-ci.md`。
