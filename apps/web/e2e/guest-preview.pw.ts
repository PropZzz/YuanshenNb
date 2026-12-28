import { expect, test, type Page } from "@playwright/test";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { assertVisualRefinement } from "./visual-refinement-checks.mjs";

const output = path.resolve(".impeccable/review/guest-preview");
const readonly = "游客预览模式为只读体验，登录正式账号后可保存更改并同步至云端。";
async function ready(page: Page) {
  await expect(page.locator(".workbench-content .state-panel[role=status]")).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}
async function fits(page: Page) { expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true); }
const navigationHrefs: Record<string, string> = {
  "/calendar": "/calendar", "/energy": "/energy", "团队": "/team", "微任务": "/microtasks", "目标": "/goals",
  "智能复盘": "/review", "连接与设备": "/diagnostics", "我的": "/profile", "账户设置": "/settings",
  "蓝牙设备": "/bluetooth", "日历与文本导入": "/integrations",
};
async function visit(page: Page, route: string) {
  const href = navigationHrefs[route];
  if (!href) throw new Error(`未知访客预览导航：${route}`);
  await page.evaluate(path => { history.pushState({}, "", path); dispatchEvent(new PopStateEvent("popstate")); }, href);
  await ready(page);
}

for (const theme of ["light", "dark"] as const) {
  test(`guest ${theme}: zero-network core views, readonly writes, appearance, account modal and exit`, async ({ page }, info) => {
    await mkdir(output, { recursive: true });
    const network: string[] = [], sockets: string[] = [], errors: string[] = [];
    page.on("request", request => { if (new URL(request.url()).pathname.startsWith("/api/v1/")) network.push(`${request.method()} ${request.url()}`); });
    page.on("websocket", socket => { if (new URL(socket.url()).pathname.startsWith("/api/v1/")) sockets.push(socket.url()); });
    page.on("pageerror", error => errors.push(error.message));
    await page.route("**/api/v1/**", route => route.abort());
    await page.emulateMedia({ colorScheme: theme, reducedMotion: "reduce" });
    await page.goto("/login");
    await expect(page.getByRole("dialog", { name: "登录" })).toHaveAttribute("data-motion-state", "open");
    await expect(page.getByText("加密会话保护 · 生理与穿戴数据默认仅本人可见")).toBeVisible();
    await expect(page.getByRole("dialog")).not.toContainText("Argon2id");
    await assertVisualRefinement(page, "/login", theme, { locked: true });
    await page.evaluate(() => document.fonts.ready);
    expect(await page.locator(".auth-scrim").evaluate(node => getComputedStyle(node).backdropFilter)).toContain("blur(");
    await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-login.png`) });
    await page.getByRole("button", { name: "以游客身份预览" }).click();
    await expect(page).toHaveURL(/\/focus$/); await ready(page);
    await expect(page.getByRole("status", { name: "游客预览，示例数据只读" })).toBeVisible();
    await expect(page.getByText("示例日程和精力数据只读，随手记仅存本机。", { exact: true })).toBeVisible();
    await expect(page.getByRole("link", { name: "查看来源与节律曲线" })).toBeVisible();
    await expect(page.getByText("穿戴数据已同步", { exact: true })).toHaveCount(0);
    await page.keyboard.press("Control+k");
    let actionCenter = page.getByRole("dialog", { name: "全局命令" });
    await actionCenter.getByLabel("搜索命令").fill("theme");
    await actionCenter.getByRole("option").click();
    await expect(actionCenter).toHaveCount(0);
    await expect(page.locator("html")).toHaveClass(/dark/);
    await expect(page.getByText("已切换当前浏览外观（游客模式不保存到服务器）")).toBeVisible();
    await page.keyboard.press("Control+k");
    actionCenter = page.getByRole("dialog", { name: "全局命令" });
    await actionCenter.getByLabel("搜索命令").fill("打开偏好设置");
    await page.keyboard.press("?");
    await expect(page.getByRole("dialog", { name: "快捷键速查" })).toHaveCount(0);
    await actionCenter.getByLabel("搜索命令").fill("打开偏好设置");
    await page.keyboard.press("Enter");
    const actionPreferences = page.getByRole("dialog", { name: "偏好设置" });
    await expect(actionPreferences).toHaveAttribute("data-motion-state", "open");
    await page.keyboard.press("Escape"); await expect(actionPreferences).toHaveCount(0);
    const dismissToasts = page.getByRole("button", { name: "关闭提示", exact: true });
    while (await dismissToasts.count()) await dismissToasts.first().click();
    await page.getByRole("button", { name: "设置", exact: true }).click();
    const preferences = page.getByRole("dialog", { name: "偏好设置" });
    await preferences.getByRole("button", { name: theme === "dark" ? "深色模式" : "浅色模式", exact: true }).click();
    await expect(page.locator("html")).toHaveClass(theme === "dark" ? /dark/ : /^(?!.*dark)/);
    await expect(preferences.getByText("登录后即可保存更改，并在其他设备继续使用。", { exact: true })).toBeVisible();
    await preferences.getByRole("button", { name: "保存设置" }).click();
    await expect(preferences.getByText(readonly)).toBeVisible();
    await page.keyboard.press("Escape"); await expect(preferences).toHaveCount(0);
    await page.getByRole("button", { name: "关闭提示", exact: true }).click();
    await assertVisualRefinement(page, "/focus", theme, { guest: true });
    await fits(page); await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-focus.png`), fullPage: true });

    await visit(page, "/calendar");
    await assertVisualRefinement(page, "/calendar", theme, { guest: true });
    await page.getByRole("region", { name: "日历控制栏" }).getByRole("button", { name: "新增日程", exact: true }).click();
    const create = page.getByRole("dialog", { name: "新增日程", exact: true });
    await expect(create).toHaveAttribute("data-motion-state", "open");
    await page.keyboard.press("Escape"); await expect(create).toHaveCount(0);
    for (const view of ["周视图", "月视图", "甘特视图", "日视图"]) {
      const toolbar = page.getByRole("region", { name: "日历控制栏" });
      if (page.viewportSize()!.width <= 600) {
        const select = toolbar.getByRole("combobox", { name: "切换日历视图" });
        await select.click();
        await page.getByRole("option", { name: view, exact: true }).click();
        await expect(select).toHaveText(view);
      } else {
        await toolbar.getByRole("button", { name: view, exact: true }).click();
      }
      await expect(toolbar).toHaveAttribute("data-view", ({周视图:"week",月视图:"month",甘特视图:"gantt",日视图:"day"} as Record<string,string>)[view]);
      await fits(page);
    }
    const calendarEvent = page.locator(".map-event").first();
    for (const key of ["Delete", "Backspace"]) {
      await calendarEvent.focus(); await page.keyboard.press(key);
      const deleteDetail = page.getByRole("dialog", { name: "日程详情" });
      await expect(deleteDetail.getByRole("button", { name: "确认删除", exact: true })).toBeVisible();
      await deleteDetail.getByRole("button", { name: "保留日程", exact: true }).click();
      await expect(deleteDetail.getByRole("button", { name: "确认删除", exact: true })).toHaveCount(0);
      await page.keyboard.press("Escape"); await expect(deleteDetail).toHaveCount(0);
    }
    for (const key of ["Enter", "Space"]) {
      await calendarEvent.focus(); await page.keyboard.press(key);
      const nativeDetail = page.getByRole("dialog", { name: "日程详情" });
      await expect(nativeDetail.getByRole("button", { name: "删除日程", exact: true })).toBeVisible();
      await expect(nativeDetail.getByRole("button", { name: "确认删除", exact: true })).toHaveCount(0);
      await page.keyboard.press("Escape"); await expect(nativeDetail).toHaveCount(0);
    }
    await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-calendar.png`), fullPage: true });
    await page.evaluate(() => { history.pushState({}, "", "/schedule-detail?id=guest-item-1"); dispatchEvent(new PopStateEvent("popstate")); });
    const detail = page.getByRole("dialog", { name: "日程详情" }); await expect(detail).toBeVisible();
    await expect(detail.getByRole("heading", { name: "演示 · 深度专注" })).toBeVisible();
    await detail.getByRole("button", { name: "标记完成", exact: true }).click(); await expect(detail.getByText(readonly)).toBeVisible();
    await page.keyboard.press("Escape"); await expect(detail).toHaveCount(0);

    await page.evaluate(() => { history.pushState({}, "", "/calendar?rescue=1&trigger=wearable_fatigue"); dispatchEvent(new PopStateEvent("popstate")); });
    const rescue = page.getByRole("dialog", { name: "调整日程安排" });
    await rescue.getByRole("button", { name: "生成三套方案", exact: true }).click();
    const staging = page.getByRole("region", { name: "救援方案推演对比" }); await expect(staging).toBeVisible();
    await expect(staging.getByText(/游客演示方案 · 非服务端实时求解/).first()).toBeVisible();
    await staging.getByRole("button", { name: "确认调整日程" }).click();
    await expect(staging.getByText(readonly)).toBeVisible(); await staging.getByRole("button", { name: "保留原日程" }).click();

    await visit(page, "/energy");
    await assertVisualRefinement(page, "/energy", theme, { guest: true });
    await expect(page.getByRole("heading", { name: "精力与心情" })).toBeVisible();
    const ruler = page.getByRole("group", { name: "精力曲线交互标尺，使用左右方向键或指针滑动查看逐小时预测" });
    await ruler.focus(); await page.keyboard.press("ArrowRight"); await page.keyboard.press("End");
    await fits(page); await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-energy.png`), fullPage: true });
    await expect(page.getByText("游客示例 · 只读，以下不是你的个人记录", { exact: true })).toBeVisible();
    await page.getByRole("button", { name: "查看打卡详情" }).first().click();
    await expect(page.getByRole("dialog", { name: "心境打卡详情" })).toContainText("这是游客只读示例，未保存到你的云端账号。");
    await page.keyboard.press("Escape");

    await page.evaluate(() => { history.pushState({}, "", "/microtasks"); dispatchEvent(new PopStateEvent("popstate")); });
    await ready(page);
    await expect(page.getByRole("button", { name: "查看微任务：演示 · 整理阅读清单" })).toBeVisible();
    await page.getByRole("button", { name: "完成微任务：演示 · 整理阅读清单" }).click();
    await expect(page.getByText(readonly).first()).toBeVisible();
    await expect(page.getByRole("button", { name: "完成微任务：演示 · 整理阅读清单" })).toBeVisible();
    await fits(page); await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-microtasks.png`), fullPage: true });

    await page.evaluate(() => { history.pushState({}, "", "/goals"); dispatchEvent(new PopStateEvent("popstate")); });
    await ready(page);
    await expect(page.getByRole("heading", { name: "演示 · 准备周末阅读", exact: true })).toBeVisible();
    const milestone = page.getByRole("checkbox").first();
    await expect(milestone).toBeChecked();
    await page.getByText("演示 · 选一本书", { exact: true }).click();
    await expect(page.getByText(readonly).first()).toBeVisible();
    await expect(milestone).toBeChecked();
    await fits(page); await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-goals.png`), fullPage: true });

    await visit(page, "团队");
    await expect(page.getByRole("heading", { name: "游客预览 · 演示工作区" })).toBeVisible();
    await assertVisualRefinement(page, "/team", theme, { guest: true });
    for (const level of ["仅忙闲", "忙闲与精力等级", "共享日程标题"]) await expect(page.getByText(level, { exact: true }).first()).toBeVisible();
    await fits(page); await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-team.png`), fullPage: true });
    await page.getByRole("button", { name: "查找会议时间", exact: true }).click();
    const planner = page.getByRole("dialog", { name: "查找会议时间" });
    await planner.getByLabel("会议主题").fill("游客体验排会");
    await planner.getByRole("button", { name: "查找合适时段" }).click();
    await expect(planner.getByText(/游客演示方案 · 非服务端实时求解/).first()).toBeVisible();
    await planner.getByRole("button", { name: "预览并确认" }).first().click();
    const confirmation = page.getByRole("dialog", { name: "确认这个会议窗口？" });
    await confirmation.getByRole("button", { name: "确认创建会议" }).click(); await expect(confirmation.getByText(readonly)).toBeVisible();
    await page.keyboard.press("Escape"); await page.keyboard.press("Escape"); await expect(page.locator('[role="dialog"]:not([aria-modal="false"])')).toHaveCount(0);

    for (const [label, route] of [["微任务", "/microtasks"], ["目标", "/goals"], ["智能复盘", "/review"], ["连接与设备", "/diagnostics"], ["我的", "/profile"], ["账户设置", "/settings"], ["蓝牙设备", "/bluetooth"], ["日历与文本导入", "/integrations"]]) {
      await visit(page, label); await expect(page).toHaveURL(new RegExp(`${route}$`)); await fits(page);
      if (route === "/review") {
        await expect(page.getByText("平均精力", { exact: true })).toBeVisible();
        await expect(page.getByRole("img", { name: "周期精力走势", exact: true })).toBeVisible();
        await page.getByRole("button", { name: "月复盘", exact: true }).click(); await ready(page);
        await page.getByRole("button", { name: "上个周期", exact: true }).click(); await ready(page); await fits(page);
        await page.getByRole("button", { name: "当前月", exact: true }).click(); await ready(page);
        await page.getByRole("button", { name: "周复盘", exact: true }).click(); await ready(page);
      }
      if (route === "/diagnostics") await expect(page.getByText("尚未同步穿戴数据", { exact: true })).toBeVisible();
      if (route === "/profile") {
        await expect(page.getByRole("img", { name: "近 7 天精力", exact: true })).toBeVisible();
        for (const [label, filename] of [["导出周报", "时序周报-"], ["导出账户数据", "时序账户副本-"]]) {
          const downloaded = page.waitForEvent("download");
          await page.getByRole("button", { name: label, exact: true }).click();
          expect((await downloaded).suggestedFilename()).toContain(filename);
        }
        await page.getByRole("button", { name: "登录设备", exact: true }).click();
        const audit = page.getByRole("dialog", { name: "登录设备", exact: true });
        await expect(audit.getByText("当前演示会话", { exact: true }).first()).toBeVisible();
        await expect(audit.getByRole("button", { name: /^停止此设备续期/ })).toHaveCount(0);
        await fits(page); await page.keyboard.press("Escape"); await expect(audit).toHaveCount(0);
      }
      if (route === "/integrations") {
        const integration = page.getByRole("dialog", { name: "日历与文本导入" });
        await expect(integration).toBeVisible();
        await integration.getByRole("button", { name: /ICS 日历/ }).click();
        await integration.getByLabel("导入日历或协同消息").fill("BEGIN:VCALENDAR\nVERSION:2.0\nBEGIN:VEVENT\nUID:guest-batch1\nDTSTART:20261205T150000\nDTEND:20261205T153000\nSUMMARY:游客 ICS 预览\nEND:VEVENT\nEND:VCALENDAR");
        await integration.getByRole("button", { name: "解析 ICS 文本", exact: true }).click();
        await expect(integration.getByRole("heading", { name: "已解析 1 条日程", exact: true })).toBeVisible();
        await integration.getByRole("button", { name: "确认导入选中日程（1 条）", exact: true }).click();
        await expect(integration.getByText(readonly).first()).toBeVisible(); await fits(page);
        await page.keyboard.press("Escape"); await expect(page.locator('[role="dialog"]:not([aria-modal="false"])')).toHaveCount(0);
      }
      await expect(page.getByRole("main").getByRole("heading").first()).toBeVisible();
    }

    await page.keyboard.press("Control+k"); const commands = page.getByRole("dialog", { name: "全局命令" }); await expect(commands).toBeVisible();
    await commands.getByLabel("搜索命令").fill("专注"); await page.keyboard.press("Enter"); await expect(page).toHaveURL(/\/focus$/);
    await page.getByRole("button", { name: "登录或注册", exact: true }).click();
    const auth = page.getByRole("dialog", { name: "登录正式账号" }); await expect(auth).toBeVisible();
    await expect(auth.getByRole("button", { name: "以游客身份预览" })).toHaveCount(0);
    await auth.getByRole("button", { name: "注册", exact: true }).click(); await expect(auth.getByLabel("确认密码", { exact: true })).toBeVisible();
    await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-account-modal.png`) });
    await page.keyboard.press("Escape"); await expect(auth).toHaveCount(0); await expect(page).toHaveURL(/\/focus$/);
    await page.reload(); await ready(page); await expect(page.getByRole("status", { name: "游客预览，示例数据只读" })).toBeVisible();
    await page.getByRole("button", { name: "退出预览" }).click(); await expect(page).toHaveURL(/\/login$/);
    expect(await page.evaluate(() => sessionStorage.getItem("shixu:guest-preview"))).toBeNull();
    await expect(page.getByRole("button", { name: "以游客身份预览" })).toBeVisible();
    expect(network).toEqual([]); expect(sockets).toEqual([]); expect(errors).toEqual([]);
    await writeFile(path.join(output, `${info.project.name}-${theme}-report.json`), JSON.stringify({ network, sockets, errors, theme, project: info.project.name }, null, 2));
  });
}
