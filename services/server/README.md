# Go 服务端

提供 51 个真实 REST 操作、一次性票据 WebSocket、个人精力推理、可撤销救援、团队排会、周期复盘聚合、真实专注会话与工作台偏好、活跃会话审计，以及个人目标、未排程微任务和心境日记。运行时由 `cmd/api/runtime.go` 装配 PostgreSQL 服务和纯函数引擎，不使用占位 Handler。

技术栈为 Go 1.24+、Chi v5、Huma v2、pgx/v5、PostgreSQL 16。数据库迁移采用 goose 格式；`internal/db/queries/core.sql` 保留 sqlc 查询契约，当前业务服务通过参数化 pgx SQL 执行事务。

## 首次启动

以下命令使用 PowerShell。先在仓库根目录启动 PostgreSQL，或准备自己已有的 PostgreSQL 16 实例：

```powershell
docker compose up -d postgres
```

进入 `services/server`，将 Go 放入 `PATH`。本工作区自带的 Go 可按下面方式启用；已安装 Go 的机器可跳过这一行：

```powershell
$env:Path = (Resolve-Path ..\..\.appdata\toolchains\go\bin).Path + ';' + $env:Path
go version
go mod download
```

应用只读取**进程环境变量**，不会自动加载根目录 `.env`。可以参考 `.env.example` 设置变量，或直接使用与 Compose 一致的开发配置：

```powershell
$env:APP_ENV = 'development'
$env:SERVER_ADDR = ':8080'
$env:DATABASE_URL = 'postgres://shixu:shixu_dev_password@127.0.0.1:5432/shixu_v2?sslmode=disable'
$env:JWT_SECRET = 'local-development-secret-at-least-32-bytes'
$env:COOKIE_SECURE = 'false'
$env:CORS_ALLOWED_ORIGINS = 'http://localhost:5173'
```

对**新建、空白数据库**先执行迁移。可以使用已有 goose；若尚未安装，可按仓库工具版本安装后执行：

```powershell
$env:CGO_ENABLED = '0'
go install github.com/pressly/goose/v3/cmd/goose@v3.30.1
$goose = Join-Path (go env GOPATH) 'bin\goose.exe'
& $goose -dir migrations postgres $env:DATABASE_URL up
```

必须依次包含 `0001_init.sql`、`0002_ws_tickets.sql`、`0003_schedule_presentation.sql`、`0004_personal_planning_and_mood.sql` 与 `0005_focus_sessions_and_preferences.sql`。第二份创建数据库共享的一次性握手票据表；第三份为日程增加兼容旧请求的可选显示属性 JSONB 列；第四份创建用户隔离的 `goals`、`microtasks` 和 `mood_entries` 及其校验、索引和更新时间触发器；第五份创建用户隔离的 `focus_sessions` 与 `user_preferences` 表。已有数据库也应通过迁移工具应用所有未执行的迁移，再启动新版 API。不要直接用 `psql -f` 执行完整迁移文件，因为文件内同时包含 Up 和 Down 段。服务启动时不会自动建表或清理数据。

```powershell
go run ./cmd/api
```

另开终端检查 `http://localhost:8080/api/v1/health`。正常响应包含 `ok: true` 与 `dbStatus: "up"`。默认监听 8080，Web 开发代理指向该端口；Android 模拟器使用 `http://10.0.2.2:8080/`。

### 本工作区现有本机数据库

2026-11-23 联调时开发 PostgreSQL 位于 `127.0.0.1:5432`，以下是当时的连接示例。2026-12-04 后端验证使用 `127.0.0.1:55432` 的独立 `shixu_v2_test`；开发库需先确认实际端口和迁移版本，再用 goose 应用未执行的第四份迁移。**不要删除、重建或重复执行原始迁移 SQL**：

```powershell
$env:DATABASE_URL = 'postgres://shixu@127.0.0.1:5432/shixu_v2_dev?sslmode=disable'
go run ./cmd/api
```

这条无密码连接仅用于本机联调环境，不是生产配置。

## 测试与质量门禁

