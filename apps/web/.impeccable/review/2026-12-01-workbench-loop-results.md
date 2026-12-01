# Web 桌面工作台效率与专注闭环验收

日期：2026-12-01（Asia/Shanghai）。分支：`refactor/v2-rebuild`；HEAD 仍为 `5445c80`。在上一轮五项视觉与移动端精修的未提交工作区上继续实现，未执行 reset、commit 或 push。所有本次修改均在 `apps/web/`。

## 三个模块

| 模块 | 核对结果 |
| --- | --- |
| A · 专注后台能力 | memo 化的 FocusTimer 独立更新标签页时间，倒计时归零显示完成标题；暂停、完成、账号切换和卸载恢复原标题。倒计时仅在同一 startedAt 从正数首次跨至零时响一次；初始零与正向心流不响。两段轻柔正弦音总长约 0.55 秒，播放结束释放资源，900ms 清理兜底覆盖 autoplay 悬挂。沉浸或运行时申请屏幕锁，回到可见时重取，停用与卸载释放，包含延迟成功/失败的竞争处理。 |
| B · 全局动作与速查 | 保留 15 项跳转命令及方向键/回车，增加主题、偏好、账户、游客退出、刷新与快捷键六类动作；搜索支持分组与关键词。游客外观只改当前预览，正式账户仅在线 PATCH 成功后更新会话/缓存，失败与离线显示真实错误，旧账户迟到响应不污染新会话。? 仅在无弹层、非编辑控件且非锁屏时打开速查；Esc 关闭。所有列出的快捷键均对应已有实现。弹层交接结束后恢复键盘焦点。 |
| C · 日历操作 | /calendar 同时隐藏 topbar-add 与 mobile-quick-add，/focus 恢复；工具栏新增入口保留。日程按钮 Delete/Backspace 只发起既有二次确认，保留日程不写入；团队会议保持禁用删除与团队页提示；救援推演不触发删除。Enter/空格保留原生按钮打开详情行为。确认状态按日程与抽屉生命周期清理。 |

未改动服务端、契约、Android 或部署配置；未增加前端排程/精力算法；九项桌面导航、五项移动导航与 legacy 模块保留。未修改分包阈值、检测规则、既有等待时限，也未放宽原有断言。

## 实跑门禁

除最后的 Git 检查在仓库根目录执行，其余工作目录均为 `G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web`。类型检查、构建、单测、检测器依次执行，再运行构建版浏览器回归。

| 命令 | 退出码 | 实际结果 |
| --- | --- | --- |
| `npm run typecheck` | 0 | TypeScript 无错误。 |
| `npm run build` | 0 | 主入口 index-BRIiEMB9.js 118.47 kB / gzip 41.07 kB；最大 JS 块 react-nvGG_eMd.js 223.63 kB / gzip 69.40 kB；无 >500 kB 分包警告。 |
| `npm test` | 0 | 43 个文件、361 个用例全部通过，较交接基线 41 文件/308 用例增加 2 文件/53 用例。 |
| 下方完整 detector 命令 | 0 | 原样输出 `[]`。 |
| `npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts --workers=2` | 0 | 35 passed / 1 skipped，耗时 1.7m；保留原有桌面项目手机底部抽屉手势 skip，手机项目对应测试通过。 |
| `node .impeccable/review/visual-qa.mjs` | 0 | 84 captures；overflow=[]；pageErrors=[]；字体 6/6；authRequests=[]。 |
| `git diff --check` | 0 | 无空白错误。 |

```powershell
node "C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs" --json "G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src"
```

浏览器使用 Vite 构建版与指定 Chromium：

```powershell
npx vite preview --host 127.0.0.1 --port 4173 --strictPort
$env:PLAYWRIGHT_CHROMIUM_EXECUTABLE="C:\Users\33827\AppData\Local\ms-playwright\chromium-1187\chrome-win\chrome.exe"
$env:E2E_BASE_URL="http://127.0.0.1:4173"
npx playwright test e2e/guest-preview.pw.ts e2e/mobile-accessibility.pw.ts e2e/motion.pw.ts --workers=2
node .impeccable/review/visual-qa.mjs
```

本次浏览器测试新增：游客通过命令切换外观与打开偏好；编辑框输入 ? 不误触；个人日程 Delete/Backspace 确认与取消；Enter/空格原生打开；360px/390px 双主题速查无横向溢出；普通动效和减少动效下偏好、速查、账户弹层关闭后的焦点返回。测试使用明确的游客演示样本与只读网络 fixture，未启动后端。

