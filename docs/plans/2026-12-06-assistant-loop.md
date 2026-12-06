# AI 助手业务闭环实施计划

日期：2026-12-06。按用户完整规格连续实施；保留当前脏工作区及 SSE 能力，不提交、推送或部署，不修改 project_plan.docx。基线与红绿证据保存在 `.appdata/qa/assistant-loop-20261206/`。

目标：接入真实且隔离的规划/复盘只读工具，允许安全提案逐项批量确认，对新建日程与救援执行提供可靠原位撤销。沿用 Go/Huma、React/TanStack Query/Zustand、Kotlin/Compose 的现有实现。

设计：工具直接复用 planning/review 服务；目标关联以当前用户真实目标回填。提案状态在行锁事务中由 applied 转 reverted，保留资源 ID，重复 reverted 幂等。双端批量确认仅接受 pending、5分钟内、无任何冲突或软重叠确认、无未核对编辑的新建/更新，执行前每项重新检查当前状态，串行复用既有幂等业务写入和回执。撤销分为业务撤销与状态同步，先持久化撤销尝试，再调用真实删除/快照回滚，成功后的重试仅同步 reverted；未知结果保守阻止盲目重放。账户切换和 epoch 变化中止后续操作。

三个独立目录可并行实施：服务端负责 services/server 与 contracts；Web 负责 apps/web；Android 负责 apps/android。后端先导出状态契约，再通知双端串行运行各自生成脚本；协调者负责文档、集成审查与全量门禁。实现者先记录新增失败测试，再完成最小实现；使用独立审查检查规格和质量，不放宽既有断言。

- [x] Go 工具：注入 planning/review，注册 tool schema 与 SSE 中文标签；截断未完成微任务至50；日期严格校验且跨度不超31天；校验/剥离非法 goalId，真实标题回填；测试只读与越权。
- [x] Go 状态：扩展 Huma 两处 enum 与 UpdateProposal 行锁状态转移，保留 appliedResourceId；测试重放、非法转移、隔离；导出 OpenAPI 并验证重复生成。
- [x] 批量事务补强：新增可选 `X-Require-Conflict-Free` 创建/更新请求头，普通调用保持原语义，批量在服务端事务内阻止新增软/硬重叠；真实PG测试顺序冲突/相邻/越权/幂等并重新导出双端类型。
- [x] Web 回执：新增撤销阶段、保留稳定执行键，业务成功而状态失败时只重试同步；删除404按已删除处理，救援走快照撤销，保留版本检查。
- [x] Web 批量/UI：同消息安全筛选、串行执行与逐卡报错、进度和跳过数量、一次刷新相关缓存与清除预览；确认撤销与已撤销标签；新增工具与3–4条建议；测试真实组件和回执恢复。
- [x] Android 回执/仓库：持久化撤销阶段，真实删除/undo与reverted同步，重启/弱网不重复业务；刷新Room与闹钟。
- [x] Android 批量/UI：ViewModel串行复用确认逻辑，动态安全检查、部分失败继续与进度；两类撤销确认、已撤销标签；工具与快捷建议，补状态机/回执测试。
- [x] 集成：独立规格审查后检查幂等、精确版本、账户隔离、半完成状态与只读边界；修复并回归。
- [x] 门禁：Go vet/race（真实隔离PG）；Web gen/typecheck/build/test及桌面/手机明暗浏览器；Android gen/unit/lint/assembleDebug。原始日志与失败证据保留。
- [x] 交付：更新 API/客户端/安全文档，提供本轮精确变更清单、工具样例、实测结果、APK与联调验收步骤；明确真机/真实Provider未验范围，停止任务自启服务。

最终结果：[交付记录](2026-12-06-assistant-loop-delivery.md)、[本轮63文件清单](2026-12-06-assistant-loop-files.md)。Go403条通过结果含99条真实PG；Web740单测与16项完整浏览器、CSS微调后4项闭环通过；Android131项测试、Lint0错误/46警告、APK通过。真实Provider与Android真机仍按交付记录待验。
