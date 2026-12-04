import { expect, test, type Locator } from "@playwright/test";
import type { components } from "../src/api/schema";
import { assertVisualRefinement } from "./visual-refinement-checks.mjs";
import { emptyReviewSummary } from "../src/features/review/__fixtures__/summary";

async function touchTargets(locator: Locator, violations: string[]) {
  for (const button of await locator.all()) {
    if (!await button.isVisible()) continue;
    const box = (await button.boundingBox())!;
    if (box.width < 40 || box.height < 40) violations.push(`${await button.getAttribute("aria-label") ?? await button.textContent()}: ${box.width} × ${box.height}`);
  }
}

for (const width of [390, 360]) for (const theme of ["light", "dark"]) {
  test(`${width}px ${theme}: frequent controls stay touchable without horizontal overflow`, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    const errors: string[] = [], writes: string[] = [], violations: string[] = [];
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
        body = { ...summary, energy: { daily: [point], recordedDays: 1, averageScore: 60, peakDay: point, lowestDay: point } } satisfies components["schemas"]["ReviewSummaryResponse"];
      }
      else if (pathname.endsWith("/workspaces")) body = { workspaces: [] };
      return route.fulfill({ json: body });
    });
    for (const route of ["/calendar", "/microtasks", "/review", "/diagnostics"]) {
      await page.goto(route);
      await expect(page.locator(".workbench-content .state-panel[role=status]")).toHaveCount(0);
      await page.evaluate(() => document.fonts.ready);
      await expect(page.getByRole("main").getByRole("heading").first()).toBeVisible();
      if (route === "/review") {
        await expect(page.getByText("周期精力均值", { exact: true })).toBeVisible();
        await expect(page.getByRole("img", { name: "周期精力走势", exact: true })).toBeVisible();
      }
      if (route === "/diagnostics") await expect(page.getByText("尚未收到独立 App 穿戴同步", { exact: true })).toBeVisible();
      for (const select of await page.locator("select:visible").all()) {
        await expect(select).toHaveCSS("background-repeat", "no-repeat");
        expect(await select.evaluate(node => getComputedStyle(node).backgroundPosition)).toBe("right 12px 50%");
        expect(await select.evaluate(node => getComputedStyle(node).backgroundImage)).toContain("data:image/svg+xml");
      }
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      await touchTargets(page.locator(".calendar-toolbar button, .legacy-page button, .workbench-topbar button:visible"), violations);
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
        await page.locator(".calendar-toolbar-actions").getByRole("button", { name: "新增日程", exact: true }).click();
        const editor = page.getByRole("dialog", { name: "新增日程", exact: true });
        await expect(editor).toHaveAttribute("data-motion-state", "open");
        await page.keyboard.press("Escape"); await expect(editor).toHaveCount(0);
        await page.getByRole("button", { name: "选择跳转日期", exact: true }).click();
        const picker = page.getByRole("dialog", { name: "选择日期" });
        await expect(picker).toBeVisible();
        await touchTargets(picker.locator("button"), violations);
        const rect = (await picker.boundingBox())!;
        expect(rect.x).toBeGreaterThanOrEqual(0); expect(rect.x + rect.width).toBeLessThanOrEqual(width);
        await page.keyboard.press("Escape");
      }
      await page.screenshot({ path: `.impeccable/review/wp3-${width}-${theme}-${route.slice(1)}.png`, fullPage: true });
    }
    const nav = page.getByRole("navigation", { name: "移动端导航" });
    await nav.getByRole("link", { name: "情绪与能量", exact: true }).click();
    await expect(page).toHaveURL(/\/energy$/);
    await expect(nav.getByRole("link", { name: "情绪与能量", exact: true })).toHaveAttribute("aria-current", "page");
    await expect(page.getByRole("heading", { name: "情绪与能量追踪" })).toBeVisible();
    await expect(page.getByRole("heading", { name: "独立 App 穿戴同步通道" })).toBeVisible();
    await expect(page.getByText("尚未收到独立 App 穿戴同步", { exact: true })).toBeVisible();
    await assertVisualRefinement(page, "/energy", theme);
    await expect(page.locator(".mobile-quick-add")).toBeVisible();
    await page.locator(".mobile-quick-add").click();
    await expect(page).toHaveURL(/\/calendar\?new=1$/);
    const quickEditor = page.getByRole("dialog", { name: "新增日程", exact: true });
    await expect(quickEditor).toHaveAttribute("data-motion-state", "open");
    await page.keyboard.press("Escape"); await expect(quickEditor).toHaveCount(0);
    expect(violations).toEqual([]); expect(writes).toEqual([]); expect(errors).toEqual([]);
  });
}
