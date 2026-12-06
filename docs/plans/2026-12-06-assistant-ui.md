# 助手与 API 界面 P0/P1/P2 优化
日期：2026-12-06。以用户完整需求为设计定稿，沿用现有语义色、Material3与安全确认流程；不更改服务端或生成契约。
- [x] 阅读需求、AGENT、设计系统及双端现有实现；保留未提交修改基线 .appdata/qa/assistant-ui-20261206/baseline-status.txt。
- [x] Web：430px非模态停靠、760px宽屏切换、900px下底部面板、紧凑顶栏与模型胶囊/更多菜单。
- [x] Web：乐观消息/思考气泡、失败恢复、安全Markdown、图片/音频预览、录音状态/拖放高亮。
- [x] Web：提案语义条与图标、精力徽章、改期/救援Diff、编辑后明确核对入口、缓存团队名。
- [x] 双端：模型列表优先、按需表单、能力徽章、密钥显隐/清空、统一预设。
- [x] Android：账号时区友好时间、原生日期时间选择器、折叠编辑/提案Diff、按风险确认、紧凑头部与乐观消息自动滚底/Markdown/附件。
- [x] Android：主题矢量浮球、3秒半隐、可中断吸附动画、拖入关闭区及系统减弱动效。
- [x] 测试：定向红绿回归；Web typecheck/build/test和浏览器桌面/移动明暗；Android源冻结后unit/lint/assemble；保留旧回执/过期/冲突/媒体隔离。
- [x] 独立审查并修复、更新设计与客户端文档、交付逐文件清单/前后行为/真实结果/真机验收。

最终结果：Web typecheck/build通过，66文件/679测试通过，浏览器8项、部署配置17项通过；Android 89测试、Lint 0 errors/46 warnings、assembleDebug通过。详见[交付记录](2026-12-06-assistant-ui-delivery.md)和[本轮文件清单](2026-12-06-assistant-ui-files.md)。真机与真实Provider验收未执行；未提交或部署。

