import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { ProfilePage } from "./profile-page";
import { emptyReviewSummary } from "@/features/review/__fixtures__/summary";
import { downloadText } from "@/features/legacy/local-data";
import { localDate, shiftDay } from "@/lib/datetime";

vi.mock("@/features/legacy/local-data", async original => ({ ...await original<typeof import("@/features/legacy/local-data")>(), downloadText: vi.fn() }));

const user: ApiComponents["UserProfile"] = { id: "profile-user", displayName: "真实用户", email: "profile@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" };
const profile: ApiComponents["EnergyProfileDTO"] = { userId: user.id, chronotype: "balanced", workStartMinute: 540, workEndMinute: 1080, minRecoveryBufferMin: 15, preferredFocusWindows: [], updatedAt: user.updatedAt };
const caches: QueryClient[] = []; let requests: Request[];
const family = "11111111-0000-4000-8000-000000000001", remoteFamily = "11111111-0000-4000-8000-000000000002";
const sessions: ApiComponents["AuthSessionListResponse"] = { items: [
  { familyId: family, deviceName: "当前浏览器", current: true, createdAt: user.createdAt, lastRefreshedAt: user.updatedAt, expiresAt: "2027-01-01T00:00:00Z" },
  { familyId: remoteFamily, deviceName: "独立 App", current: false, createdAt: user.createdAt, lastRefreshedAt: user.updatedAt, expiresAt: "2027-01-01T00:00:00Z" },
] };
const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { "Content-Type": "application/json" } });
function mount() { const cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); caches.push(cache); render(<QueryClientProvider client={cache}><MemoryRouter><ProfilePage /></MemoryRouter></QueryClientProvider>); }
beforeEach(() => {
  requests = []; vi.mocked(downloadText).mockClear(); useAuthStore.getState().setSession("access", { ...user });
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    requests.push(request); const path = new URL(request.url).pathname;
    if (path === "/api/v1/auth/me") return json(request.method === "PATCH" ? { ...user, ...JSON.parse(await request.clone().text()) } : user);
    if (path === "/api/v1/energy/profile") return json(profile);
    if (path === "/api/v1/auth/preferences") return json({ userId: user.id, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false, updatedAt: null });
    if (path === "/api/v1/workspaces") return json({ workspaces: [] });
    if (path === "/api/v1/schedule/items") return json({ items: [], baselineVersion: "1" });
    if (path === "/api/v1/review/summary") { const url = new URL(request.url); return json(emptyReviewSummary(url.searchParams.get("from")!, url.searchParams.get("to")!)); }
    if (path === "/api/v1/auth/sessions") return json({ items: sessions.items.filter(item => !requests.some(request => request.method === "DELETE" && request.url.endsWith(item.familyId))) });
    if (path.startsWith("/api/v1/auth/sessions/") && request.method === "DELETE") return new Response(null, { status: 204 });
    if (["/api/v1/goals", "/api/v1/microtasks", "/api/v1/mood/entries"].includes(path)) return json({ items: [] });
    return json({ localDay: "2026-11-19", timezone: user.timezone, computedAt: user.updatedAt, score: 37, tier: "strained", dataFreshness: "baseline_only", drivers: { summary: "基线估算" }, diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [] });
  }));
});
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });

