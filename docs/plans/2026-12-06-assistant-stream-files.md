# SSE 与情境联动本轮文件清单

本轮共 99 个源码、契约、测试、文档及截图文件。以任务开始时的脏工作区为基线，不等于相对 HEAD 的全部差异；不包含之前任务的其余未提交内容。APK、日志、JUnit/Lint 报告为验证产物，见交付记录。

## Go 与唯一契约（15）

- [contracts/openapi.json](../../contracts/openapi.json)
- [services/server/cmd/api/main.go](../../services/server/cmd/api/main.go)
- [services/server/cmd/api/runtime.go](../../services/server/cmd/api/runtime.go)
- [services/server/cmd/api/assistant_stream_test.go](../../services/server/cmd/api/assistant_stream_test.go)
- [services/server/internal/api/assistant.go](../../services/server/internal/api/assistant.go)
- [services/server/internal/api/openapi.go](../../services/server/internal/api/openapi.go)
- [services/server/internal/api/contracts_test.go](../../services/server/internal/api/contracts_test.go)
- [services/server/internal/api/assistant_stream_test.go](../../services/server/internal/api/assistant_stream_test.go)
- [services/server/internal/aiassistant/agent.go](../../services/server/internal/aiassistant/agent.go)
- [services/server/internal/aiassistant/service.go](../../services/server/internal/aiassistant/service.go)
- [services/server/internal/aiassistant/stream.go](../../services/server/internal/aiassistant/stream.go)
- [services/server/internal/aiassistant/stream_test.go](../../services/server/internal/aiassistant/stream_test.go)
- [services/server/internal/aiassistant/stream_service_test.go](../../services/server/internal/aiassistant/stream_service_test.go)
- [services/server/internal/apiadapter/assistant_stream.go](../../services/server/internal/apiadapter/assistant_stream.go)
- [services/server/internal/apiadapter/assistant_stream_test.go](../../services/server/internal/apiadapter/assistant_stream_test.go)

## Web SSE 与认证（12）

- [apps/web/src/api/client.ts](../../apps/web/src/api/client.ts)
- [apps/web/src/api/schema.d.ts](../../apps/web/src/api/schema.d.ts)
- [apps/web/src/features/assistant/assistant-stream.ts](../../apps/web/src/features/assistant/assistant-stream.ts)
- [apps/web/src/features/assistant/assistant-stream.test.ts](../../apps/web/src/features/assistant/assistant-stream.test.ts)
- [apps/web/src/features/assistant/assistant-stream-auth.test.ts](../../apps/web/src/features/assistant/assistant-stream-auth.test.ts)
- [apps/web/src/features/assistant/assistant-streaming.test.tsx](../../apps/web/src/features/assistant/assistant-streaming.test.tsx)
- [apps/web/src/features/assistant/queries.ts](../../apps/web/src/features/assistant/queries.ts)
- [apps/web/src/features/assistant/assistant-modal.tsx](../../apps/web/src/features/assistant/assistant-modal.tsx)
- [apps/web/src/features/assistant/assistant-modal.test.tsx](../../apps/web/src/features/assistant/assistant-modal.test.tsx)
- [apps/web/src/features/assistant/assistant.css](../../apps/web/src/features/assistant/assistant.css)
- [apps/web/e2e/ai-assistant.pw.ts](../../apps/web/e2e/ai-assistant.pw.ts)
- [apps/web/e2e/assistant-stream.pw.ts](../../apps/web/e2e/assistant-stream.pw.ts)

## Web 日历与情境（17）

- [apps/web/src/stores/assistant-bridge-store.ts](../../apps/web/src/stores/assistant-bridge-store.ts)
- [apps/web/src/stores/assistant-bridge-store.test.ts](../../apps/web/src/stores/assistant-bridge-store.test.ts)
- [apps/web/src/features/calendar/assistant-ghost.test.tsx](../../apps/web/src/features/calendar/assistant-ghost.test.tsx)
- [apps/web/src/features/calendar/assistant-ghost-layer.tsx](../../apps/web/src/features/calendar/assistant-ghost-layer.tsx)
- [apps/web/src/features/calendar/assistant-ghost.css](../../apps/web/src/features/calendar/assistant-ghost.css)
- [apps/web/src/features/calendar/assistant-preview.ts](../../apps/web/src/features/calendar/assistant-preview.ts)
- [apps/web/src/features/calendar/calendar-layout.ts](../../apps/web/src/features/calendar/calendar-layout.ts)
- [apps/web/src/features/calendar/time-map.tsx](../../apps/web/src/features/calendar/time-map.tsx)
- [apps/web/src/features/calendar/schedule-detail.tsx](../../apps/web/src/features/calendar/schedule-detail.tsx)
- [apps/web/src/features/calendar/schedule-detail.test.tsx](../../apps/web/src/features/calendar/schedule-detail.test.tsx)
- [apps/web/src/features/calendar/calendar-page.tsx](../../apps/web/src/features/calendar/calendar-page.tsx)
- [apps/web/src/features/energy/energy-page.tsx](../../apps/web/src/features/energy/energy-page.tsx)
- [apps/web/src/features/energy/energy-page.test.tsx](../../apps/web/src/features/energy/energy-page.test.tsx)
- [apps/web/src/features/team/team-page.tsx](../../apps/web/src/features/team/team-page.tsx)
- [apps/web/src/components/shell/workbench-shell.tsx](../../apps/web/src/components/shell/workbench-shell.tsx)
- [apps/web/src/features/assistant/proposal-card.tsx](../../apps/web/src/features/assistant/proposal-card.tsx)
- [apps/web/src/features/assistant/proposal-card.test.tsx](../../apps/web/src/features/assistant/proposal-card.test.tsx)

