# Unified floating menus implementation plan

Goal: implement the supplied dropdown specification using existing dependencies and rc tokens.

Architecture: share fixed viewport positioning, motion definitions, dismiss handling and material styles. Select and editable ComboboxInput keep focus on their anchors; action popovers preserve their existing interactive content. Radix layers explicitly tolerate floating portals.

The user's supplied specification fixes the appearance, component APIs, migration scope and acceptance gates; execute this plan inline in the current checkout.

- [x] Add regression tests for select keyboard/mouse interaction, disabled inheritance, form submission, Drawer isolation and native-control removal; confirm failures before implementation.
- [x] Implement use-floating-position.ts, shared floating behavior/material, Select and ComboboxInput. Verify component tests.
- [x] Migrate all 31 native selects across the 15 specified files, plus the timezone datalist; explicitly reset meeting recommendations on select changes.
- [x] Upgrade Popover, AssistantPopover and DateTimeField; guard Radix outside events/Escape and workbench shortcuts.
- [x] Update unit/E2E interactions to select portal options and assert data-value; update design system section 5.
- [x] Run typecheck, production build and the full unit suite. Exercise desktop/390px, themes, palette/density preferences and accessibility fallbacks in browser tests; inspect the final diff.
