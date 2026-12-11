# Android V2 UI implementation

The supplied V2 specification and six reference boards define the approved visual direction: porcelain light surfaces, pine teal hero cards, obsidian dark surfaces, left aligned tabular numerals and linear precision rulers. Reference values are visual examples only; runtime content comes from existing UI state.

## Scope and sequence

- [x] Theme and shared surfaces: exact light/dark tokens, hero content colors, minimum touch targets, quiet dividers and existing dock springs.
- [x] Focus: replace the spherical lens with a task selector, animated timer digits, minute ruler, low amplitude wave strip and start/pause/complete actions; consolidate upcoming tasks and remove duplicate clearance. Preserve scheduled auto start UI.
- [x] Calendar and rescue: compact toolbar, a single scrolling day track, real energy rails and current time, compact overload action; expandable strategy comparisons with honest old/new values and fixed apply action.
- [x] Energy and review: segmented score ruler, scrubbed hourly curve, factor contribution bars, completion blocks and selected day bar chart with real summary metrics.
- [x] Team and assistant: real availability hero, privacy scoped member grid and invite copy; sheet header, messages and proposal comparisons.
- [x] Settings and auth: identity/theme first, immediate reminder choices, grouped editors; labeled sign in fields and rhythm brand.
- [x] Verification: compileDebugKotlin, testDebugUnitTest, forbidden indicator/contract change checks, device availability and visual evidence when runnable.

## Boundaries

Only Compose UI, theme, shared visual components and pure presentation helpers change. Preserve all pre-existing uncommitted work. No edits to contracts, services, network APIs/DTOs, database, repositories or ViewModel state flows. Missing data stays missing. All animation paths respect reduced motion.

## Baseline

2026-12-11: compileDebugKotlin and testDebugUnitTest both succeeded before UI edits. No Android device was connected to adb at the initial check.

## Verification evidence

- Standard Gradle gate (without init script): compileDebugKotlin, testDebugUnitTest and assembleDebug succeeded. 192 tests across 39 suites; zero failures, errors or skips.
- Scope audit: all 427 protected tracked files match their task-start SHA-256 hashes. Existing user modifications to contracts, server and business layers were preserved.
- Source scan: no LiquidFocusLens, drawArc, sweepGradient or prismEdge=true remains in app UI, and no explicit font size below 10.5sp was found.
- Native Compose renders use a separate optional test-only harness in apps/android/visual-tests. Fixtures never enter production UI. Component review resolved proportional ruler label positions and default reminder pill wrapping.
- The reproducible optional suite passed all 19 native component/interaction checks with no failures, errors or skips, producing 17 captures. Its XML is preserved as native-checks.xml. A subsequent unmodified standard build again passed all 192 tests across 39 suites and assembled the debug APK; the opt-in visual suite is absent from standard test discovery.
- Code review findings resolved: saved free-focus selection per account, workspace provenance for team recommendations, 200% timer font fitting, explicit reduced-motion navigation/week-calendar fallback.
- Visual scope limitation: no attached Android device or installed emulator. Component renders do not establish full-screen pixel equality, populated team recommendation layout, full dock/navigation behavior, animated frames or keyboard handling.
- Deliverables: apps/android/app/build/outputs/apk/debug/app-debug.apk and apps/android/build/reports/v2-ui/.
