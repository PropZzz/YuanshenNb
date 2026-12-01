# Web 五项精修验收记录

日期：2026-12-01（Asia/Shanghai）。基准：`refactor/v2-rebuild @ 5445c80`。仅修改 `apps/web/`，未执行 git commit / git push。

## 五项核对

| 项目 | 实现与验收 |
| --- | --- |
| 连接胶囊 | 已连接绿、连接/重连琥珀、离线/服务异常红、游客/锁屏中性；状态 class 互斥。浅色重连点 #d97706，深色 #fbbf24；不增加持续动画。单测覆盖状态与优先级，构建版检查最终颜色和文字对比。 |
| 深色图例 | 日历使用青/蓝/亮绿，团队使用蓝/青/灰；相关会议/恢复/忙碌块色相同步。浅色样式保留。深色图例相对卡片对比均 ≥3，任意两色 RGB 距离 ≥50。 |
| 日历 CTA | `/calendar` 不渲染顶栏 mobile-quick-add，工具栏「新增日程」正常开启编辑器；其他页面快捷入口保留，已检查从精力页进入日历编辑器。 |
| 手机导航 | 5 项为专注、智能日历、精力、团队、我的；精力无障碍名称为「情绪与能量」。微任务在手机选中「我的」，桌面仍保留独立项及完整 9 项侧栏。360px/390px 双主题无折行、溢出或热区回归。 |
| 认证与基线 | 隐私提示改为「加密会话保护 · 生理与穿戴数据默认仅本人可见」；TSX 源码术语守卫增加 Argon2id、SHA-256。游客入口、居中玻璃效果、未登录零网络、暗色抽屉均保留，80 张视觉基线已刷新。 |

## 实跑命令与结果

工作目录：`G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web`。前四项按顺序执行，未放宽断言、等待时限、分包阈值或检测规则。

| 命令 | 退出码 | 实际结果 |
| --- | --- | --- |
| `npm run typecheck` | 0 | TypeScript 无错误。 |
| `npm run build` | 0 | 主入口 114.04 kB（gzip 39.65 kB），最大 JS 块 react 223.63 kB（gzip 69.40 kB）；无 >500 kB chunk 警告。 |
| `npm test` | 0 | 41 测试文件 / 308 用例全部通过，比 40 文件 / 297 用例基线增加 1 文件 / 11 用例。 |
| 下方完整 detector 命令 | 0 | 原样输出 `[]`。 |
| `npx playwright test e2e/mobile-accessibility.pw.ts e2e/guest-preview.pw.ts e2e/motion.pw.ts --workers=2` | 0 | 33 passed / 1 skipped，耗时 1.5m。原有 skip 仅用于桌面项目的手机底部抽屉手势用例；手机项目已运行通过。 |
| `node .impeccable/review/visual-qa.mjs` | 0 | 80 captures，overflow=[]，pageErrors=[]，fontChecks 6/6，authRequests=[]。 |
| `git diff --check`（仓库根目录） | 0 | 无空白错误。 |

```powershell
node "C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs" --json "G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src"
```

浏览器使用构建版：`npx vite preview --host 127.0.0.1 --port 4173 --strictPort`，环境为：

```powershell
$env:PLAYWRIGHT_CHROMIUM_EXECUTABLE="C:\Users\33827\AppData\Local\ms-playwright\chromium-1187\chrome-win\chrome.exe"
$env:E2E_BASE_URL="http://127.0.0.1:4173"
```

原始日志在同目录：`visual-refinement-typecheck.log`、`visual-refinement-build.log`、`visual-refinement-vitest.log`、`visual-refinement-playwright.log`、`visual-refinement-visual-qa.log`。

测试过程保留：新增定向测试先观察到 12 项失败，实现后 2 文件 / 12 用例通过。第一次完整浏览器运行 25 passed / 8 failed / 1 skipped；失败源于旧 mobile-accessibility fixture 缺少 computedAt，新增精力页导航让该不完整响应首次被完整渲染。按生成契约补齐时间和 drivers，加入 satisfies EnergyTodayResponse；没有修改应用时间逻辑或弱化断言。360px dark mobile 单例复测通过后，三套完整回归通过。初次失败日志保存在 `visual-refinement-playwright-initial.log`。

## 截图目检

已亲自查看本次刷新后的五张关键图：

- `desktop-light-auth-login.png`：游客按钮、自然中文隐私提示、居中玻璃浮层与背景模糊正常。
- `desktop-dark-auth-login.png`：上述元素在深色正常，隐私提示无算法术语。
- `mobile-dark-calendar.png`：仅工具栏有绿色新增按钮；底栏第三项「精力」；顶栏重连为琥珀；日历图例青/蓝/绿清晰。三色相对卡片对比分别约 9.33 / 8.10 / 12.36。
- `desktop-dark-energy.png`：顶栏琥珀重连点正确，胶囊文字对比约 8.48；桌面侧栏仍 9 项。
- `desktop-dark-team.png`：顶栏语义正确，图例蓝/青/灰清晰；相对卡片对比分别约 8.10 / 9.33 / 6.31。

本次五项未发现残留问题。另观察到既有精力页心境选择项的英文副文案（例如选中项 FOCUSED）在深色下偏暗，来自未改动的 `src/features/energy/mood-journal.css`；本次未扩大到该组件。视觉测试使用明确标注的只读 fixture，不代表生产账号或真实服务端联通验收。

已检查 `full-fidelity.pw.ts`、`migration.pw.ts` 的日历创建操作，均使用工具栏按钮。两者以及 `reference-layout.pw.ts` 本次未运行：它们依赖真实后端，本次未启动后端；reference-layout 还保留旧 `.auth-panel` 认证布局断言，未擅自改写。指定的三套 fixture 浏览器门禁均已实际运行。

## 改动文件

以下路径均位于 apps/web：

- 应用：`src/components/shell/workbench-shell.tsx`、`src/components/shell/shell.css`、`src/features/calendar/calendar.css`、`src/features/team/team-time-map.css`、`src/features/auth/auth-page.tsx`。
- 单元测试：新增 `src/components/shell/workbench-shell.test.tsx`，更新 `src/app.test.tsx`、`src/lib/interface-constraints.test.ts`。
- 浏览器测试：新增 `e2e/visual-refinement-checks.mjs`，更新 `e2e/mobile-accessibility.pw.ts`、`e2e/guest-preview.pw.ts`、`e2e/motion.pw.ts`。
- 视觉与文档：`.impeccable/review/visual-qa.mjs`、`.impeccable/review/visual-qa-report.json`、`.impeccable/review/2026-12-01-visual-refinement-plan.md`、本记录、`DESIGN.md`。
- 视觉基线：`.impeccable/review/` 下报告记录的全部 80 张 PNG。

源码与测试经过独立只读复核；fixture 修正也复核通过。预览地址为 http://127.0.0.1:4173/login，可点「以游客身份预览」浏览现有只读演示。