GitHub 工作流 `.github/workflows/v2-backend.yml` 对指向 `refactor/v2-rebuild` 的 PR、该分支 push 和手动运行执行后端门禁：固定依赖校验、go vet、独立 PostgreSQL 16 全量 race 测试、JSON 报告防漏测、OpenAPI 文件一致性。任一失败均阻止本次检查通过；报告有跳过/失败/未完成用例或没有实际通过的 TestPostgres 测试也会失败。无测试文件的工具包允许存在。仅限定测试证据保存 7 天，不执行部署。

工作流合并后，仓库管理员可将 `Go vet, PostgreSQL race and OpenAPI` 设为 V2 分支保护必需检查；本 PR 不修改分支保护。已有 PR 应在工作流进入 V2 后更新分支以触发检查。流水线使用一次性容器测试密码，不需要生产数据库或仓库 Secrets。

集成测试**只读取 `TEST_DATABASE_URL`**。缺失该变量时会明确跳过 PostgreSQL 测试，因此未设置时的普通 `go test` 不能证明并发事务通过。

准备独立测试库（例如 `shixu_v2_test`），为测试用户授予建 schema 以及安装 `pgcrypto`、`btree_gist` 扩展的权限。测试为每个用例建立随机 `test_<uuid>` schema，执行全部迁移并在结束时仅删除该 schema；不依赖或清空开发库业务表。

```powershell
# 当前工作区已经有独立测试库；其他机器改为自己的测试 DSN。
$env:TEST_DATABASE_URL = 'postgres://shixu@127.0.0.1:55432/shixu_v2_test?sslmode=disable'
go vet ./...
go test -count=1 ./...
```

Linux/macOS 且 C 编译器可用时执行 `go test -race -count=1 ./...`。Windows 11 的 race 检查需启用 CGO、配置 GCC 并使用外部链接；本机已验证配置如下，其他机器应替换 GCC 路径：

```powershell
$env:CGO_ENABLED = '1'
$env:CC = 'G:\study\c.C++\Dev_C_v6.3\Dev-Cpp\TDM-GCC-64\bin\gcc.exe'
$env:Path = (Split-Path $env:CC) + ';' + $env:Path
go vet ./...
go test -race '-ldflags=-linkmode=external' -count=1 ./...
```

数据库门禁包含全部 51 个 HTTP 操作的成功路径与受保护操作的未登录拒绝、Refresh Token 轮换重放、活跃会话审计与远程吊销、跨用户注销隔离、空日历并发锁、半开时间区间、救援幂等/防篡改/撤销冲突、同时间戳分页、DST 自然日、团队隐私投影、样本去重及来源标签、WebSocket 单次票据和提交后事件投递。个人规划另覆盖跨用户目标与微任务隔离、目标关联归属拒绝、删除目标将微任务关联置空、批量全成全回滚、完成时间维护、非法输入 422、专注会话幂等落库与用户偏好 UPSERT，以及迁移 Down/Up 和数据库约束。心境验证记录时间过滤、默认/最大数量、跨用户删除拒绝，以及写入不创建精力快照、不改变精力计算。

## 个人规划与心境接口

`/api/v1/goals` 提供 GET/POST，`/goals/{id}` 提供 PATCH/DELETE；`/microtasks` 同样提供 GET/POST 与按 ID PATCH/DELETE，并支持 `POST /microtasks/batch` 单事务创建 1–100 条。列表与批量响应统一为 `{items: []}`，单项创建返回 201 与完整 DTO，更新返回 DTO，删除返回 204。目标与微任务列表按 `createdAt DESC, id DESC` 排序，微任务 `includeArchived` 默认 true。

目标步骤为最多 100 个 `{id,title,completed}`，步骤 ID 在目标内唯一。标题先 trim，目标与任务标题 1–240 字符，描述最多 4000；目标 `deadline` 为可空 `YYYY-MM-DD`，PATCH 显式 null 清空。微任务 `goalId` 只能关联当前用户的目标；目标删除后保留微任务并清空关联。标签最多 20 个，trim、删除空项并去重，每项最多 40 字符；时长 1–1440 分钟，默认 15，优先级默认 P1，认知负荷默认 medium。`completedAt` 由服务端维护，重复标为完成保留首次完成时间，取消完成则清空；创建与批量导入可携带 `completed`、`archived`。

