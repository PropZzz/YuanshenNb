import { expect, test, type Page } from "@playwright/test";

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime(new Date("2026-12-23T09:30:00+08:00"));
});

async function preview(page: Page, route: string) {
  await page.addInitScript(() => sessionStorage.setItem("shixu:guest-preview", "1"));
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto(route);
  await expect(page.locator(".guest-preview-banner")).toBeVisible();
  await expect(page.getByText("正在载入工作视图", { exact: true })).toHaveCount(0);
}

test("calendar keeps the time map in its wide primary column", async ({ page }, info) => {
  test.skip(info.project.name !== "desktop");
  await page.setViewportSize({ width: 1440, height: 900 });
  await preview(page, "/calendar");
  await expect(page.locator(".calendar-map-column")).toBeVisible();
  const map = (await page.locator(".calendar-map-column").boundingBox())!;
  const rail = (await page.locator(".rescue-sidebar").boundingBox())!;
  expect(map.width).toBeGreaterThan(800);
  expect(rail.width).toBeLessThanOrEqual(290);
  expect(map.x).toBeLessThan(rail.x);
});

test("phone focus exposes its primary action above bottom navigation", async ({ page }, info) => {
  test.skip(info.project.name !== "mobile");
  await preview(page, "/focus");
  const action = page.locator(".focus-timer-actions .button").first();
  await expect(action).toBeVisible();
  const reminder = page.locator(".focus-auto-start-prompt");
  if (await reminder.isVisible()) {
    const startReminder = reminder.getByRole("button", { name: "立即开始", exact: true });
    const reminderBox = (await startReminder.boundingBox())!;
    const navBox = (await page.getByRole("navigation", { name: "移动端导航" }).boundingBox())!;
    expect(reminderBox.y + reminderBox.height).toBeLessThanOrEqual(navBox.y);
    await reminder.getByRole("button", { name: /暂不开始|跳过本次自动开始/ }).click();
  }
  const box = (await action.boundingBox())!;
  const nav = (await page.getByRole("navigation", { name: "移动端导航" }).boundingBox())!;
  expect(box.y).toBeGreaterThan(0);
  expect(box.y + box.height).toBeLessThanOrEqual(nav.y);
  for (const button of await page.locator('.focus-control .segmented button').all()) {
    expect((await button.boundingBox())!.height).toBeGreaterThanOrEqual(44);
  }
});

test("focus keeps the schedule ledger ahead of support details and groups desktop tools", async ({ page }, info) => {
  await preview(page, "/focus");
  const ledger = (await page.locator(".focus-task-list").boundingBox())!;
  const upcoming = (await page.locator(".focus-upcoming-card").boundingBox())!;
  expect(ledger.y).toBeLessThan(upcoming.y);
  if (info.project.name === "desktop") {
    const tools = page.locator(".focus-support-grid");
    await expect(tools).toBeVisible();
    const steps = (await tools.locator(".focus-local-steps").boundingBox())!;
    const energy = (await tools.locator(".focus-energy").boundingBox())!;
    if (await tools.locator(".focus-local-steps").getAttribute("data-compact") === "true") {
      expect(energy.y).toBeGreaterThanOrEqual(steps.y + steps.height);
    } else {
      expect(energy.x).toBeGreaterThan(steps.x + steps.width * 0.9);
      expect(Math.abs(energy.y - steps.y)).toBeLessThan(4);
    }
  }
});

test("mobile schedule reminder stays clear of the timer controls", async ({ page }, info) => {
  test.skip(info.project.name !== "mobile");
  await preview(page, "/focus");
  const prompt = page.locator(".focus-auto-start-prompt");
  await expect(prompt).toBeVisible();
  const notice = (await prompt.boundingBox())!;
  const controls = (await page.locator(".focus-timer-actions").boundingBox())!;
  expect(notice.y + notice.height).toBeLessThan(controls.y);
});

