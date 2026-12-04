# V2 生产配置错误边界

基线 origin/refactor/v2-rebuild f4df4c3；上次 PR14 已合并。本批按 P1 职责只改 config 与相关测试/文档，不改前端、引擎、数据库迁移、接口或生产服务。分支 oxygen/p1-production-config-guard。

发现：COOKIE_SECURE 拼错时静默变 false；TTL/请求大小拼错时静默回退；CORS 原点未校验，路径、凭据和通配符可被当成有效白名单。保持 Load() 的签名及未设置变量的开发默认值；将非空非法值记录为加载错误，由现有启动 Validate() 路径在连接数据库/监听端口前拒绝。错误只显示配置键，不回显原值。

保留显式 COOKIE_SECURE=false 的 HTTP 内网/测试入口，不擅自禁用部署模板已有功能；公网生产仍按文档要求 HTTPS 与 secure Cookie。不新增依赖。

验证边界为公开 config.Load/Validate：先红测非法值，再最小修复；覆盖合法覆盖值、默认值与显式 HTTP。之后 go vet、真实 PG16 全量 race、OpenAPI 导出比较、diff check；只格式化本次文件，独立审查、提交、推送，创建 base=refactor/v2-rebuild 的未合并 PR。

## 结果

- TDD 首次退出 1：5 个非法设置和 11 个非法 Origin 子例均被原代码错误放行；修复后 config 全套退出 0。补测空端口 `https://example.com:`，先失败再修复。合法默认、覆盖、HTTP/HTTPS、IPv6、非正值及溢出均有回归。
- Load() 保留签名，私有 loadErr 保存非空值解析失败；Validate() 拒绝加载错误与无效 Origin。诊断只显示配置键或条目编号，不输出原值。Validate 原本已在 main 中先于数据库连接调用，无需修改启动流程。
- `.appdata/toolchains/go/bin/go.exe -C services/server vet ./...`：最终退出 0。
- 同 Go `-C services/server test -race '-ldflags=-linkmode=external' -json -count=1 -timeout=300s ./...`：最终退出 0，104 个顶层测试、含子例 218 项通过，12 个有测试包，0 测试跳过；另 2 个包没有测试文件。使用此前批准的本机 PostgreSQL 16，独立库及随机 schema；CGO_ENABLED=1、CC=C:/mingw64/bin/gcc.exe。GOPATH/GOCACHE 仅用 ignored .appdata。
- 同 Go `-C services/server run ./cmd/export-openapi -out ../../.appdata/config-guard-openapi.json`：退出 0，导出 JSON 与已提交契约完全一致。
- 同 Go `-C services/server build -o ../../.appdata/config-guard-api.exe ./cmd/api`：退出 0。实际程序在 COOKIE_SECURE 格式错误、数据库地址不可达时以 1 退出；包装验证退出 0，确认日志为配置校验而非数据库失败，并未回显测试原值。
- 仅 gofmt 本次 config.go、guard_test.go；git diff --check 退出 0。
- 独立审查核对配置、启动、CORS/WS 调用链，未发现阻止 PR 的重要问题；显式 HTTP 入口保留。

没有运行 Web/Android 或容器部署：本批未修改这些端；没有执行真实服务器部署、TLS 或生产库操作，也未新增依赖。所有测试日志/工具/数据库/二进制仅位于 ignored build/.appdata，不提交。原有 Flutter/Python 残留均保留，不暂存。

运维影响：之前拼错却能启动的配置现在会拒绝启动，须修正变量后重启；未设置值仍走开发默认，不把该校验宣称为完整生产加固或 TLS 验收。无数据变更，回滚本批提交可恢复旧行为，但会重新允许静默回退。PR 以 refactor/v2-rebuild 为 base，不自动合并、不部署。
