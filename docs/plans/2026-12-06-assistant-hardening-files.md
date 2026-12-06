# 助手封版硬化逐文件清单

日期：2026-12-06（Asia/Shanghai）。本轮涉及41个代码/契约/文档文件及24张重新生成的浏览器回归截图，共65个文件。任务开始前的其他未提交工作不计入本清单；`assistant-loop.pw.ts` 已审查和执行，本轮无需修改。

构建 APK、隔离 PostgreSQL 与原始验证日志不属于源码清单，见[封版报告](2026-12-06-assistant-hardening-delivery.md)。

## Go 服务端（15）

- [services/server/internal/aiassistant/agent.go](../../services/server/internal/aiassistant/agent.go)
- [services/server/internal/aiassistant/stream.go](../../services/server/internal/aiassistant/stream.go)
- [services/server/internal/aiassistant/service.go](../../services/server/internal/aiassistant/service.go)
- [services/server/internal/aiassistant/profiles.go](../../services/server/internal/aiassistant/profiles.go)
- [services/server/internal/aiassistant/context.go](../../services/server/internal/aiassistant/context.go)
- [services/server/internal/aiassistant/context_test.go](../../services/server/internal/aiassistant/context_test.go)
- [services/server/internal/aiassistant/compatibility_test.go](../../services/server/internal/aiassistant/compatibility_test.go)
- [services/server/internal/aiassistant/events.go](../../services/server/internal/aiassistant/events.go)
- [services/server/internal/aiassistant/events_test.go](../../services/server/internal/aiassistant/events_test.go)
- [services/server/internal/api/ws.go](../../services/server/internal/api/ws.go)
- [services/server/internal/api/enums.go](../../services/server/internal/api/enums.go)
- [services/server/internal/api/openapi.go](../../services/server/internal/api/openapi.go)
- [services/server/internal/api/assistant_ws_test.go](../../services/server/internal/api/assistant_ws_test.go)
- [services/server/cmd/api/runtime.go](../../services/server/cmd/api/runtime.go)
- [services/server/cmd/api/assistant_websocket_test.go](../../services/server/cmd/api/assistant_websocket_test.go)

## Web（9）

- [apps/web/src/api/schema.d.ts](../../apps/web/src/api/schema.d.ts)
- [apps/web/src/api/ws.ts](../../apps/web/src/api/ws.ts)
- [apps/web/src/api/ws.test.ts](../../apps/web/src/api/ws.test.ts)
- [apps/web/src/api/use-realtime.ts](../../apps/web/src/api/use-realtime.ts)
- [apps/web/src/api/use-realtime.test.tsx](../../apps/web/src/api/use-realtime.test.tsx)
- [apps/web/src/features/assistant/assistant-modal.tsx](../../apps/web/src/features/assistant/assistant-modal.tsx)
- [apps/web/src/features/assistant/assistant-modal.test.tsx](../../apps/web/src/features/assistant/assistant-modal.test.tsx)
- [apps/web/e2e/ai-assistant.pw.ts](../../apps/web/e2e/ai-assistant.pw.ts)
- [apps/web/e2e/assistant-stream.pw.ts](../../apps/web/e2e/assistant-stream.pw.ts)

## Android（10）

- [apps/android/app/src/main/kotlin/app/shixu/core/data/RealtimeSyncCoordinator.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/data/RealtimeSyncCoordinator.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/WsEvent.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/WsEvent.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/ShixuWebSocketManager.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/ShixuWebSocketManager.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantProviderContent.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantProviderContent.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/WsEventType.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/WsEventType.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/WsAssistantUpdatedPayload.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/WsAssistantUpdatedPayload.kt)
- [apps/android/app/src/test/kotlin/app/shixu/core/network/WsAssistantEventTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/core/network/WsAssistantEventTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantRealtimeViewModelTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantRealtimeViewModelTest.kt)

## 契约（1）

- [contracts/openapi.json](../../contracts/openapi.json)

## 文档（6）

- [docs/04-api-and-realtime-contracts.md](../../docs/04-api-and-realtime-contracts.md)
- [docs/05-client-web-and-android.md](../../docs/05-client-web-and-android.md)
- [docs/plans/2026-12-06-assistant-hardening.md](../../docs/plans/2026-12-06-assistant-hardening.md)
- [docs/plans/2026-12-06-assistant-hardening-files.md](../../docs/plans/2026-12-06-assistant-hardening-files.md)
- [docs/plans/2026-12-06-assistant-hardening-acceptance.md](../../docs/plans/2026-12-06-assistant-hardening-acceptance.md)
- [docs/plans/2026-12-06-assistant-hardening-delivery.md](../../docs/plans/2026-12-06-assistant-hardening-delivery.md)

## 浏览器回归截图（24）

- [apps/web/.impeccable/review/assistant-ui-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png)
- [apps/web/.impeccable/review/assistant-loop-batch-desktop-light.png](../../apps/web/.impeccable/review/assistant-loop-batch-desktop-light.png)
- [apps/web/.impeccable/review/assistant-loop-undo-desktop-light.png](../../apps/web/.impeccable/review/assistant-loop-undo-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-mobile-light.png](../../apps/web/.impeccable/review/assistant-ui-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-mobile-light.png](../../apps/web/.impeccable/review/assistant-ui-api-list-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-mobile-light.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-mobile-light.png)
- [apps/web/.impeccable/review/assistant-loop-batch-mobile-light.png](../../apps/web/.impeccable/review/assistant-loop-batch-mobile-light.png)
- [apps/web/.impeccable/review/assistant-loop-undo-mobile-light.png](../../apps/web/.impeccable/review/assistant-loop-undo-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-wide-light.png](../../apps/web/.impeccable/review/assistant-ui-wide-light.png)
- [apps/web/.impeccable/review/assistant-ui-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-loop-batch-desktop-dark.png](../../apps/web/.impeccable/review/assistant-loop-batch-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-loop-undo-desktop-dark.png](../../apps/web/.impeccable/review/assistant-loop-undo-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-mobile-dark.png](../../apps/web/.impeccable/review/assistant-ui-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-mobile-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-list-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-mobile-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-loop-batch-mobile-dark.png](../../apps/web/.impeccable/review/assistant-loop-batch-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-loop-undo-mobile-dark.png](../../apps/web/.impeccable/review/assistant-loop-undo-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-ui-wide-dark.png](../../apps/web/.impeccable/review/assistant-ui-wide-dark.png)
- [apps/web/.impeccable/review/assistant-stream-desktop.png](../../apps/web/.impeccable/review/assistant-stream-desktop.png)
- [apps/web/.impeccable/review/assistant-stream-mobile.png](../../apps/web/.impeccable/review/assistant-stream-mobile.png)
