# AI 助手规划/复盘与批量撤销交付记录

日期：2026-12-06（Asia/Shanghai）。本轮在既有 SSE、BYOK 与情境联动上增加业务闭环，保留此前全部未提交内容。不提交、推送或部署，不修改归档 `project_plan.docx`。工作区基线与验证原始日志在 `.appdata/qa/assistant-loop-20261206/`；本轮[文件清单](2026-12-06-assistant-loop-files.md)以该基线计算，不能以相对HEAD的全部差异替代。

## 实现与协议

Go注入真实 planning/review 服务。`list_planning_backlog` 默认未完成、非归档微任务，过滤后最多50条，返回目标真实步骤进度；`get_review_summary` 严格校验本地日期，含首尾最多31个自然日，直接返回已有领域复盘结果。工具标签和安全trace覆盖SSE与历史。目标/微任务排程提示要求核验日程与真实精力，缺失精力数据须如实说明；`create/update.presentation` 的目标ID按当前用户核验，真实标题回填，非法ID和伪造标题剥离。

工具调用例子（模型只读调用，不是新增REST端点）：

```json
{"name":"list_planning_backlog","arguments":{}}
{"name":"list_planning_backlog","arguments":{"includeCompleted":true}}
{"name":"get_review_summary","arguments":{"from":"2026-11-30","to":"2026-12-06"}}
```

规划工具输出 `{goals:[{id,title,deadline,priority,steps}],microtasks:[{id,goalId,title,durationMinutes,priority,cognitiveLoad,tags,completed,completedAt}]}`，步骤保留实际完成状态。复盘直接返回 `ReviewSummaryResponse`，包含日程分类时长、实际专注总分钟与准确度、按目标分钟数、已保存的精力趋势、救援次数及穿戴数据新鲜度；空值不伪造成读数。`includeCompleted` 不包含归档微任务，不会修改原任务。

Huma扩展生成契约状态：`pending -> applied | dismissed`、`applied -> reverted`、重复`reverted`幂等；禁止 pending/dismissed 直接reverted、applied改dismissed或reverted重新执行。行锁和属主条件保留，原`appliedResourceId`在撤销后继续作为审计信息，不接受替换。双端已按导出契约生成类型。

Web和Android同消息至少两项安全pending新建/更新才提供批量确认：5分钟内、无硬/软冲突、无软重叠勾选需求、无编辑待核对、无未决回执；救援/取消/会议单独确认。逐项复用单条执行链并串行调用，执行前重新检查状态，失败保留卡片精确报错并继续其他项。批量同时携带新生成的 `X-Require-Conflict-Free: true` 头，服务端在用户行锁事务内阻断所有现存软/硬重叠，覆盖批内先成功项及并发更改；普通调用保持原语义，幂等重放仍返回已有结果。进度和跳过数量可见，结束刷新相关缓存；Web清空日历预览，Android刷新Room与闹钟。批量不是数据库全有或全无事务，已经成功的项目不会因另一项失败而回滚。

已执行的新建/救援卡片提供带二次确认的原位撤销。新建调用真实DELETE并保留精确版本，救援复用快照undo与既有冲突事务；业务成功后PATCH reverted。发送前持久化撤销尝试，成功后存待同步回执，PATCH失败只重试状态同步；未知结果阻止盲目重发。实际DELETE404允许同步。手动删除是服务端软删除：同属主ID的真实cancelled记录可作为已撤销的肯定证据，列表缺失不能证明删除。已修改的活动日程仍受版本保护。

Web新增只读核对入口：撤销结果不明时，匹配cancelled日程或reverted快照后才同步状态，不重新发送删除/undo。快照核对查询最近50条（契约上限）；更早快照不自动推断成功，需在日历/历史核对。Android结果不明回执在重启后继续阻断重放，`REVERTED_UNSYNCED`仅同步状态。回执只保存ID、精确版本与阶段，不保存正文、媒体或密钥。账户/sessionEpoch变化中止后续操作，旧响应不污染新账户。

## 实测门禁

| 门禁 | 实测结果 | 证据（上述QA目录） |
| --- | --- | --- |
| Huma导出/双端生成 | 已执行；Go重复导出字节一致 | `go-contract-export.log`、Web/Android生成日志 |
| Go vet | exit0 | `go-verified-vet.log` / `.exit` |
| Go全量race与真实PG | 403条通过结果（含子用例），其中99条真实PG；18个测试包通过，0失败/跳过测试，exit0 | `go-verified-race.jsonl`、`go-verified-summary.json` |
| Web类型/构建/全量单测 | 类型检查通过；最终构建9.46s；71文件/740测试全部通过，0失败，299.97s，exit0 | `web-typecheck.log`、`web-build.log`、`web-full-test.log` |
| 浏览器 | 16/16通过，约1.6分钟，exit0；CSS边框微调后同闭环4/4再验通过，27.9s；fixture类型检查通过 | `web-browser-strict-final.log`、`web-browser-css-final.log`、`web-browser-fixture-typecheck.log` |
| Android单元/Lint/APK | exit0，9m50s；29套件/131测试通过，0失败/错误/跳过；Lint0错误/46既有警告；APK构建通过 | `android-gates.log`、`android-verification.json`、JUnit XML与Lint报告 |
| 独立审查 | Web3项与Android3项发现均已修复并独立复核；另补事务严格冲突保护和双端丢确认回执恢复，终检另列 | `go-web-review.md`、`web-android-review.md` |