describe("separate original profile surface", () => {
  it("shows the original profile modules without fabricating historical statistics", async () => {
    mount(); await screen.findByRole("heading", { name: "真实用户" });
    for (const name of ["近 7 天专注与认知能量", "番茄钟与认知节律微调", "免打扰与认知护盾策略", "日历与外部协同双向同步", "工作台外观与快捷指令"]) expect(screen.getByRole("heading", { name })).toBeTruthy();
    expect(await screen.findByText("近 7 天暂无精力快照或计划记录")).toBeTruthy();
    expect(screen.queryByText("94.2")).toBeNull(); expect(screen.queryByText("连续专注第 42 天")).toBeNull();
    expect(screen.getByRole("button", { name: "数字工牌" })).toBeTruthy();
  });
  it("renders only returned seven-day energy points and honest aggregate planned minutes", async () => {
    const original = globalThis.fetch;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
      const url = new URL(request.url);
      if (url.pathname === "/api/v1/review/summary") {
        requests.push(request); const from = url.searchParams.get("from")!, to = url.searchParams.get("to")!, summary = emptyReviewSummary(from, to);
        const daily: ApiComponents["ReviewEnergyDailyPoint"][] = [{ localDay: from, score: 81, tier: "peak", dataFreshness: "live_wearable", computedAt: `${from}T02:00:00Z` }, { localDay: shiftDay(from, 2), score: 52, tier: "strained", dataFreshness: "replay_demo", computedAt: `${shiftDay(from, 2)}T02:00:00Z` }];
        summary.energy = { daily, recordedDays: 2, averageScore: 66.5, peakDay: daily[0], lowestDay: daily[1] };
        summary.schedule = { totalItems: 4, completedItems: 1, pendingItems: 3, cancelledItems: 0, completionRate: .25, totalPlannedMinutes: 180, completedPlannedMinutes: 45, byCategory: [{ category: "deep_work", itemCount: 4, completedCount: 1, plannedMinutes: 180 }] };
        return json(summary);
      }
      return original(request);
    }));
    mount(); const chart = await screen.findByRole("img", { name: "近 7 天认知能量" });
    expect(chart.querySelectorAll("circle[data-day]")).toHaveLength(2); expect(chart.querySelectorAll("polyline")).toHaveLength(0);
    expect(chart.textContent).toContain("回放测试源");
    expect(screen.getByText("7 天计划 180 分钟")).toBeTruthy();
    const request = requests.find(request => request.url.includes("/review/summary"))!, url = new URL(request.url), today = localDate(new Date(), user.timezone);
    expect(url.searchParams.get("from")).toBe(shiftDay(today, -6)); expect(url.searchParams.get("to")).toBe(today);
  });
  it("exports the actual weekly summary and confirms the bounded scope", async () => {
    mount(); await userEvent.setup().click(screen.getByRole("button", { name: "导出周报" }));
    await waitFor(() => expect(downloadText).toHaveBeenCalledTimes(1));
    const report = JSON.parse(vi.mocked(downloadText).mock.calls[0][1]);
    expect(report.format).toBe("shixu-weekly-review"); expect(report.reviewSummary.energy.averageScore).toBeNull();
    expect(report.reviewSummary.to).toBe(localDate(new Date(), user.timezone));
    expect(screen.getByRole("status").textContent).toContain("近 7 天周报已导出");
  });
  it("plots actual daily planned minutes when there are no energy snapshots and leaves empty dates unfilled", async () => {
    const original = globalThis.fetch, today = localDate(new Date(), user.timezone), from = shiftDay(today, -6);
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
      const url = new URL(request.url);
      if (url.pathname === "/api/v1/review/summary") {
        const summary = emptyReviewSummary(from, today);
        summary.schedule = { totalItems: 1, completedItems: 0, pendingItems: 1, cancelledItems: 0, completionRate: 0, totalPlannedMinutes: 45, completedPlannedMinutes: 0, byCategory: [{ category: "deep_work", itemCount: 1, completedCount: 0, plannedMinutes: 45 }] };
        return json(summary);
      }
      if (url.pathname === "/api/v1/schedule/items") return json({ items: [{ id: "planned-only", userId: user.id, title: "真实计划", status: "planned", category: "deep_work", startAt: `${from}T09:00:00+08:00`, endAt: `${from}T09:45:00+08:00`, durationMinutes: 45 }] });
      return original(request);
    }));
    mount(); await userEvent.setup().click(await screen.findByText("查看每日计划时长")); const chart = await screen.findByRole("img", { name: "近 7 天每日计划时长" });
    expect(chart.querySelectorAll("circle[data-day]")).toHaveLength(1);
    expect(chart.querySelector("circle[data-day]")?.getAttribute("data-day")).toBe(from);
    expect(chart.textContent).toContain("45 分钟"); expect(chart.querySelectorAll("polyline")).toHaveLength(0);
    expect(screen.queryByRole("img", { name: "近 7 天认知能量" })).toBeNull();
    expect(screen.getByText(/近 7 天尚无精力快照/)).toBeTruthy();
  });
  it("replaces placeholder focus metrics with the real summary and identifies the seven-day scope", async () => {
    const original = globalThis.fetch;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
      const url = new URL(request.url);
      if (!url.pathname.endsWith("/review/summary")) return original(request);
      const summary = emptyReviewSummary(url.searchParams.get("from")!, url.searchParams.get("to")!);
      summary.focus = { totalFocusMinutes: 42.5, sessionCount: 2, streakDays: 3, accuracyRatio: null, daily: [{ localDay: summary.to, focusMinutes: 42.5, sessionCount: 2 }], minutesByGoalId: {} };
      return json(summary);
    }));
    mount();
    await waitFor(() => expect(screen.getByText("连续专注打卡").parentElement?.textContent).toContain("3 天"));
    const cumulative = screen.getByText("累积沉浸心流").parentElement!;
    expect(cumulative.textContent).toContain("42.5 分钟"); expect(cumulative.textContent).toContain("近 7 天");
    expect(screen.getByRole("img", { name: "近 7 天实际专注时长" })).toBeTruthy();
  });
  it("exports a secret-free account copy from all required endpoints and includes archived microtasks", async () => {
    mount(); await userEvent.setup().click(screen.getByRole("button", { name: "导出完整数据副本" }));
    await waitFor(() => expect(downloadText).toHaveBeenCalledTimes(1));
    const payload = JSON.parse(vi.mocked(downloadText).mock.calls[0][1]);
    expect(payload.format).toBe("shixu-account-data"); expect(payload.data.user.id).toBe(user.id);
    for (const name of ["energyProfile", "scheduleItems", "goals", "microtasks", "moodEntries", "reviewSummary"]) expect(payload.data).toHaveProperty(name);
    const tasks = requests.find(request => request.url.includes("/microtasks"))!; expect(new URL(tasks.url).searchParams.get("includeArchived")).toBe("true");
    const schedules = requests.filter(request => request.url.includes("/schedule/items")); expect(schedules.some(request => new URL(request.url).searchParams.get("includeCancelled") === "true")).toBe(true);
    expect(JSON.stringify(payload)).not.toContain('"accessToken"'); expect(JSON.stringify(payload)).not.toContain('"refreshToken"');
    expect(payload.scope.schedule.calendarDays).toBe(62); expect(payload.limitations).toContain("原始生理样本");
    expect(await screen.findByText(/账户数据副本已导出/)).toBeTruthy();
  });
  it("lists current and remote devices and revokes only after a second confirmation", async () => {
    mount(); const event = userEvent.setup(); await event.click(screen.getByRole("button", { name: "账号安全审计" }));
    const drawer = screen.getByRole("dialog", { name: "账号安全审计" });
    await within(drawer).findByText("独立 App"); expect(within(drawer).getByText("当前设备")).toBeTruthy();
    expect(within(drawer).getAllByRole("button", { name: /撤销此设备会话/ })).toHaveLength(1);
    await event.click(within(drawer).getByRole("button", { name: /撤销此设备会话/ }));
    expect(requests.some(request => request.method === "DELETE")).toBe(false);
    await event.click(within(drawer).getByRole("button", { name: "保留会话" }));
    expect(requests.some(request => request.method === "DELETE")).toBe(false);
    await event.click(within(drawer).getByRole("button", { name: /撤销此设备会话/ }));
    await event.click(within(drawer).getByRole("button", { name: "确认撤销会话" }));
    await waitFor(() => expect(within(drawer).queryByText("独立 App")).toBeNull());
    expect(requests.filter(request => request.method === "DELETE").map(request => new URL(request.url).pathname)).toEqual([`/api/v1/auth/sessions/${remoteFamily}`]);
    expect(within(drawer).getByText(/已签发的访问令牌/)).toBeTruthy();
  });
  it("removes app-blocking and online-calendar placeholders while correcting cloud privacy copy", async () => {
    mount(); await screen.findByRole("heading", { name: "真实用户" });
    expect(screen.queryByRole("button", { name: /添加应用/ })).toBeNull(); expect(screen.queryByText("外部在线日历")).toBeNull();
    expect(screen.getByText(/日程、目标、微任务、心境与工作节律保存在当前账户的云端/)).toBeTruthy();
    expect(screen.getByText(/界面色调、紧凑模式与编辑器草稿仅保存在当前浏览器/)).toBeTruthy();
  });
  it("edits the actual account in its own drawer and saves through the account API", async () => {
    mount(); await screen.findByRole("heading", { name: "真实用户" }); const event = userEvent.setup();
    await event.click(screen.getByRole("button", { name: "修改昵称" }));
    const drawer = screen.getByRole("dialog"); await event.clear(within(drawer).getByLabelText("显示名称")); await event.type(within(drawer).getByLabelText("显示名称"), "修改后的用户");
    await event.click(within(drawer).getByRole("button", { name: "保存账户信息" }));
    await waitFor(() => expect(useAuthStore.getState().user?.displayName).toBe("修改后的用户"));
    const request = requests.find(item => item.method === "PATCH")!;
    expect(JSON.parse(await request.clone().text())).toEqual({ displayName: "修改后的用户", timezone: "Asia/Shanghai" });
  });
  it("applies atmospheric tone and compact mode locally per account", async () => {
    mount(); await screen.findByRole("heading", { name: "真实用户" }); const event = userEvent.setup();
    await event.click(screen.getByRole("button", { name: "墨玉青绿" }));
    await event.click(screen.getByRole("checkbox", { name: /紧凑工作台模式/ }));
    expect(document.documentElement.dataset.profileTone).toBe("jade");
    expect(document.documentElement.dataset.profileCompact).toBe("true");
    expect(JSON.parse(localStorage.getItem(`shixu:profile-appearance:${user.id}`)!)).toEqual({ tone: "jade", compact: true });
  });
});
