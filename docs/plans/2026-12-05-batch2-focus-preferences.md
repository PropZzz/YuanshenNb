# Batch 2 Focus and Preferences Implementation Plan

> **For agentic workers:** Use subagent-driven-development for the independent server and Web units; the coordinator owns integration and final gates. User has supplied the implementation design and explicitly prohibited commits and pushes.

**Goal:** Persist measured focus segments, serve truthful review statistics, save cloud workbench preferences, and issue browser reminders only after an explicit permission gesture.

**Architecture:** Add migration 0005 and protected Huma resources before generating Web types. Record uninterrupted running segments with an immutable retry payload and idempotency key; restarting after a pause creates a new segment. TanStack Query owns cloud preferences and statistics; the memory timer owns running state. A shell-level reminder coordinator continues across route navigation and never requests permission automatically.

**Tech Stack:** Go / Huma / pgx / PostgreSQL 16; React / TanStack Query / Zustand; existing Vite, Vitest and Playwright.

## Baseline and decisions

Batch 1 is the verified, uncommitted working-tree baseline at HEAD `11c5f1d`. Its 96 changed / untracked files are copied under `.appdata/qa/batch2-start-state` with hashes in `batch2-original-state.json`. Keep prior behavior and untouched files. No Android changes; no commit/push.

Focus list filters and review focus dates use the session's local **startedAt date**, explicitly documented for sessions crossing midnight. Duration is measured running seconds and cannot exceed its wall-clock interval. Review totals, daily points, goal minutes and accuracy describe the requested period. Streak is consecutive recorded local dates ending at `to`, including earlier history as needed. Profile and goals visibly identify the statistics period rather than presenting a partial period as lifetime totals.

POST returns the original record for same-user / same-key identical payloads; a reused key with a different payload yields 409. Validate linked objects in SQL under the current user. Missing preferences return exact safe defaults. PUT replaces all preference fields, validated to the supplied ranges. Browser authorization and cloud preference are separate: only a user enabling the browser reminder can call `requestPermission`; unsupported / denied permission never appears enabled.

## Task 1 — Server contract, migration and persistence

Files: `services/server/migrations/0005_focus_sessions_and_preferences.sql`, new focused API / adapter / service files, `internal/review/*`, runtime composition and tests, `contracts/openapi.json`, generated `apps/web/src/api/schema.d.ts`.

- [x] Write and run failing contract / real PG tests for four protected operations, defaults and UPSERT, duplicate / conflicting idempotency keys, foreign linked objects, invalid duration / filters, timezone and DST streaks, empty aggregates and per-user WS delivery.
- [x] Implement the supplied two tables with Up / Down and indexes / updated-at trigger. Keep migrations 0001–0004 unchanged.
- [x] Implement GET/POST focus and GET/PUT preferences, user locks / scoped linkage validation and safe errors; expand `planning.updated` scopes to `focus` and `preferences`, publish only after commit and only for a new successful mutation.
- [x] Add review `focus` aggregates to the existing read-only repeatable-read transaction, with nullable accuracy and real dates only.
- [x] Export OpenAPI, run `npm run gen:api`, announce exact generated DTO names to Web implementers. Run focused normal / race tests.

## Task 2 — Preference editing and notification coordinator

Files: new `features/settings/user-preferences.ts`, preference editor / notification controls, `preferences-drawer.tsx`, new `use-browser-notifications.ts`, shell wiring and `api/use-realtime.ts`.

- [x] Write failing tests for cloud preference read/write, limits, failed save retaining input, account change isolation, denied / unsupported notifications, explicit-only permission requests and guest zero-network behavior.
- [x] Use generated preference types and owner+epoch query keys; edits save full valid DTO payloads, and visible failures retain editable values.
- [x] Mount schedule reminders once in the workbench, use actual schedule reminder times, deduplicate per account / item / occurrence, clear pending work on logout and preference changes. Never send obsolete reminders for completed / cancelled schedules. Show page-open/background limitations.
- [x] Emit countdown completion once per work cycle when enabled and permission already granted; pause/resume uses separate recording keys while retaining the cycle ID. Quiet focus suppresses nonurgent realtime Toasts while retaining overload banners and cache invalidation.
- [x] Run targeted tests, typecheck and detector for owned UI.

## Task 3 — Focus recording

Files: `features/focus/focus-session.ts`, new recorder / queries and custom focus controls, `focus-page.tsx`, timer and boundary integration tests.

- [x] Write failing tests for exact measured seconds, pause/resume excluding paused time, complete>0 / pause>=60 threshold, stable key across failure / duplicate clicks, new key for next segment, account changes / stale responses, guest skip and countdown notification once.
- [x] Read generated cloud preferences and use default focus duration for unassociated custom sessions. Preserve existing calendar pin / rollover behavior; offer custom focus when no schedule is selected.
- [x] Freeze a run's payload and key before sending; preserve failed pending records for deliberate retry and never submit them under another identity. Persist on eligible pause / finish and invalidate focus/review. Use the existing schedule completion operation separately and truthfully.
- [x] Connect focus and break preferences with an explicit work/rest flow; automatic next focus only after a completed rest and while the same account has opted in. Rest time is never saved as focus.
- [x] Run focus/calendar/timer regression tests.

## Task 4 — Statistics, guest, exports, docs and deployment verifier

Coordinator-owned files: profile statistics and charts, legacy review/goals, guest API and shared fixtures, exports, E2E / visual harness, docs01/04/05/07 and App guide, `scripts/verify-deploy-config.mjs` plus its tests.

- [x] Add tests before replacing placeholder metrics with review focus fields, real bars / energy curve, honest empty accuracy and goal-linked minutes; show period labels.
- [x] Add local guest focus / preference resources and summary demonstration fields; local writes remain 403 without permission prompts or fetch/WS.
- [x] Keep Batch 1 export scope explicit and include newly available preference / focus data only if it can be collected completely within a stated bounded period; otherwise state exclusions clearly.
- [x] Update deployment verifier test to reject missing 0005 and retain existing deployment assertions. Update actual verifier to require 0001–0005.
- [x] Document requests, idempotency conflict behavior, timing / streak attribution, preference defaults / ranges, notification permission and browser lifetime limitations.

## Task 5 — Review and final gates

- [x] Independent read-only spec review, then quality review; fix confirmed issues with regressions.
- [x] Start isolated PG16 and validate full migration Up, 0005 Down / Up, then `go vet ./...`, `go test -count=1 ./...`, `go test -race -count=1 ./...` with real database.
- [x] Re-export OpenAPI and regenerate schema, compare hashes for no changes.
- [x] Sequential `npm run typecheck`, `npm run build` (no >500 kB warnings), `npm test`; run exact required detector for `apps/web/src` and require `[]`.
- [x] Build preview / Chromium: `npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts e2e/focus-preferences.pw.ts --workers=2`; refresh key visual screenshots and inspect desktop/mobile light/dark.
- [x] Check `git diff --check`, unchanged HEAD, no Android edits, unrelated baseline hashes; stop only task-owned test processes. Save acceptance evidence and report actual counts / limitations.