`GET/POST /api/v1/mood/entries` 和 `DELETE /mood/entries/{id}` 独立保存心境日记。`from`、`to` 为可选 RFC 3339，按 `recordedAt >= from AND recordedAt <= to` 筛选，按记录时间与 ID 倒序返回，`limit` 默认 100、最大 500。情绪为 Serene/Focused/Fatigued/Anxious/Exhausted，类型为 checkin/breathing（默认 checkin），备注最多 1000 字符。导入可指定 `recordedAt`，`createdAt` 始终由数据库生成。这些写入不调用生理算法、不修改精力分；目标、微任务与心境变更在提交成功后会向当前用户定向推送 `planning.updated` WebSocket 事件以触发跨端刷新。

## 契约与目录

```text
cmd/api/                 HTTP 启动、依赖装配、全操作集成测试
cmd/export-openapi/      Huma 契约导出
internal/api/            固定 DTO、枚举、错误、WS 事件和路由
internal/apiadapter/     DTO 与业务服务转换、提交后事件发布
internal/auth/           Argon2id、JWT、摘要 Refresh Token 与令牌家族轮换
internal/biometrics/     来源标注、批量幂等写入、精力持久化与显式回放
internal/engine/         无数据库、无客户端依赖的纯函数引擎
internal/schedule/       用户隔离日程、48h 救援事务与快照撤销
internal/workspace/      成员隐私、推荐、用户按序行锁与会议回执
internal/realtime/       摘要票据、Origin 校验、8 类下行事件
internal/planning/       用户隔离目标、微任务批量事务与独立心境日记
internal/review/         日程、精力与救援的只读聚合复盘
internal/testutil/       真实 PostgreSQL 的独立 schema 测试支持
migrations/             0001 初始表、0002 ws_tickets、0003 日程显示属性、0004 个人规划与心境、0005 专注会话与用户偏好
```

修改 API DTO/枚举/路由后，按团队约定导出并更新双端生成类型：

```powershell
go run ./cmd/export-openapi -out ../../contracts/openapi.json
```

## 部署边界

- 生产环境必须覆盖至少 32 字节的 `JWT_SECRET`，通过 HTTPS 提供服务，设 `COOKIE_SECURE=true`，配置精确的 `CORS_ALLOWED_ORIGINS`，并使用适当的 PostgreSQL TLS/凭证配置。
- 显式设置的 `COOKIE_SECURE`、三个令牌 TTL 和 `MAX_REQUEST_BODY_BYTES` 若格式错误，启动校验会拒绝运行，不再静默回退默认值；未设置或空白仍使用开发默认值。`CORS_ALLOWED_ORIGINS` 只接受逗号分隔的精确 HTTP(S) Origin（如 `https://app.example.com`），不接受通配符、路径、尾斜杠、用户名/密码、查询串或片段。诊断只显示配置键/条目序号，不回显非法原值。显式 `COOKIE_SECURE=false` 的 HTTP 内网测试模式仍保留，不能据此认定公网 HTTPS 配置安全。
- 默认 Access Token 15 分钟、Refresh Token 14 天、WS Ticket 30 秒；票据只保存 SHA-256 摘要并以 `DELETE ... RETURNING` 原子消费。WS 每 30 秒发送 Ping，10 秒内没有匹配 Pong 即断开。
- 当前 WS 客户端集合和事件广播位于单 API 进程内。数据库票据支持跨实例消费，但横向扩展实时事件投递仍需共享发布订阅通道；当前演示按单 API 实例部署。
- 每连接事件队列为 32 条，慢客户端可能丢弃队列满时的事件。客户端重连后必须重新拉取精力与可见日程，实时事件不作为持久化事实来源。
- 回放必须显式调用并始终标为 `replay_demo`；无可用穿戴数据时返回 `baseline_only`。真实设备采集效果仍需 Android 真机和硬件联调验证。
