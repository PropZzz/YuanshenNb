import "@testing-library/jest-dom/vitest";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { useFocusSession } from "./focus-session";
import { playFocusCompleteChime } from "./focus-chime";
vi.mock("./focus-chime", () => ({playFocusCompleteChime: vi.fn().mockResolvedValue(undefined)}));
import { FocusAutoStartHost } from "./focus-auto-start";
import { DEFAULT_USER_PREFERENCES } from "@/features/settings/user-preferences";
import { localDateTimeToISO } from "@/lib/datetime";

const user: ApiComponents["UserProfile"] = { id: "auto-owner", displayName: "测试", email: "auto@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-11T00:00:00Z", updatedAt: "2026-12-11T00:00:00Z" };
const start = Date.parse("2026-12-11T04:00:13Z");
const base: ApiComponents["ScheduleItemDTO"] = { id: "auto-task", userId: user.id, title: "准备发布", notes: "", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", status: "planned", startAt: new Date(start).toISOString(), endAt: new Date(start + 1800000).toISOString(), durationMinutes: 30, reminderMinutes: 0, createdAt: "2026-12-11T00:00:00Z", updatedAt: "2026-12-11T00:00:00Z" };
let items: typeof base[], patches: Request[], fail: boolean, auto: boolean, cache: QueryClient;
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
async function settle() { await act(async () => { await vi.advanceTimersByTimeAsync(10); }); }
async function at(time: number) { await act(async () => { await vi.advanceTimersByTimeAsync(time - Date.now()); }); await settle(); }
function mount(nested = false) { return render(<QueryClientProvider client={cache}><MemoryRouter initialEntries={["/calendar"]}><FocusAutoStartHost>{nested ? <FocusAutoStartHost><span>专注页</span></FocusAutoStartHost> : <span>工作台</span>}</FocusAutoStartHost></MemoryRouter></QueryClientProvider>); }
beforeEach(() => {
 vi.mocked(playFocusCompleteChime).mockClear();
 vi.useFakeTimers(); vi.setSystemTime(start - 360000);
 useAuthStore.getState().setSession("auto-token", user); items = [{...base}]; patches = []; fail = false; auto = true;
 cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
 vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
  if (request.method === "PATCH") { patches.push(request); return fail ? json({ status: 503, title: "暂时离线", detail: "状态更新失败" }, 503) : json({ item: {...items[0], status: "in_progress"}, baselineVersion: "v" }); }
  if (new URL(request.url).pathname.endsWith("/auth/preferences")) return json({ ...DEFAULT_USER_PREFERENCES, autoStartScheduledFocus: auto, userId: useAuthStore.getState().user?.id, updatedAt: null });
  return json({ items, baselineVersion: "v" });
 }));
});
afterEach(() => { cleanup(); cache.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); vi.useRealTimers(); });

