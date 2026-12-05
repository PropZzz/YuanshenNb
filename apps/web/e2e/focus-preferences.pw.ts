import { expect, test } from "@playwright/test";
import type { components } from "../src/api/schema";
import { emptyReviewSummary } from "../src/features/review/__fixtures__/summary";

test("cloud focus retries preserve the segment and explicit permission enables cross-route countdown reminders", async ({ page }) => {
  await page.clock.install({ time: new Date("2026-12-05T01:00:00Z") });
  const errors: string[] = [], posts: { key: string; body: components["schemas"]["RecordFocusSessionRequest"] }[] = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.addInitScript(() => {
    const state = { requests: 0, deliveries: [] as string[] };
    Object.assign(window, { notificationFixture: state });
    class FixtureNotification {
      static permission: NotificationPermission = "default";
      static async requestPermission() { state.requests++; this.permission = "granted"; return this.permission; }
      constructor(title: string) { state.deliveries.push(title); }
    }
    Object.defineProperty(window, "Notification", { configurable: true, value: FixtureNotification });
  });
  const user: components["schemas"]["UserProfile"] = { id: "00000000-0000-4000-8000-000000000009", displayName: "专注联调", email: "focus@example.test", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
  let preferences: components["schemas"]["UserPreferencesDTO"] = { userId: user.id, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false, updatedAt: null };
  const saved: components["schemas"]["FocusSessionDTO"][] = [];
  const problem = { type: "about:blank", title: "Read only fixture", status: 503, code: "SERVICE_UNAVAILABLE", detail: "测试首次保存失败，请原键重试" };
  await page.route("**/api/v1/**", async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    if (path.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "focus-fixture", user } });
    if (path.endsWith("/auth/me")) return route.fulfill({ json: user });
    if (path.endsWith("/auth/ws-ticket")) return route.fulfill({ status: 503, json: problem });
    if (path.endsWith("/auth/preferences")) {
      if (request.method() === "PUT") preferences = { ...preferences, ...request.postDataJSON(), updatedAt: new Date().toISOString() };
      return route.fulfill({ json: preferences });
    }
    if (path.endsWith("/focus/sessions")) {
      if (request.method() === "POST") {
        const body = request.postDataJSON() as components["schemas"]["RecordFocusSessionRequest"];
        posts.push({ key: request.headers()["idempotency-key"], body });
        if (posts.length === 1) return route.fulfill({ status: 503, json: problem });
        const result: components["schemas"]["FocusSessionDTO"] = { ...body, scheduleItemId: body.scheduleItemId ?? null, goalId: body.goalId ?? null, id: "00000000-0000-4000-8000-000000000008", userId: user.id, createdAt: new Date().toISOString() };
        saved.push(result); return route.fulfill({ status: 201, json: result });
      }
      return route.fulfill({ json: { items: saved } });
    }
    if (path.endsWith("/review/summary")) {
      const summary = emptyReviewSummary(url.searchParams.get("from")!, url.searchParams.get("to")!);
      if (saved.length) summary.focus = { totalFocusMinutes: saved[0].durationSeconds / 60, sessionCount: 1, streakDays: 1, accuracyRatio: null, daily: [{ localDay: "2026-12-05", focusMinutes: saved[0].durationSeconds / 60, sessionCount: 1 }], minutesByGoalId: {} };
      return route.fulfill({ json: summary });
    }
    if (path.endsWith("/energy/profile")) return route.fulfill({ json: { userId: user.id, chronotype: "balanced", workStartMinute: 540, workEndMinute: 1080, minRecoveryBufferMin: 15, preferredFocusWindows: [], updatedAt: user.updatedAt } });
    if (path.endsWith("/energy/today")) return route.fulfill({ json: { localDay: "2026-12-05", timezone: user.timezone, computedAt: user.updatedAt, score: 60, tier: "steady", dataFreshness: "baseline_only", hourlyCurve: [], focusShields: [], drivers: { summary: "联调基线样本" }, diagnostics: { baselineReadyDays: 0 } } });
    if (path.endsWith("/workspaces")) return route.fulfill({ json: { workspaces: [] } });
    if (path.endsWith("/rescue/history")) return route.fulfill({ json: { snapshots: [] } });
    return route.fulfill({ json: { items: [] } });
  });
  const notificationState = () => page.evaluate(() => (window as unknown as { notificationFixture: { requests: number; deliveries: string[] } }).notificationFixture);
  await page.goto("/profile");
  await expect(page.getByRole("spinbutton", { name: "默认专注时长（分钟）", exact: true })).toHaveValue("25");
  expect((await notificationState()).requests).toBe(0);
  await page.getByRole("spinbutton", { name: "默认专注时长（分钟）", exact: true }).fill("15");
  await page.getByRole("checkbox", { name: "专注时段免打扰", exact: true }).check();
  await page.getByRole("button", { name: "保存专注偏好", exact: true }).click();
  await expect(page.getByText("专注偏好已保存", { exact: true })).toBeVisible();
  expect(preferences.defaultFocusMinutes).toBe(15); expect(preferences.quietDuringFocus).toBe(true);
  await page.getByRole("button", { name: "设置浏览器桌面提醒", exact: true }).click();
  const drawer = page.getByRole("dialog", { name: "系统偏好与设置", exact: true });
  await drawer.getByRole("checkbox", { name: "浏览器桌面提醒", exact: true }).check();
  expect((await notificationState()).requests).toBe(1);
  await drawer.getByRole("button", { name: "保存并应用配置", exact: true }).click();
  await expect(drawer).toHaveCount(0); expect(preferences.browserNotificationsEnabled).toBe(true);
  const visit = async (path: string) => { await page.evaluate(path => { history.pushState({}, "", path); dispatchEvent(new PopStateEvent("popstate")); }, path); };
  await visit("/focus");
  await page.getByRole("button", { name: "自定义专注", exact: true }).click();
  await page.getByLabel("专注名称", { exact: true }).fill("联调真实片段");
  await page.getByRole("button", { name: "使用此专注", exact: true }).click();
  await page.getByRole("button", { name: "开始专注", exact: true }).click();
  await page.clock.fastForward(65_000);
  await page.getByRole("button", { name: "暂停专注", exact: true }).click();
  await expect(page.getByText("测试首次保存失败，请原键重试", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "重试保存 联调真实片段", exact: true }).click();
  await expect.poll(() => posts.length).toBe(2);
  expect(posts[0]).toEqual(posts[1]); expect(posts[0].key).toBeTruthy(); expect(posts[0].body.durationSeconds).toBeGreaterThanOrEqual(65);
  await page.getByRole("button", { name: "任务倒计时", exact: true }).click();
  await page.getByRole("button", { name: "继续专注", exact: true }).click();
  await visit("/profile");
  await expect(page.getByRole("img", { name: "近 7 天实际专注时长", exact: true })).toBeVisible();
  await page.clock.fastForward(15 * 60_000);
  await expect.poll(async () => (await notificationState()).deliveries).toEqual(["专注倒计时已结束"]);
  await page.clock.fastForward(60_000);
  expect((await notificationState()).deliveries).toHaveLength(1); expect((await notificationState()).requests).toBe(1);
  expect(errors).toEqual([]);
});