## 测试与复核记录

- 定向测试先观察到所需行为缺失的失败，再实现并转绿。最终专注相关 4 文件/46 用例、日历相关 5 文件/62 用例、壳层 1 文件/28 用例均通过；完整套件结果以上表为准。
- 独立复核发现并修复两项边界：命令面板向其他弹层交接时焦点丢失，以及防熄屏旧请求跨越后台/前台后迟到拒绝时漏重取。两项均增加了先红后绿的回归测试，并获独立复核确认。
- 首轮浏览器运行 31 passed / 4 failed / 1 skipped：新增提示关闭循环使用 all() 的动态序号，删除第一条提示后 nth(1) 等待超时。浏览器追踪确认后改为每次定位当前第一条提示，没有改动应用行为、删除断言或提高超时。桌面浅色游客单例复测 1 passed，再完整重跑得到 35 passed / 1 skipped。
- 已亲自目检本轮更新的 `desktop-calendar.png`、`desktop-dark-calendar.png`：顶栏无重复绿色新增按钮，工具栏唯一主入口保留；原有九项侧栏与深色图例正常。
- 已亲自目检 `shortcuts-360-dark.png`、`shortcuts-390-light.png`：标题、分组、按键与说明清晰，无横向溢出；内容可纵向滚动。

原始日志在本目录：`workbench-loop-typecheck.log`、`workbench-loop-build.log`、`workbench-loop-vitest.log`、`workbench-loop-detector.log`、`workbench-loop-playwright.log`、`workbench-loop-visual-qa.log`、`workbench-loop-diff-check.log`。首次浏览器失败日志保留为 `workbench-loop-playwright-initial.log`；定向复测日志为 `workbench-loop-guest-recheck.log`。壳层先红后绿记录为 `workbench-shell-red.log`、`workbench-command-focus-red.log` 与 `workbench-shell-green.log`。

## 本次改动与新增文件

以下路径均相对 `apps/web/`。上一轮既有改动继续保留，下面仅列本轮实际继续编辑或新增的文件。

应用源码：

- `src/features/focus/focus-timer.tsx`
- `src/features/focus/focus-page.tsx`
- `src/features/focus/focus-chime.ts`（新增）
- `src/features/focus/use-wake-lock.ts`（新增）
- `src/components/shell/workbench-shell.tsx`
- `src/components/shell/shell.css`
- `src/features/auth/auth-page.tsx`（仅为账户浮层增加可选焦点返回目标，保留上一轮隐私文案）
- `src/features/calendar/time-map.tsx`
- `src/features/calendar/calendar-page.tsx`
- `src/features/calendar/schedule-detail.tsx`

单元测试：

- `src/features/focus/focus-timer.test.tsx`（新增）
- `src/features/focus/focus-page.test.tsx`
- `src/features/focus/focus-calendar.test.tsx`
- `src/components/shell/workbench-shell.test.tsx`（继续扩展上一轮未提交文件）
- `src/features/calendar/calendar-keyboard.test.tsx`（新增）
- `src/features/calendar/schedule-detail.test.tsx`

浏览器、视觉与文档：

- `e2e/guest-preview.pw.ts`
- `e2e/mobile-accessibility.pw.ts`
- `e2e/motion.pw.ts`
- `e2e/visual-refinement-checks.mjs`（继续扩展上一轮未提交文件，同时验证两种顶栏新增入口）
- `.impeccable/review/visual-qa.mjs`
- `.impeccable/review/visual-qa-report.json`
- `DESIGN.md`
- `.impeccable/review/2026-12-01-workbench-loop-results.md`（本记录，新增）
- `.impeccable/review/` 下报告枚举的 84 张基线截图：保留并刷新原 80 张，新增 `desktop-shortcuts.png`、`desktop-dark-shortcuts.png`、`mobile-shortcuts.png`、`mobile-dark-shortcuts.png`。
- 窄屏补充截图：`shortcuts-360-light.png`、`shortcuts-360-dark.png`、`shortcuts-390-light.png`、`shortcuts-390-dark.png`。

Git HEAD 保持 `5445c80`，工作区中的上一轮五项精修与本轮改动均保持未提交状态；未执行 `git commit` 或 `git push`。
