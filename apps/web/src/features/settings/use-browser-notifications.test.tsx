import { act, cleanup, fireEvent, render, renderHook, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { queryKeys } from "@/api/query-keys";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { useFocusSession } from "@/features/focus/focus-session";
import { DEFAULT_USER_PREFERENCES, usePreferencesEditor } from "./user-preferences";
import { BrowserNotificationControls } from "./browser-notification-controls";
import { getBrowserNotificationStatus, notifyFocusCompletion, useBrowserNotifications } from "./use-browser-notifications";

const user = { id: "notification-owner", displayName: "提醒用户", email: "notification@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const notifications = vi.fn(), requestPermission = vi.fn();
let permission: NotificationPermission;
class FakeNotification {
  static get permission() { return permission; }
  static requestPermission = requestPermission;
  constructor(title: string, options: NotificationOptions) { notifications(title, options); }
}
let cache: QueryClient;
const json = (value: unknown) => new Response(JSON.stringify(value), { headers: { "Content-Type": "application/json" } });
function item(patch: Partial<ApiComponents["ScheduleItemDTO"]> = {}): ApiComponents["ScheduleItemDTO"] {
  return { id: "reminder-item", userId: user.id, title: "项目评审", notes: "", category: "meeting", cognitiveLoad: "medium", flexibility: "hard_locked", status: "planned", startAt: "2026-12-05T04:10:00Z", endAt: "2026-12-05T04:40:00Z", durationMinutes: 30, reminderMinutes: 5, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z", ...patch };
}
function identity() { return { ownerId: user.id, sessionEpoch: useAuthStore.getState().sessionEpoch }; }
function seed(enabled = true) { cache.setQueryData(queryKeys.preferences.all(user.id, identity().sessionEpoch), { userId: user.id, ...DEFAULT_USER_PREFERENCES, browserNotificationsEnabled: enabled, updatedAt: null }); }
function wrapper({ children }: { children: ReactNode }) { return <QueryClientProvider client={cache}>{children}</QueryClientProvider>; }
async function mount(items: ApiComponents["ScheduleItemDTO"][] = [item()], enabled = true) {
  seed(enabled); vi.stubGlobal("fetch", vi.fn(async () => json({ items, baselineLocalDay: "2026-12-05", baselineVersion: "v1" })));
  const hook = renderHook(() => useBrowserNotifications(), { wrapper });
  await act(async () => { await vi.advanceTimersByTimeAsync(0); });
  return hook;
}
beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(new Date("2026-12-05T04:00:00Z")); sessionStorage.clear(); notifications.mockReset(); requestPermission.mockReset(); permission = "granted"; vi.stubGlobal("Notification", FakeNotification); vi.stubGlobal("isSecureContext", true); useAuthStore.getState().setSession("notification-token", user); cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); });
afterEach(() => { cleanup(); cache.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("explicit browser notifications", () => {
  it("feature-detects unsupported and insecure contexts without prompting", () => {
    expect(getBrowserNotificationStatus()).toBe("granted");
    vi.stubGlobal("isSecureContext", false); expect(getBrowserNotificationStatus()).toBe("unsupported");
    vi.stubGlobal("Notification", undefined); expect(getBrowserNotificationStatus()).toBe("unsupported");
    expect(requestPermission).not.toHaveBeenCalled();
  });
  it("does not request permission on mounting, refresh, or a countdown completion", async () => {
    permission = "default"; await mount();
    expect(notifyFocusCompletion({ ...identity(), segmentId: "segment", title: "写论文" })).toBe(false);
    expect(requestPermission).not.toHaveBeenCalled(); expect(notifications).not.toHaveBeenCalled();
  });
  it("sends only once per focus segment with the saved toggle and an already granted permission", async () => {
    await mount([]); const event = { ...identity(), segmentId: "segment", title: "写论文" };
    expect(notifyFocusCompletion(event)).toBe(true); expect(notifyFocusCompletion(event)).toBe(false);
    expect(notifications).toHaveBeenCalledTimes(1); expect(notifications.mock.calls[0][1].body).toContain("写论文");
    act(() => seed(false)); expect(notifyFocusCompletion({ ...event, segmentId: "next" })).toBe(false);
  });
  it("schedules an occurrence once and deduplicates across coordinator remounts", async () => {
    const hook = await mount(); await act(async () => { await vi.advanceTimersByTimeAsync(5 * 60_000); });
    expect(notifications).toHaveBeenCalledTimes(1); expect(notifications.mock.calls[0][1].body).toContain("项目评审");
    hook.unmount(); await mount(); await act(async () => { await vi.advanceTimersByTimeAsync(1_000); });
    expect(notifications).toHaveBeenCalledTimes(1);
  });
  it("ignores obsolete, completed, cancelled, and foreign-owner items", async () => {
    await mount([item({ id: "past", startAt: "2026-12-05T03:59:00Z" }), item({ id: "completed", status: "completed" }), item({ id: "cancelled", status: "cancelled" }), item({ id: "foreign", userId: "other-owner" })]);
    await act(async () => { await vi.advanceTimersByTimeAsync(10 * 60_000); });
    expect(notifications).not.toHaveBeenCalled();
  });
  it("clears queued reminders and focus callbacks after an account epoch changes", async () => {
    await mount(); const previous = identity();
    act(() => useAuthStore.getState().setSession("same-owner-new-login", user));
    await act(async () => { await vi.advanceTimersByTimeAsync(10 * 60_000); });
    expect(notifyFocusCompletion({ ...previous, segmentId: "old-segment", title: "旧账户" })).toBe(false);
    expect(notifications).not.toHaveBeenCalled();
  });
  it("cancels a queued occurrence when the schedule query marks it completed", async () => {
    await mount();
    vi.stubGlobal("fetch", vi.fn(async () => json({ items: [item({ status: "completed" })], baselineLocalDay: "2026-12-05", baselineVersion: "v2" })));
    act(() => cache.setQueriesData<ApiComponents["ScheduleItemListResponse"]>({ queryKey: queryKeys.schedule.itemsRoot }, previous => previous && ({ ...previous, items: [item({ status: "completed" })] })));
    await act(async () => { await vi.advanceTimersByTimeAsync(10 * 60_000); });
    expect(notifications).not.toHaveBeenCalled();
  });
  it("recovers after visibility resumes but never delivers after the event has started", async () => {
    await mount(); vi.setSystemTime(new Date("2026-12-05T04:07:00Z"));
    await act(async () => { document.dispatchEvent(new Event("visibilitychange")); await vi.advanceTimersByTimeAsync(0); });
    expect(notifications).toHaveBeenCalledTimes(1);
    notifications.mockClear(); await mount([item({ id: "late" })]); vi.setSystemTime(new Date("2026-12-05T04:11:00Z"));
    await act(async () => { document.dispatchEvent(new Event("visibilitychange")); await vi.advanceTimersByTimeAsync(0); });
    expect(notifications).not.toHaveBeenCalled();
  });
  it("reports constructor failures honestly and permits another attempt instead of marking delivery", async () => {
    const hook = await mount([]); notifications.mockImplementationOnce(() => { throw new TypeError("not supported"); });
    const event = { ...identity(), segmentId: "segment", title: "写论文" };
    act(() => { expect(notifyFocusCompletion(event)).toBe(false); });
    expect(hook.result.current.error).toContain("当前浏览器无法显示桌面提醒");
    act(() => { expect(notifyFocusCompletion(event)).toBe(true); });
  });
  it("keeps guest and disabled reminders offline and never asks for permission", async () => {
    await mount([], false); expect(fetch).not.toHaveBeenCalled();
    cleanup(); useAuthStore.getState().enterGuestPreview(); const network = vi.fn(); vi.stubGlobal("fetch", network);
    renderHook(() => useBrowserNotifications(), { wrapper }); await act(async () => { await vi.advanceTimersByTimeAsync(0); });
    expect(network).not.toHaveBeenCalled(); expect(requestPermission).not.toHaveBeenCalled(); expect(notifications).not.toHaveBeenCalled();
  });
  it("notifies a running countdown at its deadline without a focus page and cancels it on pause", async () => {
    await mount([]);
    act(() => { useFocusSession.getState().setMode("countdown"); useFocusSession.getState().start(user.id, "countdown-item", new Date().toISOString(), { title: "跨页面专注", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(59_000); }); expect(notifications).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1_000); }); expect(notifications).toHaveBeenCalledTimes(1); expect(notifications.mock.calls[0][1].body).toContain("跨页面专注");
    const run = useFocusSession.getState().run!;
    expect(notifyFocusCompletion({ ...identity(), segmentId: run.countdownCycleId, title: run.title })).toBe(false);
    act(() => { useFocusSession.getState().pause(); useFocusSession.getState().choose(user.id, "next-countdown"); useFocusSession.getState().start(user.id, "next-countdown", new Date().toISOString(), { title: "暂停专注", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(10_000); }); act(() => { useFocusSession.getState().pause(); });
    await act(async () => { await vi.advanceTimersByTimeAsync(60_000); }); expect(notifications).toHaveBeenCalledTimes(1);
  });
  it("subtracts previous running seconds when resuming a countdown", async () => {
    await mount([]);
    act(() => { useFocusSession.getState().setMode("countdown"); useFocusSession.getState().start(user.id, "resume-item", new Date().toISOString(), { title: "继续专注", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(30_000); }); act(() => { useFocusSession.getState().pause(); });
    await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
    act(() => { useFocusSession.getState().start(user.id, "resume-item", new Date().toISOString(), { title: "继续专注", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(29_000); }); expect(notifications).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1_000); }); expect(notifications).toHaveBeenCalledTimes(1);
  });
  it("bounds long countdown timers to the browser timeout limit", async () => {
    await mount([]); const timer = vi.spyOn(globalThis, "setTimeout");
    act(() => { useFocusSession.getState().setMode("countdown"); useFocusSession.getState().start(user.id, "long-countdown", new Date().toISOString(), { title: "长计时", totalSeconds: 2_147_484 }); });
    const delays = timer.mock.calls.map(call => Number(call[1] ?? 0));
    expect(delays).toContain(2_147_483_647); expect(Math.max(...delays)).toBeLessThanOrEqual(2_147_483_647);
    await act(async () => { await vi.advanceTimersByTimeAsync(1_000); }); expect(notifications).not.toHaveBeenCalled(); timer.mockRestore();
  });
  it("reconciles completed schedules before resuming reminders after suspension", async () => {
    await mount(); vi.stubGlobal("fetch", vi.fn(async () => json({ items: [item({ status: "completed" })], baselineLocalDay: "2026-12-05", baselineVersion: "v2" })));
    vi.setSystemTime(new Date("2026-12-05T04:07:00Z"));
    await act(async () => { document.dispatchEvent(new Event("visibilitychange")); await vi.advanceTimersByTimeAsync(0); });
    expect(notifications).not.toHaveBeenCalled();
  });
  it.each([false, true])("starts reminders after an explicit grant and save without a focus event when the saved toggle was %s", async enabled => {
    permission = "default"; seed(enabled);
    requestPermission.mockImplementation(async () => { permission = "granted"; return permission; });
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
      if (new URL(request.url).pathname === "/api/v1/auth/preferences") return json({ userId: user.id, ...DEFAULT_USER_PREFERENCES, ...(request.method === "PUT" ? JSON.parse(await request.clone().text()) : {}), updatedAt: null });
      return json({ items: [item()], baselineLocalDay: "2026-12-05", baselineVersion: "v1" });
    }));
    function Settings() { const editor = usePreferencesEditor(); useBrowserNotifications(); return <><BrowserNotificationControls editor={editor} /><button onClick={() => { void editor.save(); }}>保存提醒</button></>; }
    render(<Settings />, { wrapper });
    await act(async () => { fireEvent.click(screen.getByRole("checkbox", { name: "浏览器桌面提醒" })); await vi.advanceTimersByTimeAsync(0); });
    await act(async () => { fireEvent.click(screen.getByRole("button", { name: "保存提醒" })); await vi.advanceTimersByTimeAsync(0); });
    act(() => { useFocusSession.getState().setMode("countdown"); useFocusSession.getState().start(user.id, "granted-countdown", new Date().toISOString(), { title: "立即生效", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });
    expect(notifications).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(4 * 60_000); });
    expect(notifications).toHaveBeenCalledTimes(2); expect(requestPermission).toHaveBeenCalledTimes(1);
  });
  it("uses the cloud lead fallback for zero-minute reminders and deduplicates at start", async () => {
    await mount([item({ startAt: "2026-12-05T04:01:00Z", reminderMinutes: 0 })]);
    await act(async () => { await vi.advanceTimersByTimeAsync(60_000); });
    expect(notifications).toHaveBeenCalledTimes(1);
    expect(notifications.mock.calls[0][1].body).toContain("5 分钟");
  });
  it("does not notify a completed countdown again when the same work cycle resumes", async () => {
    await mount([]);
    act(() => { useFocusSession.getState().setMode("countdown"); useFocusSession.getState().start(user.id, "completed-cycle", new Date().toISOString(), { title: "同一轮专注", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(60_000); }); expect(notifications).toHaveBeenCalledTimes(1);
    act(() => { useFocusSession.getState().pause(); });
    act(() => { useFocusSession.getState().start(user.id, "completed-cycle", new Date().toISOString(), { title: "同一轮专注", totalSeconds: 60 }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(1_000); });
    expect(notifications).toHaveBeenCalledTimes(1);
  });
});
