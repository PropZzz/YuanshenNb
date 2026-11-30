# 游客只读预览验收记录

日期：2026-11-30（Asia/Shanghai）。全部改动仅位于 apps/web；保留先前未提交的 WP1–WP4 改动，未提交或推送。

## 已实现

- 在冷启动登录/注册玻璃卡片提供「以游客身份预览」，保留安全返回路径，默认进入 /focus。
- 增加 guest 会话，使用标签页 sessionStorage 标记；刷新恢复游客时不请求 auth/refresh。正式登录、退出与清理状态均移除标记。
- 统一 fetch 传输层返回符合生成类型的本地演示响应；全部页面持续标注「游客预览演示样本」，精力 dataFreshness/primarySource 均为 replay_demo。
- 提供当前本地日的精力曲线、保护窗、4 条日程、均衡节律、演示工作区、3 档成员投影和会议；未知读取路由在本地返回错误，不回落到网络。
- 救援和排会只返回固定演示比较方案，明确标注「游客演示方案 · 非服务端实时求解」，不依据输入运行排程或精力算法。
- 真实写入统一返回 403 application/problem+json，code 为 GUEST_PREVIEW_READONLY。游客退出接口在本地返回 204。
- 顶栏游客徽标、主区提示条、正式账号可关闭认证层、退出预览按钮；主题抽屉只在当前页面会话临时预览，账号保存请求仍被只读拦截。
- 沿用按 identity 重建的 QueryClient 与 clear 清理，保留桌面 9 项/手机 5 项导航及既有视图交互。

## 身份与隐私检查

- 游客不获取 WS ticket、不建立 WebSocket。
- busy_only 的槽位全部折叠为 busy，无标题与精力桶；其他两档仅返回授权字段，所有团队响应无原始生理数据。
- 关闭、卸载或切换认证模式会取消认证请求；迟到的成功响应不能覆盖退出后的身份。
- sessionEpoch 区分显式身份切换与自动令牌轮换：跨账号/同账号重新登录后的旧请求不能刷新或重试写入；同一会话晚到的 401 可复用已刷新令牌，仅刷新一次。
- 以上边界均先复现为失败测试，再修复通过；独立只读复核未发现遗留重要问题。
- 修复生产 CSS 优化中兼容声明顺序导致标准 backdrop-filter 丢失的问题；浏览器断言登录遮罩仍具有 blur，保留降低透明度与减少动效偏好的降级。

## 强制门禁：全部实测通过

工作目录：G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web

| 命令 | 退出码 | 真实结果 |
| --- | --- | --- |
| npm run typecheck | 0 | 无类型错误 |
| npm run build | 0 | 主入口 113.72 kB，最大分包 223.63 kB，无 >500 kB 分包警告 |
| npm test | 0 | 39 个文件 / 296 个用例通过；相比任务前 37 / 254 增加 2 文件 / 42 用例 |
| 指定 Gemini 路径的 detect.mjs --json src | 0 | [] |

检测器的完整执行命令：

```powershell
node "C:\Users\33827\.gemini\config\skills\impeccable\scripts\detect.mjs" --json "G:\study\c.C++\cproject\.dart\lib\Ruanchuang-main\apps\web\src"
```

最终全量单测独立执行，耗时 71.92 秒；未修改既有断言或既有测试时限。此前与浏览器并发运行时出现一条既有测试的 5 秒超时，独立完整复跑后 296 例全部通过。

日志：guest-preview-typecheck.log、guest-preview-build.log、guest-preview-vitest.log、guest-preview-detector.log。

## 浏览器验收

对构建版服务执行：

```powershell
$env:E2E_BASE_URL="http://127.0.0.1:4173"
$env:PLAYWRIGHT_CHROMIUM_EXECUTABLE="C:\Users\33827\AppData\Local\ms-playwright\chromium-1187\chrome-win\chrome.exe"
npx playwright test e2e/guest-preview.pw.ts e2e/motion.pw.ts --workers=2
```

- 25 通过 / 1 原有平台跳过，退出码 0。其中游客预览 4/4 通过；原有 motion 21 通过，桌面项目原本跳过的手机拖拽手势用例保持不变。
- 游客矩阵：桌面 1440×1000、手机 390×844，均覆盖浅/深色。
- 覆盖四个核心视图、日/周/月/甘特切换、日程详情及只读修改、曲线键盘交互、救援幽灵时间轴与禁止应用、排会比较与禁止确认、其他全部菜单页面、命令面板、登录/注册浮层取消、刷新恢复与退出。
- 每一组合的真实 API 请求数 0、WebSocket 连接数 0、页面异常数 0；横向溢出检查通过。
- 使用构建版验证全部 WebSocket 为零，避免将开发服务器自身 HMR 连接混入业务验收。
- 24 张截图及 4 份零请求报告保存在 guest-preview/；最终人工查看桌面登录玻璃浮层与手机深色日历，未发现新增布局缺陷。

## 环境限制

本地 127.0.0.1:8080 后端健康检查连接被拒绝，详见 guest-preview-backend-preflight.json。因此没有声称正式账号的真实后端注册/写入联调成功，也未运行依赖真实后端的 full-fidelity.pw.ts；其游客入口断言已同步。正式登录、游客缓存清理与令牌竞态使用明确隔离的单元测试响应验证，游客浏览器验收直接使用产品内的本地演示传输层，不使用后端 fixture。