test("dark selected energy source and mood labels remain readable", async ({ page }) => {
  await preview(page, "/energy");
  await expect(page.locator(".energy-hero")).toBeVisible();
  await page.evaluate(() => {
    document.documentElement.classList.add("dark");
    document.querySelectorAll<HTMLDetailsElement>(".console-source-details,.console-source-providers").forEach(el => { el.open = true; });
  });
  for (const selector of [".energy-source-options .active small", ".mood-option.selected strong"]) {
    const contrast = await page.locator(selector).evaluate(el => {
      const context = document.createElement("canvas").getContext("2d")!;
      function luminance(color: string) {
        context.clearRect(0, 0, 1, 1);
        context.fillStyle = color; context.fillRect(0, 0, 1, 1);
        const values = [...context.getImageData(0, 0, 1, 1).data].slice(0, 3).map(v => v / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4);
        return values[0] * .2126 + values[1] * .7152 + values[2] * .0722;
      }
      let parent: Element | null = el, background = "transparent";
      while (parent) {
        background = getComputedStyle(parent).backgroundColor;
        if (background !== "rgba(0, 0, 0, 0)") break;
        parent = parent.parentElement;
      }
      const a = luminance(getComputedStyle(el).color), b = luminance(background);
      return (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
    });
    expect(contrast).toBeGreaterThanOrEqual(4.5);
  }
});

test("rescue comparison preserves preview-only behavior and readable layout", async ({ page }, info) => {
  const writes: string[] = [];
  page.on("request", request => {
    if (request.method() !== "GET" && new URL(request.url()).pathname.startsWith("/api/v1/")) writes.push(request.url());
  });
  await preview(page, "/calendar?rescue=1&trigger=wearable_fatigue");
  await page.getByRole("button", { name: "生成三套方案", exact: true }).click();
  const staging = page.getByRole("region", { name: "救援方案推演对比" });
  await expect(staging).toContainText("先查看调整内容，确认后才会更新日历。");
  await expect(staging).toContainText("调整时间");
  if (info.project.name === "desktop") {
    const choices = (await staging.locator(".rescue-option-grid").boundingBox())!;
    const preview = (await staging.locator(".rescue-preview-column").boundingBox())!;
    if (page.viewportSize()!.width >= 1280) {
      expect(preview.y).toBeGreaterThanOrEqual(choices.y + choices.height);
      expect(preview.width).toBeCloseTo(choices.width, 0);
    } else expect(preview.x).toBeGreaterThan(choices.x + choices.width);
  }
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect(writes).toEqual([]);
});

test("dashboard cards align into complete desktop rows", async ({ page }, info) => {
  test.skip(info.project.name !== "desktop");
  await page.setViewportSize({ width: 1440, height: 1000 });

  await preview(page, "/profile");
  const analytics = (await page.locator(".profile-analytics").boundingBox())!;
  const summary = (await page.locator(".profile-summary-stack").boundingBox())!;
  expect(Math.abs(analytics.y - summary.y)).toBeLessThan(2);
  expect(Math.abs(summary.height - analytics.height)).toBeLessThan(2);
  const trends = (await page.locator('.profile-trends').boundingBox())!;
  expect(Math.abs(trends.y + trends.height - summary.y - summary.height)).toBeLessThan(2);

  await preview(page, "/microtasks");
  const tasks = (await page.locator(".legacy-micro-grid").boundingBox())!;
  const tools = (await page.locator(".legacy-micro-grid > .legacy-stack").boundingBox())!;
  if (await page.locator(".legacy-micro-grid").getAttribute("data-few") === "true") {
    expect(tools.y).toBeGreaterThan(tasks.y);
    expect(Math.abs(tasks.width - tools.width)).toBeLessThan(2);
  } else {
    expect(Math.abs(tasks.y - tools.y)).toBeLessThan(2);
    expect(Math.abs(tasks.height - tools.height)).toBeLessThan(2);
  }

  await preview(page, "/team");
  const memberCards = page.locator(".team-member-card");
  await expect(memberCards).toHaveCount(3);
  const members = await memberCards.all();
  const memberBoxes = await Promise.all(members.map(member => member.boundingBox()));
  expect(Math.abs(memberBoxes[0]!.width - memberBoxes[1]!.width)).toBeLessThan(2);
  expect(Math.abs(memberBoxes[1]!.width - memberBoxes[2]!.width)).toBeLessThan(2);
  expect(memberBoxes[0]!.y).toBe(memberBoxes[1]!.y);
  expect(memberBoxes[1]!.y).toBe(memberBoxes[2]!.y);

  await preview(page, "/review");
  const reviewCards = page.locator(".legacy-review-charts > .legacy-card");
  await expect(reviewCards).toHaveCount(2);
  const charts = await reviewCards.all();
  const chartBoxes = await Promise.all(charts.map(chart => chart.boundingBox()));
  if (await page.locator(".legacy-review-charts").getAttribute("data-adjusted") === "false") {
    expect(chartBoxes[1]!.y).toBeGreaterThan(chartBoxes[0]!.y);
    expect(Math.abs(chartBoxes[0]!.width - chartBoxes[1]!.width)).toBeLessThan(2);
    await expect(page.getByText("本周期没有调整日程。")).toBeVisible();
  } else {
    expect(Math.abs(chartBoxes[0]!.height - chartBoxes[1]!.height)).toBeLessThan(2);
  }
});

test("secondary panels keep four rounded corners clear of the viewport", async ({ page }) => {
  for (const route of ["/focus?preferences=1", "/calendar?new=1", "/calendar?import=1", "/calendar?rescue=1"]) {
    await preview(page, route);
    const panel = page.locator(".drawer-content");
    await expect(panel).toHaveAttribute("data-motion-state", "open");
    const geometry = await panel.evaluate(node => {
      const rect = node.getBoundingClientRect(), style = getComputedStyle(node);
      return {
        gap: Math.min(rect.left, rect.top, innerWidth - rect.right, innerHeight - rect.bottom),
        radii: [style.borderTopLeftRadius, style.borderTopRightRadius, style.borderBottomLeftRadius, style.borderBottomRightRadius],
        overflow: node.scrollWidth - node.clientWidth,
      };
    });
    await page.screenshot({ path: "../../.appdata/qa/float-final/" + page.viewportSize()!.width + "-" + route.split("?")[1] + ".png" });
    expect(geometry.gap, route).toBeGreaterThanOrEqual(7.5);
    expect(geometry.radii, route).toEqual(Array(4).fill("16px"));
    expect(geometry.overflow, route).toBeLessThanOrEqual(1);
  }
});

test("phone week view reveals the selected date inside its scroll container", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  for (const day of ["2026-12-24", "2026-12-21", "2026-12-27"]) {
    await preview(page, "/calendar?view=week&day=" + day);
    const selected = page.locator(".time-map-scroll .map-date.selected");
    await expect(selected).toBeVisible();
    await expect.poll(() => selected.evaluate(node => {
      const a = node.getBoundingClientRect(), b = node.closest(".time-map-scroll")!.getBoundingClientRect();
      return a.left >= b.left && a.right <= b.right + 1;
    })).toBe(true);
  }
});

test("today rows contain wrapped titles and duration labels", async ({page}) => {
  await preview(page, "/focus");
  const row = page.locator(".focus-task-row").first();
  await expect(row).toBeVisible();
  await row.locator("strong").evaluate(el => { el.textContent = "评审确认：导入验证" + "890691".repeat(6); });
  const fits = await row.evaluate(el => {
    const box = el.getBoundingClientRect();
    return [...el.querySelectorAll(".focus-row-title strong, .focus-row-title small")].every(child => {
      const rect = child.getBoundingClientRect();
      return rect.top >= box.top && rect.bottom <= box.bottom && child.scrollWidth <= child.clientWidth + 1;
    });
  });
  expect(fits).toBe(true);
});
