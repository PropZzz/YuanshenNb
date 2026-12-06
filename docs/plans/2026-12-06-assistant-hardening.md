# AI 调度助手封版硬化执行计划

目标：按用户给定封版规格补齐预算、兼容、跨端同步与回归，不增加业务概念或调整 UI 结构。

设计：两个模型协议共用同一个历史构造和工具结果护栏；保留数据库完整记录。助手领域服务在成功提交后发出仅含归属与失效范围的 WS 信号，复用 Hub。客户端按账号与会话归属刷新，忙碌时合并延后，保留输入及配置编辑态。

- [x] 服务端回归先行：16条/24000 runes 历史（含提示预算）、精简提案状态、16 KiB 结构化工具输出；覆盖两种协议与 SSE、空总结兜底、分片及缺失工具 ID。
- [x] 契约：新增 assistant.updated 枚举及强类型 payload、OpenAPI 注册与契约测试，执行导出和双端生成。
- [x] 服务端提交后广播：sessions、messages、providers；覆盖失败不广播、用户隔离、SSE 最终提交和提案幂等。
- [x] Web：按生成类型解析/校验、按账号失效会话/消息/Provider/能力缓存；回归忙碌输出和草稿，扩展真实浏览器用例。
- [x] Android：解析及信号流、ViewModel 空闲合并刷新；覆盖账号切换、发送/执行/Provider忙碌及表单编辑。
- [x] 执行 Go vet/race + 真实 PostgreSQL、Web typecheck/build/test/指定 Playwright、Android unit/lint/APK，并记录原始日志。
- [x] 审查最终实现、同步两份规范、逐文件变更清单及真实模型/真机待验清单。

验证命令：`go vet ./...`、`go test -race ./...`（Windows 必要时附 `-ldflags=-linkmode=external`）；`npm run gen:api`、`npm run typecheck`、`npm run build`、`npm test`、`npx playwright test e2e/ai-assistant.pw.ts e2e/assistant-loop.pw.ts e2e/assistant-stream.pw.ts`；Android 生成脚本与 `gradlew.bat testDebugUnitTest lintDebug assembleDebug`。

执行基线：原工作区存在大量未提交实现，直接保留并增量修改；不自动提交、推送或部署。真实 Key 和物理设备未提供，自动测试与人工待验严格区分。
