# 助手 UI 升级文件清单

本清单只列出 2026-12-06 P0/P1/P2 界面升级实际触及的文件，共 60 个（含 14 张浏览器截图）。开始时仓库已有大量未提交内容，基线保存在 `.appdata/qa/assistant-ui-20261206/baseline-status.txt`；此清单不代表全部相对 HEAD 的变更，也不表示已提交或部署。

## Web 源码、测试与部署配置（20）

| 文件 | 本轮变化 |
| --- | --- |
| [assistant-surface.tsx](../../apps/web/src/features/assistant/assistant-surface.tsx) | 新增非模态侧栏、宽屏切换、移动端模态与焦点恢复 |
| [assistant-surface.test.tsx](../../apps/web/src/features/assistant/assistant-surface.test.tsx) | 新增形态、交互与嵌套弹窗焦点回归 |
| [assistant-modal.tsx](../../apps/web/src/features/assistant/assistant-modal.tsx) | 紧凑头部、乐观发送/恢复、附件和拖放、录音提示 |
| [assistant-modal.test.tsx](../../apps/web/src/features/assistant/assistant-modal.test.tsx) | 直发、失败恢复、图片预览与拖放等回归 |
| [assistant.css](../../apps/web/src/features/assistant/assistant.css) | 停靠/底部布局、语义提案、附件、状态及减弱动效 |
| [assistant-markdown.tsx](../../apps/web/src/features/assistant/assistant-markdown.tsx) | 新增安全文本 Markdown 子集 |
| [assistant-markdown.test.tsx](../../apps/web/src/features/assistant/assistant-markdown.test.tsx) | 文本格式与 HTML/链接不执行验证 |
| [attachment-preview.tsx](../../apps/web/src/features/assistant/attachment-preview.tsx) | 新增 48px 图片、本地音频与 URL 生命周期 |
| [attachment-preview.test.tsx](../../apps/web/src/features/assistant/attachment-preview.test.tsx) | 图片移除、音频预览与 URL 清理 |
| [proposal-card.tsx](../../apps/web/src/features/assistant/proposal-card.tsx) | 语义图标、精力分档、迁移 Diff、缓存团队名与确认校验 |
| [proposal-card.test.tsx](../../apps/web/src/features/assistant/proposal-card.test.tsx) | 语义展示、复核、过期、硬冲突和回执回归 |
| [provider-center.tsx](../../apps/web/src/features/assistant/provider-center.tsx) | 列表优先、按需表单、能力、显隐和统一预设 |
| [provider-center.test.tsx](../../apps/web/src/features/assistant/provider-center.test.tsx) | 列表/编辑/空态、密钥、预设及测试反馈 |
| [provider-center.css](../../apps/web/src/features/assistant/provider-center.css) | 列表、表单和密钥操作布局 |
| [workbench-shell.tsx](../../apps/web/src/components/shell/workbench-shell.tsx) | 统一“打开 AI 调度助手”入口文案 |
| [dialog.tsx](../../apps/web/src/components/ui/dialog.tsx) | 子弹窗关闭后恢复父面板内焦点 |
| [ai-assistant.pw.ts](../../apps/web/e2e/ai-assistant.pw.ts) | 桌面/移动、明暗主题、宽屏、确认边界和焦点浏览器验收 |
| [ai-capture.pw.ts](../../apps/web/e2e/ai-capture.pw.ts) | 单次快录改从更多菜单进入的回归 |
| [nginx.conf](../../apps/web/nginx.conf) | 两处 CSP 增加同源/Blob 音频播放许可 |
| [verify-deploy-config.test.mjs](../../scripts/verify-deploy-config.test.mjs) | 校验两处媒体 CSP，保留原部署安全断言 |

## Android 源码、测试和说明（19）

以下 Kotlin 链接均指向当前手写代码；本轮未改生成 API 文件。

