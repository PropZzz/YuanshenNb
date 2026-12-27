# Go 环境与服务端补充验证

工作区已有 `.appdata/toolchains/go`，先前终端缺少 PATH 配置，并非缺少 SDK。本机使用 Go 1.27.4 windows/amd64，已将工具链路径加入用户 PATH；新终端可直接使用 `go`。已有终端可在仓库根目录执行 `. ./scripts/enable-go.ps1`，或在服务端目录执行 `. ../../scripts/enable-go.ps1`。脚本优先启用工作区 SDK，缺失时使用系统 Go，均不存在时明确报错。

本轮使用独立数据库 `shixu_v2_test`，通过 `TEST_DATABASE_URL` 显式传入。集成测试自行创建和清理随机 schema，没有重建开发数据库。

验证结果：

- `go mod verify` 通过。
- `go vet ./...` 通过。
- 启用 CGO、使用本机 GCC，执行 `go test -race '-ldflags=-linkmode=external' -count=1 -timeout=5m -json ./...` 通过。
- `cmd/check-test-results` 验证 469 条通过结果，其中 111 条 PostgreSQL 测试结果，无测试用例跳过或未完成。
- `cmd/export-openapi` 导出结果与 `contracts/openapi.json` 一致。

原始日志位于忽略目录 `.appdata/backend-*`，不提交数据库连接凭据或机器构建产物。此次没有发现需修复的服务端业务问题，代码变更仅为环境启用脚本和文档。