it("wakes exactly at the lead boundary and counts down seconds", async () => {
 mount(); await settle(); expect(screen.queryByRole("dialog")).toBeNull();
 await at(start - 300000); expect(screen.getByRole("dialog")).toHaveTextContent("准备发布"); expect(screen.getByText(/04:59|05:00/)).toBeTruthy();
 await at(start - 268000); expect(screen.getByText(/04:2[78]/)).toBeTruthy();
});
it("positive item reminder overrides the preference fallback", async () => {
 items[0] = {...base, reminderMinutes: 2}; mount(); await settle(); await at(start - 300000); expect(screen.queryByRole("dialog")).toBeNull();
 await at(start - 120000); expect(screen.getByRole("dialog")).toBeTruthy();
});
it("starts immediately once, closes the prompt and never re-arms after pause", async () => {
 mount(); await settle(); await at(start - 300000); fireEvent.click(screen.getByRole("button", {name: "立即开始"})); await settle();
 expect(patches).toHaveLength(1); expect(useFocusSession.getState().run?.startedAt).toBeLessThan(start); expect(screen.queryByRole("dialog")).toBeNull();
 act(() => { useFocusSession.getState().pause(); }); await at(start + 1000); expect(useFocusSession.getState().startedAt).toBeNull(); expect(patches).toHaveLength(1);
});
it("skips an occurrence but accepts a rescheduled start time", async () => {
 mount(); await settle(); await at(start - 300000); fireEvent.click(screen.getByRole("button", {name: "跳过本次自动开始"})); await at(start + 1000); expect(patches).toHaveLength(0);
 items = [{...base, startAt: new Date(start + 120000).toISOString()}]; await act(async () => { await cache.invalidateQueries(); }); await settle(); expect(screen.getByRole("dialog")).toBeTruthy();
});
it("automatically patches at start with actual time and remaining duration, once with nested hosts", async () => {
 mount(true); await settle(); await at(start + 1000); expect(patches).toHaveLength(1); expect(await patches[0].clone().json()).toEqual({status: "in_progress"}); expect(patches[0].headers.get("X-Expected-Updated-At")).toBe(base.updatedAt);
 const run = useFocusSession.getState().run!; expect(run.startedAt).toBeGreaterThanOrEqual(start); expect(run.totalSeconds).toBeLessThanOrEqual(1800);
 expect(screen.getByRole("status")).toHaveTextContent("自动开始专注");
 act(() => { useFocusSession.getState().pause(); }); await at(start + 30000); expect(useFocusSession.getState().startedAt).toBeNull(); expect(patches).toHaveLength(1);
});
it.each(["scheduled", "custom", "rest"])("never interrupts a running %s session and requires an explicit switch", async kind => {
 act(() => { const s = useFocusSession.getState(); s.choose(user.id, "other"); s.start(user.id, "other", base.startAt, {title: "当前事务", custom: kind === "custom"}); if (kind === "rest") { s.pause(); s.beginRest(300, "short"); } });
 const original = useFocusSession.getState().run?.key ?? useFocusSession.getState().rest?.key; mount(); await settle(); await at(start);
 expect(patches).toHaveLength(0); expect(screen.getByRole("dialog")).toHaveTextContent(/当前正在/);
 expect(useFocusSession.getState().run?.key ?? useFocusSession.getState().rest?.key).toBe(original);
 fireEvent.click(screen.getByRole("button", {name: /继续当前/})); await at(start + 10000); expect(patches).toHaveLength(0);
});
it("failed PATCH is terminal until the user retries", async () => {
 fail = true; mount(); await settle(); await at(start + 1); expect(patches).toHaveLength(1); expect(screen.getByRole("dialog")).toHaveTextContent(/失败/);
 await at(start + 30000); expect(patches).toHaveLength(1); expect(useFocusSession.getState().run).toBeNull();
 fail = false; fireEvent.click(screen.getByRole("button", {name: "手动重试开始"})); await settle(); expect(patches).toHaveLength(2); expect(useFocusSession.getState().run).not.toBeNull();
});
it("late entry asks before timing; no backdating measured start", async () => {
 vi.setSystemTime(start + 600001); mount(); await settle(); expect(patches).toHaveLength(0); expect(screen.getByRole("dialog")).toHaveTextContent(/已开始 10 分钟/);
 fireEvent.click(screen.getByRole("button", {name: "立即开始"})); await settle(); expect(useFocusSession.getState().run?.startedAt).toBeGreaterThan(start + 600000);
});
it("disabled auto start still prompts but never starts itself", async () => {
 auto = false; mount(); await settle(); await at(start - 100000); expect(screen.getByRole("dialog")).not.toHaveTextContent("准时自动开始");
 await at(start + 10000); expect(patches).toHaveLength(0); expect(useFocusSession.getState().run).toBeNull();
});
it("reconciles immediately after focus and visibility resume", async () => {
 mount(); await settle(); vi.setSystemTime(start + 20000); fireEvent.focus(window); fireEvent(document, new Event("visibilitychange")); await settle(); expect(patches).toHaveLength(1);
});
it("clears skipped records on a same-owner new session epoch", async () => {
 mount(); await settle(); await at(start - 300000); fireEvent.click(screen.getByRole("button", {name: "跳过本次自动开始"}));
 act(() => { useAuthStore.getState().setSession("new-token", user); }); await settle(); expect(screen.getByRole("dialog")).toBeTruthy();
});
it("filters recovery, foreign accounts, invalid and completed intervals", async () => {
 items = [{...base, category: "recovery"}, {...base, id: "foreign", userId: "other"}, {...base, id: "bad", endAt: "invalid"}, {...base, id: "done", status: "completed"}];
 mount(); await settle(); await at(start + 1000); expect(patches).toHaveLength(0); expect(screen.queryByRole("dialog")).toBeNull();
});

