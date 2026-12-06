# AI 助手规划/复盘与批量撤销文件清单

本轮共 63 个文件。以任务开始时的内容哈希为基线，不包含此前任务的其他未提交内容；生成契约、测试、文档和本轮浏览器刷新截图均列出。APK及验证日志见[交付记录](2026-12-06-assistant-loop-delivery.md)。

## Go 与契约（14）

- [contracts/openapi.json](../../contracts/openapi.json)
- [services/server/cmd/api/conflict_free_test.go](../../services/server/cmd/api/conflict_free_test.go)
- [services/server/cmd/api/main.go](../../services/server/cmd/api/main.go)
- [services/server/internal/aiassistant/agent.go](../../services/server/internal/aiassistant/agent.go)
- [services/server/internal/aiassistant/loop_test.go](../../services/server/internal/aiassistant/loop_test.go)
- [services/server/internal/aiassistant/service.go](../../services/server/internal/aiassistant/service.go)
- [services/server/internal/aiassistant/stream.go](../../services/server/internal/aiassistant/stream.go)
- [services/server/internal/aiassistant/tools.go](../../services/server/internal/aiassistant/tools.go)
- [services/server/internal/api/assistant_loop_test.go](../../services/server/internal/api/assistant_loop_test.go)
- [services/server/internal/api/assistant.go](../../services/server/internal/api/assistant.go)
- [services/server/internal/api/conflict_free_test.go](../../services/server/internal/api/conflict_free_test.go)
- [services/server/internal/api/routes.go](../../services/server/internal/api/routes.go)
- [services/server/internal/apiadapter/personal.go](../../services/server/internal/apiadapter/personal.go)
- [services/server/internal/schedule/service.go](../../services/server/internal/schedule/service.go)

## Web 实现与测试（12）

- [apps/web/DESIGN.md](../../apps/web/DESIGN.md)
- [apps/web/e2e/assistant-loop.pw.ts](../../apps/web/e2e/assistant-loop.pw.ts)
- [apps/web/src/api/schema.d.ts](../../apps/web/src/api/schema.d.ts)
- [apps/web/src/features/assistant/assistant-modal.test.tsx](../../apps/web/src/features/assistant/assistant-modal.test.tsx)
- [apps/web/src/features/assistant/assistant-modal.tsx](../../apps/web/src/features/assistant/assistant-modal.tsx)
- [apps/web/src/features/assistant/assistant.css](../../apps/web/src/features/assistant/assistant.css)
- [apps/web/src/features/assistant/proposal-batch.ts](../../apps/web/src/features/assistant/proposal-batch.ts)
- [apps/web/src/features/assistant/proposal-card.test.tsx](../../apps/web/src/features/assistant/proposal-card.test.tsx)
- [apps/web/src/features/assistant/proposal-card.tsx](../../apps/web/src/features/assistant/proposal-card.tsx)
- [apps/web/src/features/assistant/proposal-group.tsx](../../apps/web/src/features/assistant/proposal-group.tsx)
- [apps/web/src/features/assistant/receipts.test.ts](../../apps/web/src/features/assistant/receipts.test.ts)
- [apps/web/src/features/assistant/receipts.ts](../../apps/web/src/features/assistant/receipts.ts)

## Android 实现与测试（15）

- [apps/android/app/src/main/kotlin/app/shixu/core/data/AssistantScheduleUndo.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/data/AssistantScheduleUndo.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/data/ScheduleRepository.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/data/ScheduleRepository.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/apis/AssistantApi.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/apis/AssistantApi.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/apis/ScheduleApi.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/apis/ScheduleApi.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantActionProposal.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantActionProposal.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantUpdateProposalRequest.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantUpdateProposalRequest.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/ActionReceiptStore.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/ActionReceiptStore.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantProposalCard.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantProposalCard.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSheetContent.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSheetContent.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/ActionReceiptTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/ActionReceiptTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantRepositoryTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantRepositoryTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantScheduleUndoTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantScheduleUndoTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantViewModelTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantViewModelTest.kt)

## 文档（6）

- [docs/04-api-and-realtime-contracts.md](../../docs/04-api-and-realtime-contracts.md)
- [docs/05-client-web-and-android.md](../../docs/05-client-web-and-android.md)
- [docs/07-security-testing-and-delivery.md](../../docs/07-security-testing-and-delivery.md)
- [docs/plans/2026-12-06-assistant-loop-delivery.md](../../docs/plans/2026-12-06-assistant-loop-delivery.md)
- [docs/plans/2026-12-06-assistant-loop-files.md](../../docs/plans/2026-12-06-assistant-loop-files.md)
- [docs/plans/2026-12-06-assistant-loop.md](../../docs/plans/2026-12-06-assistant-loop.md)

## 浏览器截图（16）

- [apps/web/.impeccable/review/assistant-loop-batch-desktop-dark.png](../../apps/web/.impeccable/review/assistant-loop-batch-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-loop-batch-desktop-light.png](../../apps/web/.impeccable/review/assistant-loop-batch-desktop-light.png)
- [apps/web/.impeccable/review/assistant-loop-batch-mobile-dark.png](../../apps/web/.impeccable/review/assistant-loop-batch-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-loop-batch-mobile-light.png](../../apps/web/.impeccable/review/assistant-loop-batch-mobile-light.png)
- [apps/web/.impeccable/review/assistant-loop-undo-desktop-dark.png](../../apps/web/.impeccable/review/assistant-loop-undo-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-loop-undo-desktop-light.png](../../apps/web/.impeccable/review/assistant-loop-undo-desktop-light.png)
- [apps/web/.impeccable/review/assistant-loop-undo-mobile-dark.png](../../apps/web/.impeccable/review/assistant-loop-undo-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-loop-undo-mobile-light.png](../../apps/web/.impeccable/review/assistant-loop-undo-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-wide-dark.png](../../apps/web/.impeccable/review/assistant-ui-wide-dark.png)
- [apps/web/.impeccable/review/assistant-ui-wide-light.png](../../apps/web/.impeccable/review/assistant-ui-wide-light.png)
