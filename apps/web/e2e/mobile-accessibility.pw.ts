import { expect, test, type Locator } from "@playwright/test";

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
      else if (pathname.endsWith("/energy/today")) body = { localDay: url.searchParams.get("day"), timezone: user.timezone, score: 60, tier: "steady", dataFreshness: "baseline_only", drivers: { summary: "界面测试基线" }, diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [] };
      else if (pathname.endsWith("/schedule/items")) body = { items: [] };
      else if (pathname.endsWith("/rescue/history")) body = { snapshots: [] };
      else if (pathname.endsWith("/workspaces")) body = { workspaces: [] };
      return route.fulfill({ json: body });
    });
    for (const route of ["/calendar", "/microtasks", "/review", "/diagnostics"]) {
      await page.goto(route);
      await expect(page.locator(".workbench-content .state-panel[role=status]")).toHaveCount(0);
      await page.evaluate(() => document.fonts.ready);
      await expect(page.getByRole("main").getByRole("heading").first()).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      await touchTargets(page.locator(".calendar-toolbar button, .legacy-page button, .workbench-topbar button:visible"), violations);
      if (route === "/calendar") {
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
    expect(violations).toEqual([]); expect(writes).toEqual([]); expect(errors).toEqual([]);
  });
}
