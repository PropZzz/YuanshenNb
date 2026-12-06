# AI 调度助手封版硬化报告

日期：2026-12-06（Asia/Shanghai）。工程改动与自动回归已完成；真实模型 Key 和 Android 真机联调仍待人工签收。保留任务开始前的全部未提交工作，本轮未提交、推送或部署。

本轮涉及41个代码/契约/文档文件及24张回归截图，见[逐文件清单](2026-12-06-assistant-hardening-files.md)。两份规范已同步：[API 与实时契约](../04-api-and-realtime-contracts.md)、[双端架构](../05-client-web-and-android.md)。

## 完成的硬化

| 范围 | 结果 |
| --- | --- |
| 历史预算 | JSON/SSE 与 Gemini/OpenAI 兼容协议共用最近16条、24000 runes 上限；省略提示也计入预算；中文/emoji安全，数据库完整历史不变 |
| 历史提案 | 只回传 proposalId/kind/status/summary/appliedResourceId 状态摘要，不回传完整救援差异及冲突 |
| 工具结果 | 模型可见 JSON 超16 KiB 时结构化截断并标注 truncated/范围限制；正式提案与业务数据不裁剪 |
| 上游兼容 | 接受工具轮次空/null文本、缺失调用ID、名称/参数分片及独立终止原因；保持工具响应配对和原生 reasoning/签名；有提案而无总结时使用准确的待确认兜底 |
| WS 契约/广播 | 新增 assistant.updated，覆盖 sessions/messages/providers，成功提交后仅向当前用户所有在线连接发送失效元数据，不含正文/提案/Key |
| Web | 按用户与 sessionEpoch 精准刷新；保留 SSE、草稿、附件与配置字段；固定当前会话选择，避免远端列表重排抢占会话 |
| Android | 生成模型解析、连接 generation 与账号 epoch 隔离；SharedFlow 同步信号；空闲刷新，发送/执行/配置忙碌或编辑期间合并待办，不覆盖输入/表单 |
| 原有防线 | 回归幂等回执、停止/断流、幽灵预览、批量逐项确认、创建/救援原位撤销、状态同步恢复与账号隔离 |

## 真实执行的自动门禁

原始日志与机器汇总均位于 [本轮 QA 目录](../../.appdata/qa/assistant-hardening-20261206/)。没有降低断言、放宽超时或跳过要求的测试。

| 检查 | 结果 | 证据 |
| --- | --- | --- |
| OpenAPI 导出与双端生成 | 已执行；再次导出与交付契约逐字节一致 | `contract-verification.json`、`openapi-verified.json`、`android-generate.log`、生成的 Web/Kotlin 模型 |
| Go vet | exit 0 | `go-vet.log`、`go-vet.exit` |
| Go 全量 race + 真实 PostgreSQL | 18包通过；414条测试通过结果（含子用例），其中101条 PostgreSQL 结果；0失败/0跳过测试用例；exit 0 | `go-race.jsonl`、`go-race.stderr.log`、`go-race.exit`、`go-summary.json` |
| Web typecheck | exit 0 | `web-typecheck.log`、`.exit` |
| Web build | exit 0，Vite构建13.46s | `web-build.log`、`.exit` |
| Web 全量单测 | 71测试文件、756测试通过，0失败/0跳过；exit 0，304.52s | `web-test.log`、`web-test.exit`、`web-vitest.json`、`web-summary.json` |
| 指定 Playwright 三套回归 | 桌面1440×1000/手机390×844共14/14通过；exit 0，1.6m | `web-playwright.log`、`web-playwright.exit` |
| Android unit + lint + assembleDebug | BUILD SUCCESSFUL，exit 0，14m49s；141测试/31套件，0失败/错误/跳过 | `android-gates.log`、`android-verification.json`、JUnit XML |
| Android Lint | 0 errors/fatal，46 warnings；分析任务已重新执行，未变化的报告由 Gradle按 UP-TO-DATE 复用 | [Lint HTML](../../apps/android/app/build/reports/lint-results-debug.html)、`android-verification.json` |
| 独立审查 | 规格符合性审查与后续质量审查均未发现剩余实质问题 | `review.md` |

Go 实际命令为 `go vet ./...` 与 `go test -race -ldflags=-linkmode=external -p 1 -count=1 -json ./...`（Windows GCC/CGO，未禁用 race）。数据库是本轮新建的真实隔离 PostgreSQL 16，监听127.0.0.1:54744；每项集成测试使用独立 schema，不使用开发业务数据。`cmd/export-openapi` 没有测试文件，因此另有一条包级 skip，不是跳过测试用例。

Web 实际执行 `npm run typecheck`、`npm run build`、`npm test -- --maxWorkers=2`，另附 JSON reporter；浏览器执行 `npx playwright test e2e/ai-assistant.pw.ts e2e/assistant-loop.pw.ts e2e/assistant-stream.pw.ts --workers=1`。并发限制仅用于控制本机资源。

Android 使用本机JDK21/Android SDK，实际命令为 `gradlew.bat testDebugUnitTest lintDebug assembleDebug --max-workers=2`。141测试的XML汇总及新APK SHA-256已由主执行方再次独立核对。Lint既有46条警告仍保留，没有修改门禁阈值。

## 浏览器与集成测试覆盖边界

- BYOK 添加配置→仅返回掩码→测试连通→启用；编辑显隐/空Key保留；原始新Key不残留在列表文本。
- 真实本地HTTP分段流在done前展示转写、工具步骤和文本；停止关闭连接、恢复输入；错误/畸形/截断不重复发送。
- 提案悬停在对应日期显示只读幽灵块；固定预览可导航，确认后清理。
- 无冲突提案顺序批量确认，单项失败隔离；新建删除撤销、救援快照撤销及“业务成功而状态回执失败”只重试状态。
- 浏览器WS事件驱动真实应用刷新链：保留草稿和配置编辑字段、外部用户事件不刷新、会话重排不抢选择、活动SSE不中断。
- Go另以真实HTTP路由、真实PostgreSQL和两个本人WS连接/一个其他账号连接，验证完整消息（含SSE）提交后广播、所有者独享和payload字段边界；服务层覆盖Provider变更及提案终态幂等。

浏览器使用固定API数据、拦截的WS测试服务与本地HTTP流，Provider也是测试端点。这些是自动化工程证据，不代表Gemini/OpenAI/通义千问/DeepSeek真实Key的在线成功率。Android未连接物理设备，权限、分享、录音、磁贴、悬浮球和到点闹钟没有被标记为已验收。

## 交付与人工签收

Debug APK：[app-debug.apk](../../apps/android/app/build/outputs/apk/debug/app-debug.apk)，23,376,174字节，SHA-256：`77c36dbb96172cdba952b8a18d0c5cc9c4b66a866592e3ba3e51734abc070e19`。

请使用[真机与真实模型验收清单](2026-12-06-assistant-hardening-acceptance.md)逐项签收，涵盖四类模型真实Key、Android悬浮球/磁贴/微信截图分享/录音/闹钟，以及手机↔电脑双向同步。所有人工项目保持未勾选；未提供真实Key且ADB设备列表为空。

本轮临时Web预览与隔离数据库的清理、文件哈希与完整门禁状态分别记录于 `cleanup.json`、`sha256-manifest.json`、`summary.json`。原工作区变更和归档文件保持原有状态。