it.each(["UTC", "Asia/Shanghai", "America/New_York"])("guest auto start respects %s and makes no network writes", async timezone => {
 useAuthStore.getState().enterGuestPreview();
 const guest = {...useAuthStore.getState().user!, timezone};
 useAuthStore.setState({user: guest});
 const guestStart = Date.parse(localDateTimeToISO("2026-12-11T09:00", timezone));
 vi.setSystemTime(guestStart - 30000);
 mount(); await settle(); await at(guestStart + 1000);
 expect(useFocusSession.getState().run?.ownerId).toBe(guest.id);
 expect(useFocusSession.getState().run?.startedAt).toBeGreaterThanOrEqual(guestStart);
 expect(vi.mocked(fetch)).not.toHaveBeenCalled();
});
it("explicit conflict switch records the measured segment before starting the new task", async () => {
 act(() => { const s = useFocusSession.getState(); s.start(user.id, "previous", base.startAt, {title: "原专注"}); });
 mount(); await settle(); await at(start - 200000);
 fireEvent.click(screen.getByRole("button", {name: "结束当前并切换开始新日程"})); await settle();
 expect(useFocusSession.getState().run?.scheduleItemId).toBe(base.id); expect(patches).toHaveLength(1);
});
it("drops an old session's delayed PATCH response without arming the new account", async () => {
 let complete!: (response: Response) => void;
 vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
  if (request.method === "PATCH") { patches.push(request); return new Promise<Response>(resolve => { complete = resolve; }); }
  if (new URL(request.url).pathname.endsWith("/auth/preferences")) return json({ ...DEFAULT_USER_PREFERENCES, userId: useAuthStore.getState().user?.id, updatedAt: null });
  return json({items});
 }));
 mount(); await settle(); await at(start + 1); expect(patches).toHaveLength(1);
 act(() => { useAuthStore.getState().setSession("other-account", {...user, id: "other-owner"}); }); await settle();
 await act(async () => { complete(json({item: {...base, status: "in_progress"}})); }); await settle();
 expect(useFocusSession.getState().run).toBeNull(); expect(screen.queryByRole("dialog")).toBeNull(); expect(patches).toHaveLength(1);
});

it("stale occurrence version fails once without changing the active timer", async () => {
 vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
  if (request.method === "PATCH") { patches.push(request); return json({status: 409, title: "日程已被其他设备修改", code: "CONFLICT"}, 409); }
  if (new URL(request.url).pathname.endsWith("/auth/preferences")) return json({...DEFAULT_USER_PREFERENCES, userId: user.id, updatedAt: null});
  return json({items});
 }));
 mount(); await settle(); await at(start + 1); expect(patches).toHaveLength(1); expect(patches[0].headers.get("X-Expected-Updated-At")).toBe(base.updatedAt);
 expect(useFocusSession.getState().run).toBeNull(); await at(start + 30000); expect(patches).toHaveLength(1); expect(screen.getByRole("dialog")).toHaveTextContent("失败");
});

it("completes a globally started countdown with one chime while another view is open", async () => {
 mount(); await settle(); await at(start + 1); expect(useFocusSession.getState().run).not.toBeNull();
 await at(start + 1800001); expect(playFocusCompleteChime).toHaveBeenCalledTimes(1);
 fireEvent.focus(window); await settle(); expect(playFocusCompleteChime).toHaveBeenCalledTimes(1);
 expect(screen.getByRole("status")).toHaveTextContent("专注倒计时已结束");
});

it("刷新恢复的暂停计时不被开场一分钟内的自动开始覆盖", async () => {
 vi.setSystemTime(start+15000);
 useFocusSession.setState({ownerId:user.id,itemId:base.id,itemStartAt:base.startAt,savedSeconds:12,recovered:true,startedAt:null});
 mount(); await settle(); await settle();
 expect(patches).toHaveLength(0);
 expect(useFocusSession.getState().startedAt).toBeNull();
 expect(screen.queryByRole("dialog")).toBeNull();
});