## Android（含生成契约）（25）

- [apps/android/README.md](../../apps/android/README.md)
- [apps/android/app/src/main/kotlin/app/shixu/app/MainActivity.kt](../../apps/android/app/src/main/kotlin/app/shixu/app/MainActivity.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/SessionBoundCallFactory.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/SessionBoundCallFactory.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/apis/AssistantApi.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/apis/AssistantApi.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantSendMessageRequest.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantSendMessageRequest.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantStreamEvent.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantStreamEvent.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantStreamPayload.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantStreamPayload.kt)
- [apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantUIContext.kt](../../apps/android/app/src/main/kotlin/app/shixu/core/network/generated/models/AssistantUIContext.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantHostNavigator.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantHostNavigator.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantLaunchBridge.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantLaunchBridge.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantRepository.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSheetContent.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSheetContent.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSseFrameReader.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantSseFrameReader.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantStreamClient.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantStreamClient.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/assistant/AssistantViewModel.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/capture/QuickCaptureActivity.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/capture/QuickCaptureActivity.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/energy/EnergyScreen.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/energy/EnergyScreen.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/schedule/CalendarControls.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/schedule/CalendarControls.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/schedule/CalendarScreen.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/schedule/CalendarScreen.kt)
- [apps/android/app/src/main/kotlin/app/shixu/feature/schedule/ScheduleEditorSheet.kt](../../apps/android/app/src/main/kotlin/app/shixu/feature/schedule/ScheduleEditorSheet.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantLaunchBridgeTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantLaunchBridgeTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantSseFrameReaderTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantSseFrameReaderTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantStreamClientTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantStreamClientTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantStreamingViewModelTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantStreamingViewModelTest.kt)
- [apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantViewModelTest.kt](../../apps/android/app/src/test/kotlin/app/shixu/feature/assistant/AssistantViewModelTest.kt)

## 双层代理与静态校验（3）

- [apps/web/nginx.conf](../../apps/web/nginx.conf)
- [deploy/nginx-host.conf.example](../../deploy/nginx-host.conf.example)
- [scripts/verify-deploy-config.test.mjs](../../scripts/verify-deploy-config.test.mjs)

## 文档（7）

- [docs/04-api-and-realtime-contracts.md](../../docs/04-api-and-realtime-contracts.md)
- [docs/05-client-web-and-android.md](../../docs/05-client-web-and-android.md)
- [docs/07-security-testing-and-delivery.md](../../docs/07-security-testing-and-delivery.md)
- [apps/web/DESIGN.md](../../apps/web/DESIGN.md)
- [docs/plans/2026-12-06-assistant-stream.md](../../docs/plans/2026-12-06-assistant-stream.md)
- [docs/plans/2026-12-06-assistant-stream-delivery.md](../../docs/plans/2026-12-06-assistant-stream-delivery.md)
- [docs/plans/2026-12-06-assistant-stream-files.md](../../docs/plans/2026-12-06-assistant-stream-files.md)

## 浏览器截图（生成产物）（20）

- [apps/web/.impeccable/review/assistant-stream-desktop.png](../../apps/web/.impeccable/review/assistant-stream-desktop.png)
- [apps/web/.impeccable/review/assistant-stream-mobile.png](../../apps/web/.impeccable/review/assistant-stream-mobile.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-mobile-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-edit-mobile-light.png](../../apps/web/.impeccable/review/assistant-ui-api-edit-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-api-list-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-mobile-dark.png](../../apps/web/.impeccable/review/assistant-ui-api-list-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-ui-api-list-mobile-light.png](../../apps/web/.impeccable/review/assistant-ui-api-list-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-desktop-dark.png](../../apps/web/.impeccable/review/assistant-ui-desktop-dark.png)
- [apps/web/.impeccable/review/assistant-ui-desktop-light.png](../../apps/web/.impeccable/review/assistant-ui-desktop-light.png)
- [apps/web/.impeccable/review/assistant-ui-mobile-dark.png](../../apps/web/.impeccable/review/assistant-ui-mobile-dark.png)
- [apps/web/.impeccable/review/assistant-ui-mobile-light.png](../../apps/web/.impeccable/review/assistant-ui-mobile-light.png)
- [apps/web/.impeccable/review/assistant-ui-wide-dark.png](../../apps/web/.impeccable/review/assistant-ui-wide-dark.png)
- [apps/web/.impeccable/review/assistant-ui-wide-light.png](../../apps/web/.impeccable/review/assistant-ui-wide-light.png)
- [apps/web/.impeccable/review/capture-desktop-dark.png](../../apps/web/.impeccable/review/capture-desktop-dark.png)
- [apps/web/.impeccable/review/capture-desktop-light.png](../../apps/web/.impeccable/review/capture-desktop-light.png)
- [apps/web/.impeccable/review/capture-mobile-dark.png](../../apps/web/.impeccable/review/capture-mobile-dark.png)
- [apps/web/.impeccable/review/capture-mobile-light.png](../../apps/web/.impeccable/review/capture-mobile-light.png)
