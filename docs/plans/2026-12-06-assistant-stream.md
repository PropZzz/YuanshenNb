# SSE 与日历情境联动实施计划

按用户完整规格实施，不再追加产品审批。保持所有既有未提交内容；基线在 `.appdata/qa/assistant-stream-20261206/baseline-status.txt`。不提交、部署或改动归档计划书。

设计：新增 Bearer POST SSE，事件 JSON 使用 `{type,payload}`；payload 为 Huma 导出的 `AssistantStreamPayload`，按 type 使用 text / name+label / trace / content / response / code+message。六类事件分别为 transcript、tool_start、tool_done、delta、done、error，SSE event 名与 type 相同。正常提交完整一轮后发送 done；取消中断上游和事务，客户端不自动重发可能已完成的轮次。uiContext 是不可信提示，不持久化为权威数据。

并行边界：后端代理拥有 services/server 与 contracts 导出；Web 对话代理拥有 assistant 对话与认证流消费；Android 代理拥有 apps/android 手写源码和生成脚本运行；协调者拥有 Web bridge/日历/精力/团队/壳层、部署配置与集成。生成类型由契约负责人通知后串行执行。

- [x] 后端契约：先加 schema/校验测试，增加可选 uiContext 和六种事件载荷；导出 OpenAPI 并通知双端生成。维持原接口。
- [x] 后端执行：mock 分片 SSE/工具聚合/JSON 回退失败测试；实现 Gemini/OpenAI 真流式、实时工具事件、ASR、上下文提示和取消安全事务。
- [x] 后端 HTTP：鉴权、6MiB、Flush/15s心跳、清除写截止、取消测试；实现独立 SSE handler 并纳入现有路由/错误策略。
- [x] Web 流式：先测 UTF8分片/多行/心跳/截断/错误/401与取消；复用现有认证刷新和账号epoch，done才写正式cache；停止清理并核对历史。
- [x] Web 情境：先测账号清空/选中/日期/launch；新增只在内存的 bridge，页面同步上下文，选中和日期胶囊可清除，一键预填或直发。
- [x] Web 预览：先测五种提案映射、原/目标块与零写入；复用已有时间投影在日/周地图绘制不接收指针的虚线幽灵；导航预览日期并在确认/忽略/关闭清空。
- [x] Android：生成类型后实现复用已鉴权OkHttp的取消安全Flow；先测解析/取消/状态机/情境透传，再实现工具与文本实时UI、停止和日历/精力拉起。
- [x] 部署：两级Nginx允许精确stream路径6MiB且关闭响应缓冲，保留非stream限制；补静态验证。
- [x] 验证：定向红绿后运行Go vet/race含真实PG、Web gen/typecheck/build/test与桌面/手机明暗浏览器、Android gen/unit/lint/assemble；独立审查修复。
- [x] 文档与交付：协议说明、客户端架构、安全/设计同步、逐文件清单、真实结果/APK及端到端待验步骤。

测试矩阵明确区分固定数据、Mock上游、真实PG、真实Provider和真机，禁止将前者作为后两者已验收的证据。

最终结果与设备/真实供应商待验步骤见[交付记录](2026-12-06-assistant-stream-delivery.md)，本轮99个文件见[文件清单](2026-12-06-assistant-stream-files.md)。测试用隔离 PostgreSQL 和 Web 预览服务已停止。
