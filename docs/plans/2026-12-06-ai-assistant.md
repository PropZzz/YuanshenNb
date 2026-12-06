# 对话式 AI 调度助手与 BYOK 实施计划

目标：保留多模态快录接口，新增跨 Web/Android 同步的多轮对话、个人 API 配置与显式确认的调度提案。

架构：Huma 是唯一契约源。用户配置经 AES-256-GCM 加密，出站 HTTP 在解析 DNS 后校验并连接已验证 IP。工具只能查询和生成提案；确认使用现有日程、救援和团队会议事务接口。对话只保存附件元数据。

实施基线：复用当前工作区已有快录与其余未提交修改，不提交、不回滚，不修改 project_plan.docx。原始状态保存在 `.appdata/qa/assistant-20261206/baseline-status.txt`。

- [x] 阅读任务、AGENT.md、领域/契约/隐私/客户端/设计/安全文档与快录实现。
- [x] 契约：新增 `internal/api/assistant.go`，导出 OpenAPI，生成 TypeScript/Kotlin；保留原快录端点。
- [x] 安全：迁移 0006 的三张属主表、AES-GCM、生产配置校验、URL/DNS 防护、配置 CRUD/激活/测试及动态快录路由。
- [x] Agent：原生 Gemini/OpenAI 工具调用，最多四轮、统一超时、六个只读领域工具、多轮历史、终态提案、并发会话保护。
- [x] Web：会话流、工具来源、五类确认卡片、复用图片/录音、API 调配中心、账户切换与不确定写入回执保护。
- [x] Android：生成 AssistantApi、共享 AssistantSheetContent、Settings/BYOK、沿用 Repository/Room/闹钟、媒体与账户隔离。
- [x] 部署/文档：生产环境变量、消息 6 MiB 定向放行、迁移清单、文档 01/04/05/07 与运行/真机验收。
- [x] 验证：有意义的安全/协议/权限/确认测试，真实 PostgreSQL 集成；Go vet/race、Web typecheck/build/test、Android unit/lint/assemble。
- [x] 独立审查，修复发现，记录本次真实结果与未覆盖的外部模型/真机验证。

提案确认约束：业务写入和状态标记分开时，客户端先保留业务成功回执，状态标记失败只能重试标记。请求结果不确定时要求核对业务记录，禁止再次提交同一写操作。编辑后的新建提案需重新获取服务端冲突/精力建议；救援和团队会议携带真实引擎结果，使用现有基线/幂等保护。

验证环境：Go `.appdata/toolchains/go/bin/go.exe`；PostgreSQL16 QA 集群 54743、随机测试 schema；Android JDK21 `F:/Download/jdk21`、SDK `F:/Android/Sdk`。完整门禁在代码与生成文件冻结后运行。

