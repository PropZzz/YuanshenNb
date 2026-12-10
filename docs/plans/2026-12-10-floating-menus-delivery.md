# Web unified floating menus — 2026-12-10

Implemented the supplied dropdown specification in `apps/web/` using the existing React, Motion, Lucide and Radix installation. No npm dependency/lockfile, backend or OpenAPI changes.

## Implementation

- Replaced all 31 native select occurrences across the 15 specified source files. Replaced the timezone datalist with a freely editable, filtered ComboboxInput. Production-source scanning rejects any new native select/datalist.
- Added fixed viewport positioning with 12px safe edges, horizontal clamping, preferred-side collision flipping, transform origins, RAF-throttled resize/capture-scroll updates, visual viewport handling and hidden-anchor dismissal. Modal date/time panels remain visible during viewport resizing and are independently constrained to the available height.
- Shared porcelain material follows rc tokens, light/dark themes, gray/jade preferences, compact density and 390px touch sizes. Three accessibility media preferences remove motion/transparency and strengthen outlines. Fractional 1.5px borders are verified against Chromium's rendering of an identical reference border because Chromium rounds CSS border widths to layout pixels.
- Select keeps native labelled button focus, aria-activedescendant, disabled-option skipping, Home/End, arrows, Enter/Space, Escape, Tab and typeahead. Named hidden inputs preserve uncontrolled FormData, reset and fieldset inheritance. Meeting duration/load/member edits explicitly invalidate recommendations.
- All floating panels register with the existing Radix `useFocusScopeBranch` registry. This permits parent-modal focus and wheel/touch scrolling without adding a second focus trap. Outside-event guards tolerate floating descendants; window-capture Escape closes only the topmost live menu. Exit animations immediately mark panels inert and noninteractive.
- Calendar filters focus their first control; assistant menus preserve menu roles, arrow navigation, editable session titles and top-opening add-content actions. Date/time pickers share the material and anchored reduced-motion-aware spring.
- Updated unit/E2E interactions, global shortcut guards, the design-system standard and Web DESIGN.md.

## Verification

- `npm run typecheck`: passed.
- `npm run build`: passed; no 500kB chunk warning.
- `npm test`: 79 files / 807 tests passed, zero skipped.
- Mechanical UI detector: no findings on the shared controls and floating UI.
- Production-preview Chrome browser regression: shared floating suite 12 passed (39.4s), assistant 6 passed, quick capture 4 passed, calendar selection 8 passed with 2 pre-existing device-specific cases excluded by their original conditions. The shared floating suite covers desktop/390px scenarios across light/dark, gray/jade and compact preferences, actual wheel scrolling through the year list, current-year centering, menu-only Escape, arbitrary timezone entry, mobile session rename, top-opening assistant add menu and all three accessibility fallbacks.
- Inspected representative desktop/mobile screenshots for menu geometry, year-list alignment and assistant overlays. New evidence is under `.appdata/qa/floating-menus/`; production traces are under `.appdata/qa/dropdown-production-results/`.

## Environment-limited integration checks

`calendar-import-auto.pw.ts` and `toast-dialog.pw.ts` were attempted with local Chrome. Their real-account setup calls received HTTP 500 from `/api/v1/auth/register`, before dropdown interaction. These integration scenarios were not counted as passed or replaced with weaker assertions. Import workbook and rescue unit regressions pass; fixture-backed capture/rescue handoff browser checks pass. No backend changes were made to work around the unavailable account setup.

The environment lacks Playwright's bundled Chromium; browser runs used the existing `C:\Program Files\Google\Chrome\Application\chrome.exe` through the supported `PLAYWRIGHT_CHROMIUM_EXECUTABLE` setting. Production browser checks use `E2E_BASE_URL=http://127.0.0.1:4173` to avoid development live reload during screenshot capture.

An initial concurrent production run had one mobile dark/jade scenario time out before the application rendered (blank-page screenshot, before any dropdown interaction); its unchanged isolated rerun passed. The shared floating suite was then rerun serially to confirm the full matrix. No timeout or functional assertion was relaxed.

During branch submission, cloud mobile accessibility checks and a local isolated rerun reproduced a timing issue: a newly visible date panel was still scaling toward its final size, so nominal 40px controls were measured at roughly 39.9px. The touch-target helper now polls the rendered bounds until every visible control meets the unchanged 40px threshold, using the existing expectation timeout. It still fails if controls remain too small; no production dimensions or motion were changed for this correction.
