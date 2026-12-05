import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { currentPlanningIdentity } from "@/features/planning/queries";
import { emptyReviewSummary } from "@/features/review/__fixtures__/summary";
import { dayRange, localDate, shiftDay } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { collectProfileExport } from "./profile-export";

const user: ApiComponents["UserProfile"] = { id: "export-user", displayName: "副本测试", email: "copy@example.test", timezone: "America/New_York", themeMode: "light", createdAt: "2026-01-01T00:00:00Z", updatedAt: "2026-01-01T00:00:00Z" };
const profile: ApiComponents["EnergyProfileDTO"] = { userId: user.id, chronotype: "balanced", workStartMinute: 540, workEndMinute: 1080, minRecoveryBufferMin: 15, preferredFocusWindows: [], updatedAt: user.updatedAt };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const requests: Request[] = [];
let responseFor: (request: Request) => Promise<Response>;
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date("2026-11-02T03:30:00Z")); requests.length = 0;
  useAuthStore.getState().setSession("secret-access", user);
  responseFor = async request => {
    const url = new URL(request.url), path = url.pathname;
    if (path === "/api/v1/auth/me") return json({ ...user, password_hash: "forbidden-hash", refreshToken: "forbidden-refresh" });
    if (path === "/api/v1/energy/profile") return json({ ...profile, token_hash: "nested-token-hash" });
    if (path === "/api/v1/auth/preferences") return json({ userId: user.id, defaultFocusMinutes: 35, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: true, browserNotificationsEnabled: false, updatedAt: null });
    if (path === "/api/v1/review/summary") return json({ ...emptyReviewSummary(url.searchParams.get("from")!, url.searchParams.get("to")!), timezone: user.timezone });
    return json({ items: [] });
  };
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); return responseFor(request); }));
});
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });
const collect = () => collectProfileExport("account", currentPlanningIdentity(), new AbortController().signal);

it("exports all mood pages including 501 equal-timestamp entries and removes credential keys", async () => {
  const original = responseFor;
  const entries: ApiComponents["MoodEntryDTO"][] = Array.from({ length: 501 }, (_, i) => ({ id: `mood-${i}`, userId: user.id, emotion: "Focused", note: "真实记录", kind: "checkin", recordedAt: "2026-11-01T01:00:00Z", createdAt: "2026-11-01T01:00:00Z" }));
  responseFor = async request => { const url = new URL(request.url); if (url.pathname === "/api/v1/mood/entries") return json(url.searchParams.get("cursor") ? { items: entries.slice(500) } : { items: entries.slice(0, 500), nextCursor: "opaque-next-page" }); return original(request); };
  const output = await collect(), report = JSON.parse(output.content);
  expect(report.data.moodEntries).toHaveLength(501); expect(new Set(report.data.moodEntries.map((entry: { id: string }) => entry.id)).size).toBe(501);
  expect(output.content).not.toContain("forbidden-hash"); expect(output.content).not.toContain("forbidden-refresh"); expect(output.content).not.toContain("secret-access"); expect(output.content).not.toContain("nested-token-hash");
  const moodRequests = requests.map(request => new URL(request.url)).filter(url => url.pathname === "/api/v1/mood/entries");
  expect(moodRequests).toHaveLength(2); expect(moodRequests[1].searchParams.get("cursor")).toBe("opaque-next-page");
});

it("uses 62 local dates across fall DST while keeping each schedule request within the existing elapsed-time limit", async () => {
  const report = JSON.parse((await collect()).content), today = localDate(new Date(), user.timezone);
  expect(today).toBe("2026-11-01"); expect(report.scope.schedule).toMatchObject({ from: shiftDay(today, -61), to: today, calendarDays: 62 });
  const windows = requests.map(request => new URL(request.url)).filter(url => url.pathname === "/api/v1/schedule/items");
  expect(windows).toHaveLength(2); expect(windows[0].searchParams.get("from")).toBe(dayRange(shiftDay(today, -61), user.timezone).from);
  expect(windows[0].searchParams.get("to")).toBe(windows[1].searchParams.get("from")); expect(windows[1].searchParams.get("to")).toBe(dayRange(today, user.timezone).to);
  for (const window of windows) expect(Date.parse(window.searchParams.get("to")!) - Date.parse(window.searchParams.get("from")!)).toBeLessThan(62 * 86_400_000);
});

it("includes saved workbench preferences and explicitly bounds measured focus to the review aggregates", async () => {
  const report = JSON.parse((await collect()).content);
  expect(report.data.userPreferences).toMatchObject({ userId: user.id, defaultFocusMinutes: 35, quietDuringFocus: true });
  expect(report.data.reviewSummary.focus.totalFocusMinutes).toBe(0);
  expect(report.limitations).toContain("不含专注片段原始明细");
});

it("does not return a partial file when one cloud resource fails", async () => {
  const original = responseFor;
  responseFor = async request => new URL(request.url).pathname === "/api/v1/goals" ? json({ type: "about:blank", title: "Unavailable", status: 503, code: "SERVICE_UNAVAILABLE", detail: "目标读取失败" }, 503) : original(request);
  await expect(collect()).rejects.toThrow("目标读取失败");
  expect(requests.some(request => request.url.includes("/mood/entries"))).toBe(false);
});

it("rejects foreign account records and non-progressing mood pages instead of exporting them", async () => {
  const original = responseFor;
  responseFor = async request => request.url.includes("/mood/entries") ? json({ items: [{ id: "foreign", userId: "someone-else" }] }) : original(request);
  await expect(collect()).rejects.toThrow("账户数据响应不一致");
  responseFor = async request => request.url.includes("/mood/entries") ? json({ items: [], nextCursor: "same" }) : original(request);
  await expect(collect()).rejects.toThrow("心境分页未能继续");
});

it("stops a delayed export when the account or login epoch changes", async () => {
  let finish!: (response: Response) => void; responseFor = async () => new Promise(resolve => { finish = resolve; });
  const promise = collect(); await vi.waitFor(() => expect(finish).toBeTypeOf("function"));
  useAuthStore.getState().setSession("new-login", user); finish(json(user));
  await expect(promise).rejects.toThrow("账户已切换"); expect(requests).toHaveLength(1);
});