| 文件 | 本轮变化 |
| --- | --- |
| [AssistantSheetContent.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSheetContent.kt) | 两行头部、乐观对话、滚底、快捷问题与媒体入口 |
| [AssistantViewModel.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt) | pendingTurn、失败恢复、工作区映射与账号隔离 |
| [AssistantRepository.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt) | 对接已有工作区名称缓存 |
| [AssistantProviderContent.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantProviderContent.kt) | 列表/表单、ASR 折叠、能力和密钥显隐 |
| [ProviderEditorState.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/ProviderEditorState.kt) | 同步 DeepSeek/DashScope 预设 |
| [AssistantDateTimePicker.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantDateTimePicker.kt) | 新增 Material 3 日期与时间编辑 |
| [AssistantTimeFormatter.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantTimeFormatter.kt) | 新增账号时区、跨日/DST 与工作区名称展示工具 |
| [AssistantMarkdown.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantMarkdown.kt) | 新增 AnnotatedString 安全格式化 |
| [AssistantMediaPreview.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantMediaPreview.kt) | 新增本地 48dp 图片与语音时长预览 |
| [AssistantProposalCard.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantProposalCard.kt) | 提取提案卡片、折叠编辑、Diff、语义条与按风险确认 |
| [WorkspaceRepository.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/data/WorkspaceRepository.kt) | 属主/epoch 隔离的工作区名称缓存 |
| [RealtimeSyncCoordinator.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/data/RealtimeSyncCoordinator.kt) | 会话变化时清理缓存属主 |
| [MediaCaptureHelper.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/capture/MediaCaptureHelper.kt) | 为本地录音预览提供时长 |
| [QuickCaptureOverlayService.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/capture/QuickCaptureOverlayService.kt) | 矢量球、3 秒半隐、动画、拖动关闭和可访问点击 |
| [OverlayInteraction.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/capture/OverlayInteraction.kt) | 提取关闭区几何、手势与动画策略 |
| [AssistantPresentationTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantPresentationTest.kt) | 新增时间、DST、Markdown、工作区展示及预设回归 |
| [AssistantViewModelTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantViewModelTest.kt) | 乐观轮次、恢复及账号隔离状态测试 |
| [OverlayInteractionTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/capture/OverlayInteractionTest.kt) | 10 项几何/触摸/待机/动效策略测试 |
| [Android README](../../apps/android/README.md) | 当前操作与真机验收说明 |

## 项目文档（7）

- [客户端架构](../05-client-web-and-android.md)
- [设计规范](../06-design-system-v2.md)
- [安全与交付规范](../07-security-testing-and-delivery.md)
- [Web 设计记录](../../apps/web/DESIGN.md)
- [实施计划](2026-12-06-assistant-ui.md)
- [交付与验证记录](2026-12-06-assistant-ui-delivery.md)
- 本文件 `2026-12-06-assistant-ui-files.md`

## 浏览器截图（14）

固定接口数据、减弱动效；不代表真实 Provider 或 Android 真机结果。

- 助手侧栏/底部面板：[桌面浅色](../../apps/web/.impeccable/review/assistant-ui-desktop-light.png)、[桌面深色](../../apps/web/.impeccable/review/assistant-ui-desktop-dark.png)、[手机浅色](../../apps/web/.impeccable/review/assistant-ui-mobile-light.png)、[手机深色](../../apps/web/.impeccable/review/assistant-ui-mobile-dark.png)。
- 桌面宽屏：[浅色](../../apps/web/.impeccable/review/assistant-ui-wide-light.png)、[深色](../../apps/web/.impeccable/review/assistant-ui-wide-dark.png)。
- API 列表：[桌面浅色](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png)、[桌面深色](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png)、[手机浅色](../../apps/web/.impeccable/review/assistant-ui-api-list-mobile-light.png)、[手机深色](../../apps/web/.impeccable/review/assistant-ui-api-list-mobile-dark.png)。
- API 编辑：[桌面浅色](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png)、[桌面深色](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png)、[手机浅色](../../apps/web/.impeccable/review/assistant-ui-api-edit-mobile-light.png)、[手机深色](../../apps/web/.impeccable/review/assistant-ui-api-edit-mobile-dark.png)。

APK、JUnit/Lint 报告和 `.appdata/qa/assistant-ui-20261206/` 日志为生成验证产物，路径与哈希见交付记录。后端、OpenAPI、生成 DTO 和 `project_plan.docx` 不在本轮变更范围。