Go使用仅本轮启动的隔离PostgreSQL16，端口54744，未使用开发业务数据；`cmd/export-openapi`没有测试文件，为包级skip，不计为跳过测试。Go命令为 `go vet -p 1 ./...`、`go test -race -p 1 -count=1 -json ./...`。Web使用 `npm run typecheck`、`npm run build`、`npm test -- --maxWorkers=2`；Android使用JDK21执行 `gradlew.bat testDebugUnitTest lintDebug assembleDebug --max-workers=2`。最终命令与输出以原始日志为准。

本轮隔离PostgreSQL与Web预览均已停止，数据保留，见 `cleanup-verified.json` 与 `go-postgres-final-stop.log`。未删除任何基线文件；`project_plan.docx`内容哈希保持任务开始时的值。

浏览器使用固定接口数据及本地HTTP分段流，覆盖安全批次中间失败仍继续、稳定幂等键、顺序写入、卡片精确错误、版本保护的新建删除、撤销状态同步失败后仅PATCH重试、救援快照undo、重开后的终态、防重复写入、桌面/390px手机、明暗主题及横向溢出/页面异常；回归既有流式停止、错误/截断、日历只读预览、BYOK和单次快录。截图不代表真实Provider或Android外观。

保留全部初次失败证据：批量自身busy拦截、真实软删除恢复、撤销历史超出契约limit、局部过期拒绝留下错误未决回执、Android损坏回执与408误分类等均先加失败测试，再修复回归。首次完整浏览器运行遇到开发热更新关闭助手，15通过/1失败；trace与Vite日志确认页面重载，未放宽超时或断言，最终以冻结源码后的完整结果为准。

严格事务保护也先用真实HTTP/PG复现旧行为（软重叠创建201/更新200、并发都成功），修复后覆盖严格409、相邻201、普通模式兼容、跨用户隔离、真实版本与幂等重放、无效布尔头422及CORS预检。双端新增请求头生成与传递均有回归。应用/撤销状态PATCH已在服务端成功但响应丢失时，历史可能已经applied/reverted；本地待同步回执仍保留仅标记重试入口，不重复业务。

单次设计检测记录3条样式提示：用户明确要求的既有3px提案色条、既有侧栏宽度过渡继续保留；新增批量操作条的粗边框降为1px。没有通过忽略规则或关闭检测掩盖提示；本轮不重复运行扫描。浏览器视觉已检查浅/深色桌面与手机；没有Android设备，不能据此宣称Compose外观通过。

## 安装包和验收

[Android Debug APK](../../apps/android/app/build/outputs/apk/debug/app-debug.apk)：22,904,474 bytes。

SHA256：`E399AB2AB6A6F73A9C64EEFA36E8A9FBFF5CC50907BCB84661CD4E895B871466`。

界面证据：[桌面批量部分失败](../../apps/web/.impeccable/review/assistant-loop-batch-desktop-light.png)、[手机批量部分失败](../../apps/web/.impeccable/review/assistant-loop-batch-mobile-dark.png)、[桌面已撤销](../../apps/web/.impeccable/review/assistant-loop-undo-desktop-dark.png)、[手机已撤销](../../apps/web/.impeccable/review/assistant-loop-undo-mobile-light.png)。全部16张本轮刷新截图见文件清单，含既有主流程回归。

最终[机器汇总](../../.appdata/qa/assistant-loop-20261206/summary.json)、[63文件SHA256清单](../../.appdata/qa/assistant-loop-20261206/sha256-manifest.json)与[独立交叉审查](../../.appdata/qa/assistant-loop-20261206/final-review.md)在本地QA目录。`git diff --check`通过；原始失败日志及中间版本结果保留，最终结果以上表为准。

真实Provider与Android真机尚未用于本轮端到端验收，需按以下步骤记录实际模型/设备/版本和观察：

1. 在同账户创建P0/P1目标、包含已完成/未完成步骤及微任务，另账户放置私有数据；发送“把高优微任务排进今天精力高峰”，观察新工具SSE标签，确认只读期间没有日程写入、无他人数据，关联目标标题与规划页一致。缺少穿戴数据时保持基线/缺失说明。
2. 发送“复盘我最近7天专注与排程表现”，对照复盘页真实时长、专注准确度和目标分钟数；测试31天允许、32天拒绝，缺失数据不能编造。
3. 生成至少3项安全新建/更新，另加冲突、救援、取消或过期项；批量条数量与跳过数正确。一次显式点击后顺序执行，中间制造409/弱网故障，其他安全项继续，失败项保留精确错误和回执；日历、规划、精力及Android闹钟刷新。
4. 新建日程卡片点击撤销，先取消确认，再确认撤销；确认前零写入，确认后日历删除并显示已撤销，历史资源ID保留。先在日历修改该项，旧版本撤销应阻断；先在日历手动删除时，可据真实取消记录同步终态。
5. 应用救援后从同卡片撤销，核对真实快照恢复；后续改动造成恢复冲突时必须明确报错，不绕过快照校验。
6. 模拟业务成功但状态PATCH失败，关闭并重开，点击“仅重试撤销状态同步”，应只出现PATCH，没有第二次DELETE/undo。模拟撤销发出后响应丢失或Android重启，结果不明回执继续阻止盲目重放；Web仅在真实历史肯定证明后同步。
7. 批量/撤销中切换账号或退出，剩余项目停止，旧响应不进入新账户；Android覆盖前后台、旋转、大字号、明暗主题、Room与提醒闹钟。验证SSE、媒体和API密钥生命周期无回归。
