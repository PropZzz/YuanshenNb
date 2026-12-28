import { revealCalendarTools } from "./calendar-tools";
import { expect, test, type Locator } from "@playwright/test";
import type { components } from "../src/api/schema";
import { assertVisualRefinement } from "./visual-refinement-checks.mjs";
import { emptyReviewSummary } from "../src/features/review/__fixtures__/summary";

async function touchTargets(locator: Locator) {
  // Visibility precedes the floating panel's scale animation settling. Keep the
  // 40px requirement, but allow the entrance animation to reach its final size.
  await expect.poll(async () => {
    const violations: string[] = [];
    for (const button of await locator.all()) {
      if (!await button.isVisible()) continue;
      const box = (await button.boundingBox())!;
      if (box.width < 40 || box.height < 40) violations.push(`${await button.getAttribute("aria-label") ?? await button.textContent()}: ${box.width} × ${box.height}`);
    }
    return violations;
  }, { message: "Visible touch targets reach at least 40px after entrance motion" }).toEqual([]);
}

for (const width of [390, 360]) for (const theme of ["light", "dark"]) {
  test(`${width}px ${theme}: frequent controls stay touchable without horizontal overflow`, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    const errors: string[] = [], writes: string[] = [];
    page.on("pageerror", error => errors.push(error.message));
    const user = { id: "touch-fixture", displayName: "热区验收", email: "touch@example.com", timezone: "Asia/Shanghai", themeMode: theme, createdAt: "2026-11-30T00:00:00Z", updatedAt: "2026-11-30T00:00:00Z" };
    await page.route("**/api/v1/**", async route => {
      const request = route.request(), url = new URL(request.url()), pathname = url.pathname;
      if (pathname.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "touch-fixture", user } });
      if (request.method() !== "GET") {
        if (!pathname.includes("/auth/")) writes.push(pathname);
        return route.fulfill({ status: 503, json: { detail: "只读测试环境不接受写入" } });
      }
      let body: unknown = {};
      if (pathname.endsWith("/health")) body = { ok: true, dbStatus: "up" };
      else if (pathname.endsWith("/auth/me")) body = user;
      else if (pathname.endsWith("/auth/preferences")) body = { userId: user.id, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false, updatedAt: null } satisfies components["schemas"]["UserPreferencesDTO"];
      else if (pathname.endsWith("/auth/sessions")) body = { items: [{ familyId: "00000000-0000-4000-8000-000000000001", deviceName: "当前手机浏览器", current: true, createdAt: user.createdAt, lastRefreshedAt: user.updatedAt, expiresAt: "2027-01-01T00:00:00Z" }, { familyId: "00000000-0000-4000-8000-000000000002", deviceName: "独立 App 测试设备", current: false, createdAt: user.createdAt, lastRefreshedAt: user.updatedAt, expiresAt: "2027-01-01T00:00:00Z" }] };
      else if (pathname.endsWith("/energy/profile")) body = { userId: user.id, chronotype: "balanced", workStartMinute: 540, workEndMinute: 1080, minRecoveryBufferMin: 15, preferredFocusWindows: [], updatedAt: user.updatedAt };
      else if (pathname.endsWith("/energy/today")) body = {
        localDay: url.searchParams.get("day")!, timezone: user.timezone, computedAt: "2026-12-01T01:00:00Z",
        score: 60, tier: "steady", dataFreshness: "baseline_only",
        drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 30, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "界面测试基线" },
        diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [],
      } satisfies components["schemas"]["EnergyTodayResponse"];
      else if (pathname.endsWith("/schedule/items")) body = { items: [] };
      else if (["/api/v1/goals", "/api/v1/microtasks", "/api/v1/mood/entries"].includes(pathname)) body = { items: [] };
      else if (pathname.endsWith("/rescue/history")) body = { snapshots: [] };
      else if (pathname.endsWith("/review/summary")) {
        const from = url.searchParams.get("from")!, to = url.searchParams.get("to")!;
        const summary = emptyReviewSummary(from, to);
        const point: components["schemas"]["ReviewEnergyDailyPoint"] = { localDay: from, score: 60, tier: "steady", dataFreshness: "baseline_only", computedAt: `${from}T01:00:00Z` };
        body = { ...summary, energy: { daily: [point], recordedDays: 1, averageScore: 60, peakDay: point, lowestDay: point }, focus: { totalFocusMinutes: 25, sessionCount: 1, streakDays: 1, accuracyRatio: null, daily: [{ localDay: from, focusMinutes: 25, sessionCount: 1 }], minutesByGoalId: {} } } satisfies components["schemas"]["ReviewSummaryResponse"];
      }
      else if (pathname.endsWith("/workspaces")) body = { workspaces: [] };
      return route.fulfill({ json: body });
    });
    for (const route of ["/calendar", "/focus", "/microtasks", "/review", "/diagnostics", "/profile", "/goals", "/bluetooth", "/integrations"]) {
      await page.goto(route);
      await expect(page.locator(".workbench-content .state-panel[role=status]")).toHaveCount(0);
      await page.evaluate(() => document.fonts.ready);
      if (route === "/profile") {
        await expect(page.getByRole("img", { name: "近 7 天精力", exact: true })).toBeVisible();
        await expect(page.getByRole("img", { name: "近 7 天实际专注时长", exact: true })).toBeVisible();
        await expect(page.getByRole("slider", { name: "默认专注时长滑块", exact: true })).toBeEnabled();
        await expect(page.getByRole("checkbox", { name: "专注时段免打扰", exact: true })).toBeEnabled();
        await touchTargets(page.locator(".focus-preferences-editor button, .profile-identity-actions button"));
        await page.getByRole("button", { name: "登录设备", exact: true }).click();
        const audit = page.getByRole("dialog", { name: "登录设备", exact: true });
        await expect(audit.getByText("独立 App 测试设备", { exact: true })).toBeVisible();
        await audit.getByRole("button", { name: /^停止此设备续期/ }).click();
        await touchTargets(audit.locator("button"));
        await expect(audit.getByText(/确认停止自动续期/)).toBeVisible();
        await audit.getByRole("button", { name: "保留登录", exact: true }).click();
        expect(await audit.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
        await page.keyboard.press("Escape"); await expect(audit).toHaveCount(0);
      }
      if (route === "/focus") {
        await page.getByRole("button", { name: "自定义专注", exact: true }).click();
        await expect(page.getByLabel("专注名称", { exact: true })).toBeVisible();
        await touchTargets(page.locator(".focus-custom-tools button"));
        await page.getByRole("button", { name: "取消", exact: true }).click();
      }
      if (route === "/integrations") {
        const integration = page.getByRole("dialog", { name: "日历与文本导入" });
        await integration.getByRole("button", { name: /ICS 日历/ }).click();
        await integration.getByLabel("导入日历或协同消息").fill("BEGIN:VCALENDAR\nVERSION:2.0\nBEGIN:VEVENT\nUID:touch-batch1\nDTSTART:20261205T150000\nDTEND:20261205T153000\nSUMMARY:手机 ICS 预览\nEND:VEVENT\nEND:VCALENDAR");
        await integration.getByRole("button", { name: "解析 ICS 文本", exact: true }).click();
        await expect(integration.getByRole("heading", { name: "已解析 1 条日程", exact: true })).toBeVisible();
        await touchTargets(integration.locator("button"));
        expect(await integration.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
        await page.keyboard.press("Escape"); await expect(integration).toHaveCount(0);
      }
      if (route === "/review") {
        await expect(page.getByText("平均精力", { exact: true })).toBeVisible();
        await expect(page.getByRole("img", { name: "周期精力走势", exact: true })).toBeVisible();
      }
      await expect(page.getByRole("main").getByRole("heading").first()).toBeVisible();
      if (route === "/diagnostics") await expect(page.getByText("尚未同步穿戴数据", { exact: true })).toBeVisible();
      for (const select of await page.locator("select:visible").all()) {
        await expect(select).toHaveCSS("background-repeat", "no-repeat");
        expect(await select.evaluate(node => getComputedStyle(node).backgroundPosition)).toBe("right 12px 50%");
        expect(await select.evaluate(node => getComputedStyle(node).backgroundImage)).toContain("data:image/svg+xml");
      }
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      await touchTargets(page.locator(".calendar-toolbar button, .legacy-page button, .workbench-topbar button:visible"));
      if (route === "/calendar") {
        await assertVisualRefinement(page, route, theme);
        await expect(page.locator(".mobile-quick-add")).toHaveCount(0);
        await expect(page.locator(".topbar-add")).toHaveCount(0);
        await page.keyboard.press("?");
        const shortcuts = page.getByRole("dialog", { name: "快捷键速查" });
        await expect(shortcuts).toHaveAttribute("data-motion-state", "open");
        await expect(shortcuts.getByText("全局导航与动作", { exact: true })).toBeVisible();
        await expect(shortcuts.getByText("对选中日程发起删除确认", { exact: true })).toBeVisible();
        const helpFits = await shortcuts.evaluate(node => ({ width: node.clientWidth, contentWidth: node.scrollWidth, pageWidth: document.documentElement.scrollWidth, viewport: innerWidth }));
        expect(helpFits.contentWidth).toBeLessThanOrEqual(helpFits.width);
        expect(helpFits.pageWidth).toBeLessThanOrEqual(helpFits.viewport);
        await page.screenshot({ path: `.impeccable/review/shortcuts-${width}-${theme}.png` });
        await page.keyboard.press("Escape"); await expect(shortcuts).toHaveCount(0);
        await page.getByRole("region", { name: "日历控制栏" }).getByRole("button", { name: "新增日程", exact: true }).click();
        const editor = page.getByRole("dialog", { name: "新增日程", exact: true });
        await expect(editor).toHaveAttribute("data-motion-state", "open");
        await page.keyboard.press("Escape"); await expect(editor).toHaveCount(0);
        await revealCalendarTools(page);
        await page.getByRole("button", { name: "选择跳转日期", exact: true }).click();
        const picker = page.getByRole("dialog", { name: "选择日期" });
        await expect(picker).toBeVisible();
        await touchTargets(picker.locator("button"));
        const rect = (await picker.boundingBox())!;
        expect(rect.x).toBeGreaterThanOrEqual(0); expect(rect.x + rect.width).toBeLessThanOrEqual(width);
        await page.keyboard.press("Escape");
      }
      await page.screenshot({ path: `.impeccable/review/wp3-${width}-${theme}-${route.slice(1)}.png`, fullPage: true });
    }
    const nav = page.getByRole("navigation", { name: "移动端导航" });
    await nav.getByRole("link", { name: "精力与心情", exact: true }).click();
    await expect(page).toHaveURL(/\/energy$/);
    await expect(nav.getByRole("link", { name: "精力与心情", exact: true })).toHaveAttribute("aria-current", "page");
    await expect(page.getByRole("heading", { name: "精力与心情" })).toBeVisible();
    // 穿戴同步属于数据来源详情，默认折叠以降低首屏信息密度。
    await page.getByText("查看数据与计算详情", { exact: true }).click();
    await expect(page.getByRole("heading", { name: "穿戴同步" })).toBeVisible();
    await expect(page.getByText("尚未同步穿戴数据", { exact: true })).toBeVisible();
    await assertVisualRefinement(page, "/energy", theme);
    await expect(page.locator(".mobile-quick-add")).toBeVisible();
    await page.locator(".mobile-quick-add").click();
    await expect(page).toHaveURL(/\/calendar\?new=1$/);
    const quickEditor = page.getByRole("dialog", { name: "新增日程", exact: true });
    await expect(quickEditor).toHaveAttribute("data-motion-state", "open");
    await page.keyboard.press("Escape"); await expect(quickEditor).toHaveCount(0);
    expect(writes).toEqual([]); expect(errors).toEqual([]);
  });
}
