import { chromium, expect } from "@playwright/test";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { assertVisualRefinement } from "../../e2e/visual-refinement-checks.mjs";

const origin = process.env.E2E_BASE_URL ?? "http://127.0.0.1:5173";
const batch2 = process.env.VISUAL_QA_SCOPE === "batch2";
const output = path.resolve(".impeccable/review");
await mkdir(output, { recursive: true });
const browser = await chromium.launch({ headless: true, executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined });
const day = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date());
const user = { id: "visual-qa-user", displayName: "时序验收", email: "visual@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-20T00:00:00Z" };
const workspace = { id: "visual-qa-team", name: "节律协作组", description: "", ownerId: user.id, inviteCode: "QA-TEAM", memberCount: 1, myRole: "owner", myPrivacyLevel: "busy_only", createdAt: user.createdAt, updatedAt: user.updatedAt };
const member = { workspaceId: workspace.id, userId: user.id, displayName: user.displayName, timezone: user.timezone, role: "owner", privacyLevel: "busy_only", joinedAt: user.createdAt };
/** @type {import("../../src/api/schema").components["schemas"]["ScheduleItemDTO"]} */
const task = { id: "visual-qa-schedule", userId: user.id, title: "准备季度路线图", notes: "整理核心议题与决策材料", category: "deep_work", cognitiveLoad: "medium", flexibility: "flexible", status: "planned", startAt: new Date(`${day}T09:00:00+08:00`).toISOString(), endAt: new Date(`${day}T10:30:00+08:00`).toISOString(), durationMinutes: 90, reminderMinutes: 10, createdAt: user.createdAt, updatedAt: user.updatedAt };
const energy = { localDay: day, timezone: user.timezone, computedAt: new Date().toISOString(), score: 72, tier: "steady", dataFreshness: "baseline_only", drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 31, cognitiveLoadDrainScore: -2, recoveryBufferBonusScore: 13, summary: "使用服务端节律基线与今日安排生成估算；尚未连接穿戴样本。" }, diagnostics: { baselineReadyDays: 0 }, focusShields: [], hourlyCurve: [1, 2, 3, 4, 5, 6].map((hour, index) => ({ hourStartAt: new Date(`${day}T${String(hour).padStart(2, "0")}:00:00+08:00`).toISOString(), score: [54, 61, 72, 68, 57, 48][index], tier: ["strained", "steady", "steady", "steady", "steady", "strained"][index] })) };
const energyProfile = { userId: user.id, chronotype: "balanced", workStartMinute: 540, workEndMinute: 1080, minRecoveryBufferMin: 15, preferredFocusWindows: [], updatedAt: user.updatedAt };
const preferences = { userId: user.id, defaultFocusMinutes: 35, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: true, browserNotificationsEnabled: false, updatedAt: user.updatedAt };
/** @type {import("../../src/api/schema").components["schemas"]["GoalDTO"]} */
const goal = { id: "11111111-0000-4000-8000-000000000001", userId: user.id, title: "整理季度阅读笔记", description: "视觉验收固定样本", deadline: day, priority: "P1", steps: [{ id: "qa-step-1", title: "确认阅读主题", completed: true }, { id: "qa-step-2", title: "整理关键笔记", completed: false }], createdAt: user.createdAt, updatedAt: user.updatedAt };
/** @type {import("../../src/api/schema").components["schemas"]["MicrotaskDTO"][]} */
const microtasks = [
  { id: "11111111-0000-4000-8000-000000000002", userId: user.id, goalId: goal.id, title: "整理今天的阅读清单", description: "视觉验收固定样本", durationMinutes: 5, priority: "P1", cognitiveLoad: "low", tags: ["阅读"], completed: false, completedAt: null, archived: false, createdAt: user.createdAt, updatedAt: user.updatedAt },
  { id: "11111111-0000-4000-8000-000000000003", userId: user.id, goalId: null, title: "归档上周的笔记", description: "视觉验收固定样本", durationMinutes: 15, priority: "P2", cognitiveLoad: "medium", tags: [], completed: true, completedAt: new Date(`${day}T08:00:00+08:00`).toISOString(), archived: true, createdAt: user.createdAt, updatedAt: user.updatedAt },
];
/** @type {import("../../src/api/schema").components["schemas"]["MoodEntryDTO"][]} */
const moodEntries = [{ id: "11111111-0000-4000-8000-000000000004", userId: user.id, emotion: "Focused", note: "视觉验收固定样本：安静地完成阅读。", kind: "checkin", recordedAt: new Date(`${day}T08:30:00+08:00`).toISOString(), createdAt: user.createdAt }];
const reviewSamples = /** @type {const} */ ([[64, "steady"], [78, "peak"], [68, "steady"], [82, "peak"], [57, "steady"], [69, "steady"], [72, "steady"]]);
/** @type {import("../../src/api/schema").components["schemas"]["ReviewEnergyDailyPoint"][]} */
const reviewDaily = reviewSamples.map(([score, tier], index) => {
  const date = new Date(`${day}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate() + index - 6);
  const localDay = date.toISOString().slice(0, 10);
  return { localDay, score, tier, dataFreshness: "baseline_only", computedAt: localDay === day ? energy.computedAt : new Date(`${localDay}T23:00:00+08:00`).toISOString() };
});
/** @returns {import("../../src/api/schema").components["schemas"]["ReviewSummaryResponse"]} */
function reviewSummary(from, to) {
  const daily = reviewDaily.filter(point => point.localDay >= from && point.localDay <= to);
  const included = from <= day && day <= to;
  return {
    from, to, timezone: user.timezone,
    focus: { totalFocusMinutes: daily.length * 25, sessionCount: daily.length, streakDays: to === day ? 7 : 0, accuracyRatio: included && daily.length ? daily.length * 25 / task.durationMinutes : null, daily: daily.map(point => ({ localDay: point.localDay, focusMinutes: 25, sessionCount: 1 })), minutesByGoalId: daily.length ? { [goal.id]: daily.length * 25 } : {} },
    schedule: { totalItems: included ? 1 : 0, completedItems: 0, pendingItems: included ? 1 : 0, cancelledItems: 0, completionRate: included ? 0 : null, totalPlannedMinutes: included ? task.durationMinutes : 0, completedPlannedMinutes: 0, byCategory: included ? [{ category: task.category, itemCount: 1, completedCount: 0, plannedMinutes: task.durationMinutes }] : [] },
    energy: { daily, recordedDays: daily.length, averageScore: daily.length ? daily.reduce((sum, point) => sum + point.score, 0) / daily.length : null, peakDay: daily.length ? daily.reduce((peak, point) => point.score > peak.score ? point : peak) : null, lowestDay: daily.length ? daily.reduce((lowest, point) => point.score < lowest.score ? point : lowest) : null },
    rescue: { totalCount: 0, appliedCount: 0, revertedCount: 0, byReason: { urgent_task: 0, team_meeting_overload: 0, wearable_fatigue: 0 }, byStrategy: { protect_deadline: 0, protect_recovery: 0, minimize_changes: 0 } },
    wearable: { latestWearableSyncAt: null, latestWearableRecordedAt: null, latestReplaySeedAt: null, primaryWearableSource: "none", periodSampleCounts: { health_connect: 0, ble_gatt: 0, replay_demo: 0 } },
  };
}
const ok = (route, body, status = 200) => route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });

const context = await browser.newContext({ viewport: { width: 1440, height: 1000 }, locale: "zh-CN", timezoneId: user.timezone, colorScheme: "light" });
const page = await context.newPage();
const errors = [];
page.on("pageerror", error => errors.push(error.message));
await page.route("**/api/v1/**", async route => {
  const request = route.request();
  const url = new URL(request.url());
  const { pathname } = url;
  if (pathname === "/api/v1/auth/refresh") return ok(route, { accessToken: "visual-qa-access", refreshToken: "visual-qa-refresh", expiresInSeconds: 900, user });
  if (pathname === "/api/v1/auth/me") return ok(route, user);
  if (pathname === "/api/v1/auth/preferences") return ok(route, preferences);
  if (pathname === "/api/v1/focus/sessions") return ok(route, { items: [] });
  if (pathname === "/api/v1/auth/sessions") return ok(route, { items: [
    { familyId: "00000000-0000-4000-8000-000000000001", deviceName: "当前桌面浏览器", current: true, createdAt: user.createdAt, lastRefreshedAt: user.updatedAt, expiresAt: "2027-01-01T00:00:00Z" },
    { familyId: "00000000-0000-4000-8000-000000000002", deviceName: "独立 App · 手机", current: false, createdAt: user.createdAt, lastRefreshedAt: user.updatedAt, expiresAt: "2027-01-01T00:00:00Z" },
  ] });
  if (request.method() === "GET" && pathname === "/api/v1/goals") return ok(route, { items: [goal] });
  if (request.method() === "GET" && pathname === "/api/v1/microtasks") return ok(route, { items: microtasks });
  if (request.method() === "GET" && pathname === "/api/v1/mood/entries") return ok(route, { items: moodEntries });
  if (pathname === "/api/v1/health") return ok(route, { ok: true, version: "2.0.0", dbStatus: "up", serverTime: new Date().toISOString() });
  if (pathname === "/api/v1/energy/today") return ok(route, energy);
  if (pathname === "/api/v1/energy/profile") return ok(route, energyProfile);
  if (pathname === "/api/v1/review/summary") return ok(route, reviewSummary(url.searchParams.get("from"), url.searchParams.get("to")));
  if (pathname === "/api/v1/schedule/items") return ok(route, { items: [task].filter(item => Date.parse(item.startAt) < Date.parse(url.searchParams.get("to")) && Date.parse(item.endAt) > Date.parse(url.searchParams.get("from"))), baselineVersion: "qa-baseline", baselineLocalDay: day });
  if (pathname.endsWith("/rescue/history")) return ok(route, { snapshots: [] });
  if (pathname === "/api/v1/workspaces") return ok(route, { workspaces: [workspace] });
  if (pathname.endsWith("/members")) return ok(route, { workspaceId: workspace.id, members: [member] });
  if (pathname.endsWith("/availability")) return ok(route, { workspaceId: workspace.id, members: [{ userId: user.id, displayName: user.displayName, timezone: user.timezone, privacyLevel: "busy_only", workStartMinute: 540, workEndMinute: 1080, slots: [] }] });
  if (pathname.endsWith("/meetings")) return ok(route, { meetings: [] });
  if (pathname.endsWith("/recommend")) return ok(route, { recommendations: [], blockingDiagnostics: [] });
  return ok(route, { type: "about:blank", title: "Visual QA fixture", status: 503, detail: "This read-only visual fixture has no response for this endpoint." }, 503);
});

const routes = [
  ["focus", "/focus"], ["calendar", "/calendar"], ["microtasks", "/microtasks"], ["goals", "/goals"],
  ["team", "/team"], ["review", "/review"], ["diagnostics", "/diagnostics"], ["profile", "/profile"],
  ["energy", "/energy"], ["settings", "/settings"], ["integrations", "/integrations"], ["bluetooth", "/bluetooth"],
];
const drawers = [
  ["preferences", "/focus?preferences=1", "系统偏好与设置"],
  ["calendar", "/calendar?new=1", "新增日程"],
  ["microtasks", "/microtasks?panel=new", "新建微任务"],
  ["goals", "/goals?panel=new", "新建目标"],
  ["integrations", "/integrations", "跨平台接入与文本解析"],
  ["security", "/profile?panel=security", "账号安全审计"],
];
const sizes = /** @type {const} */ ([["desktop", { width: 1440, height: 1000 }], ["mobile", { width: 390, height: 844 }]]);
const themes = /** @type {const} */ (["light", "dark"]);
const reports = [], authRequests = [], fontChecks = [];

async function ready(target, dialog) {
  await expect(target.locator(".workbench-content")).toBeVisible();
  if (!dialog) await expect(target.getByRole("main").getByRole("heading").first()).toBeVisible();
  await expect(target.locator(".workbench-content .state-panel[role=status]")).toHaveCount(0);
  await expect(target.locator(".route-surface")).toHaveAttribute("data-motion-state", "open");
  if (dialog) {
    await expect(dialog).toBeVisible();
    await expect(dialog).toHaveAttribute("data-motion-state", "open");
    await expect(dialog.locator(".state-panel[role=status]")).toHaveCount(0);
  }
  await target.evaluate(() => document.fonts.ready);
  for (const item of await target.locator(".legacy-goal-card:visible, .legacy-task-row:visible").all()) {
    await expect(item).toHaveCSS("opacity", "1");
  }
}

async function capture(target, { size, theme, route, filename, kind = "route", dialog }) {
  await ready(target, dialog);
  const refinement = await assertVisualRefinement(target, route, theme, { locked: kind === "auth" });
  const state = await target.evaluate(() => ({
    title: document.querySelector('[role="dialog"] h1,[role="dialog"] h2')?.textContent?.trim() ?? document.querySelector(".workbench-content h1,.workbench-content h2")?.textContent?.trim() ?? "missing heading",
    dialogTitle: document.querySelector('[role="dialog"] h1,[role="dialog"] h2')?.textContent?.trim() ?? null,
    theme: document.documentElement.classList.contains("dark") ? "dark" : "light",
    documentWidth: document.documentElement.scrollWidth,
    viewportWidth: innerWidth,
    mainHeight: Math.round(document.querySelector(".workbench-content")?.getBoundingClientRect().height ?? 0),
    bodyBackground: getComputedStyle(document.body).backgroundColor,
    selects: [...document.querySelectorAll("select")].filter(node => node.getClientRects().length).map(node => { const style = getComputedStyle(node); return { label: node.getAttribute("aria-label") ?? node.parentElement?.textContent?.trim(), repeat: style.backgroundRepeat, position: style.backgroundPosition, image: style.backgroundImage }; }),
  }));
  expect(state.theme).toBe(theme);
  const overflow = state.documentWidth > state.viewportWidth;
  expect(overflow, `${size} ${theme} ${route} horizontal overflow`).toBe(false);
  for (const select of state.selects) {
    expect(select.repeat, `${route}: ${select.label} single arrow`).toBe("no-repeat");
    expect(select.position).toBe("right 12px 50%");
    expect(select.image).toContain("data:image/svg+xml");
  }
  if (dialog) {
    const box = (await dialog.boundingBox());
    const viewport = target.viewportSize();
    expect(box.x).toBeGreaterThanOrEqual(-1);
    expect(box.y).toBeGreaterThanOrEqual(-1);
    expect(box.x + box.width).toBeLessThanOrEqual(viewport.width + 1);
    expect(box.y + box.height).toBeLessThanOrEqual(viewport.height + 1);
  }
  await target.screenshot({ path: path.join(output, filename), fullPage: kind === "route" });
  reports.push({ size, route, filename, kind, ...state, overflow, refinement });
}

try {
  for (const [size, viewport] of sizes) {
    await page.setViewportSize(viewport);
    for (const theme of themes) {
      user.themeMode = theme;
      const prefix = `${size}-${theme === "dark" ? "dark-" : ""}`;
      for (const [name, route] of routes.filter(([name]) => !batch2 || ["focus", "goals", "review", "profile"].includes(name))) {
        await page.goto(`${origin}${route}`, { waitUntil: "domcontentloaded" });
        const dialog = route === "/integrations" ? page.getByRole("dialog", { name: "跨平台接入与文本解析" }) : undefined;
        await capture(page, { size, theme, route, filename: `${prefix}${name}.png`, dialog });
      }
      await page.goto(`${origin}/focus`, { waitUntil: "domcontentloaded" });
      await ready(page);
      if (batch2) {
        await page.getByRole("button", { name: "自定义专注", exact: true }).click();
        await expect(page.getByLabel("专注名称", { exact: true })).toBeVisible();
        await capture(page, { size, theme, route: "/focus", filename: `${prefix}focus-custom.png` });
      } else {
        await page.keyboard.press("?");
        await capture(page, { size, theme, route: "/focus", filename: `${prefix}shortcuts.png`, kind: "dialog", dialog: page.getByRole("dialog", { name: "快捷键速查" }) });
      }
      for (const [name, route, title] of drawers.filter(([name]) => !batch2 || name === "preferences")) {
        await page.goto(`${origin}${route}`, { waitUntil: "domcontentloaded" });
        await capture(page, { size, theme, route, filename: `${prefix}drawer-${name}.png`, kind: "drawer", dialog: page.getByRole("dialog", { name: title, exact: true }) });
      }
      if (batch2) continue;
      await page.goto(`${origin}/integrations`, { waitUntil: "domcontentloaded" });
      const integration = page.getByRole("dialog", { name: "跨平台接入与文本解析" });
      await ready(page, integration);
      await integration.getByRole("button", { name: /ICS 原生/ }).click();
      await integration.getByLabel("导入日历或协同消息").fill(`BEGIN:VCALENDAR\nVERSION:2.0\nBEGIN:VEVENT\nUID:batch1-visual\nDTSTART:${day.replaceAll("-", "")}T093000\nDTEND:${day.replaceAll("-", "")}T100000\nSUMMARY:核对阅读安排\nEND:VEVENT\nBEGIN:VEVENT\nUID:batch1-visual-2\nDTSTART:${day.replaceAll("-", "")}T150000\nDTEND:${day.replaceAll("-", "")}T153000\nSUMMARY:整理讨论提纲\nEND:VEVENT\nEND:VCALENDAR`);
      await integration.getByRole("button", { name: "解析 ICS 文本", exact: true }).click();
      await expect(integration.getByRole("heading", { name: "已解析 2 条日程", exact: true })).toBeVisible();
      await integration.locator(".integration-ics-preview").evaluate(node => node.scrollIntoView({ block: "start" }));
      await capture(page, { size, theme, route: "/integrations", filename: `${prefix}drawer-ics-preview.png`, kind: "drawer", dialog: integration });
      await page.goto(`${origin}/team`, { waitUntil: "domcontentloaded" });
      await ready(page);
      await page.getByRole("button", { name: "发起智能排会", exact: true }).click();
      await capture(page, { size, theme, route: "/team", filename: `${prefix}drawer-team-meeting.png`, kind: "drawer", dialog: page.getByRole("dialog", { name: "寻找黄金协作窗口" }) });
    }
  }

  // Separate signed-out contexts prove the auth preview does not query protected APIs or WS tickets.
  if (!batch2) for (const [size, viewport] of sizes) for (const theme of themes) {
    const guest = await browser.newContext({ viewport, locale: "zh-CN", timezoneId: user.timezone, colorScheme: theme });
    const auth = await guest.newPage();
    auth.on("pageerror", error => errors.push(error.message));
    await auth.route("**/api/v1/**", async route => {
      authRequests.push(route.request().url());
      return ok(route, { type: "about:blank", title: "Signed out", status: 401, code: "UNAUTHORIZED" }, 401);
    });
    for (const route of ["/login", "/register"]) {
      await auth.goto(`${origin}${route}`, { waitUntil: "domcontentloaded" });
      const dialog = auth.getByRole("dialog", { name: route === "/register" ? "创建账户通行证" : "账户通行证" });
      await expect(dialog).toHaveClass(/auth-glass-card/);
      await expect(dialog.getByRole("button", { name: "以游客身份预览" })).toBeEnabled();
      await expect(dialog).toContainText("加密会话保护 · 生理与穿戴数据默认仅本人可见");
      await expect(dialog).not.toContainText("Argon2id");
      await expect(auth.getByLabel("邮箱地址")).toBeVisible();
      await capture(auth, { size, theme, route, filename: `${size}-${theme}-auth-${route.slice(1)}.png`, kind: "auth", dialog });
      const glass = await dialog.evaluate(element => {
        const box = element.getBoundingClientRect(), style = getComputedStyle(element);
        return { centerOffset: Math.abs(box.x + box.width / 2 - innerWidth / 2), backdropFilter: style.backdropFilter };
      });
      expect(glass.centerOffset).toBeLessThanOrEqual(1);
      expect(glass.backdropFilter).not.toBe("none");
    }
    await guest.close();
  }

  // Explicitly load all six faces; document.fonts.ready alone only checks used faces.
  await page.goto(`${origin}/focus`, { waitUntil: "domcontentloaded" });
  await ready(page);
  fontChecks.push(...await page.evaluate(async () => {
    const faces = [["Inter", 400], ["Inter", 500], ["Inter", 600], ["Inter", 700], ["Noto Serif", 600], ["Noto Serif", 700]];
    return Promise.all(faces.map(async ([family, weight]) => ({ family, weight, loaded: (await document.fonts.load(`${weight} 16px "${family}"`)).length > 0 })));
  }));
  expect(fontChecks.every(face => face.loaded)).toBe(true);
  expect(authRequests).toEqual([]);
  expect(errors).toEqual([]);
  await writeFile(path.join(output, "visual-qa-report.json"), JSON.stringify({ day, fixture: "read-only visual test data; not production data", routes: reports, fontChecks, authRequests, pageErrors: errors }, null, 2));
  console.log(JSON.stringify({ captures: reports.length, overflow: reports.filter(item => item.overflow), pageErrors: errors, fontChecks, authRequests, output }, null, 2));
} finally {
  await browser.close();
}
