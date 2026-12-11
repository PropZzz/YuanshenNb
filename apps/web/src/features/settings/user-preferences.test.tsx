import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { queryKeys } from "@/api/query-keys";
import { DEFAULT_USER_PREFERENCES, usePreferencesEditor, useUserPreferences } from "./user-preferences";

const user = { id: "preferences-owner", displayName: "偏好用户", email: "preferences@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const defaults = { autoStartScheduledFocus: true, focusLeadNoticeMinutes: 5, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false };
const dto = (patch = {}, ownerId = user.id) => ({ userId: ownerId, ...defaults, ...patch, updatedAt: null });
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
let cache: QueryClient;
function wrapper({ children }: { children: ReactNode }) { return <QueryClientProvider client={cache}>{children}</QueryClientProvider>; }
beforeEach(() => { useAuthStore.getState().setSession("preferences-token", user); cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); });
afterEach(() => { cleanup(); cache.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });

describe("account cloud preferences", () => {
  it("uses exact safe defaults before a cloud response and never asks notification permission", async () => {
    const requestPermission = vi.fn(); vi.stubGlobal("Notification", { permission: "default", requestPermission });
    vi.stubGlobal("fetch", vi.fn(async () => json(dto())));
    const hook = renderHook(() => useUserPreferences(), { wrapper });
    expect(DEFAULT_USER_PREFERENCES).toEqual(defaults);
    expect(hook.result.current.preferences).toEqual(defaults);
    await waitFor(() => expect(hook.result.current.data?.userId).toBe(user.id));
    expect(requestPermission).not.toHaveBeenCalled();
  });
  it("sends every preference field in PUT and caches the validated owner response", async () => {
    const requests: Request[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); return json(request.method === "PUT" ? dto(JSON.parse(await request.clone().text())) : dto()); }));
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(hook.result.current.isLoading).toBe(false));
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, defaultFocusMinutes: 40, quietDuringFocus: true }));
    await act(async () => { await hook.result.current.save(); });
    const put = requests.find(request => request.method === "PUT")!;
    expect(new URL(put.url).pathname).toBe("/api/v1/auth/preferences");
    expect(JSON.parse(await put.clone().text())).toEqual({ ...defaults, defaultFocusMinutes: 40, quietDuringFocus: true });
    expect(cache.getQueryData(queryKeys.preferences.all(user.id, useAuthStore.getState().sessionEpoch))).toEqual(dto({ defaultFocusMinutes: 40, quietDuringFocus: true }));
    expect(hook.result.current.dirty).toBe(false);
  });
  it.each([ ["focusLeadNoticeMinutes", 0], ["focusLeadNoticeMinutes", 31], ["defaultFocusMinutes", 14], ["defaultFocusMinutes", 91], ["shortBreakMinutes", 0], ["shortBreakMinutes", 31], ["longBreakMinutes", 4], ["longBreakMinutes", 61], ["longBreakInterval", 1], ["longBreakInterval", 9], ["longBreakInterval", 2.5] ])("rejects invalid %s=%s before a request", async (field, value) => {
    const fetch = vi.fn(async () => json(dto())); vi.stubGlobal("fetch", fetch);
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(hook.result.current.isLoading).toBe(false));
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, [field]: value }));
    await act(async () => { await expect(hook.result.current.save()).rejects.toThrow(/范围|整数/); });
    expect(fetch).toHaveBeenCalledTimes(1);
  });
  it("keeps editable values and a visible error after a failed save", async () => {
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "PUT" ? json({ title: "Unavailable", detail: "偏好保存失败", status: 503, code: "SERVICE_UNAVAILABLE" }, 503) : json(dto())));
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(hook.result.current.isLoading).toBe(false));
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, shortBreakMinutes: 8 }));
    await act(async () => { await expect(hook.result.current.save()).rejects.toBeTruthy(); });
    expect(hook.result.current.draft.shortBreakMinutes).toBe(8);
    await waitFor(() => expect(hook.result.current.error).toBeTruthy());
    expect(hook.result.current.dirty).toBe(true);
  });
  it("does not replace dirty input when another editor saves or the query refreshes", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(dto())));
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(hook.result.current.isLoading).toBe(false));
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, longBreakMinutes: 20 }));
    act(() => cache.setQueryData(queryKeys.preferences.all(user.id, useAuthStore.getState().sessionEpoch), dto({ longBreakMinutes: 30 })));
    expect(hook.result.current.draft.longBreakMinutes).toBe(20);
  });
  it("rejects a foreign-owner response and keeps notifications safely disabled", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(dto({ browserNotificationsEnabled: true }, "other-owner"))));
    const hook = renderHook(() => useUserPreferences(), { wrapper });
    await waitFor(() => expect(hook.result.current.isError).toBe(true));
    expect(hook.result.current.preferences.browserNotificationsEnabled).toBe(false);
  });
  it("does not replace existing cloud preferences with defaults when the read failed", async () => {
    const fetch = vi.fn(async () => json({ status: 503 }, 503)); vi.stubGlobal("fetch", fetch);
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(hook.result.current.isError).toBe(true));
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, quietDuringFocus: true }));
    await act(async () => { await expect(hook.result.current.save()).rejects.toThrow(/读取云端偏好/); });
    expect(fetch).toHaveBeenCalledTimes(1);
  });
  it("drops late reads and unsaved drafts after an account or same-account epoch change", async () => {
    let resolveOld!: (value: Response) => void;
    vi.stubGlobal("fetch", vi.fn((request: Request) => request.headers.get("Authorization") === "Bearer preferences-token" ? new Promise<Response>(resolve => { resolveOld = resolve; }) : Promise.resolve(json(dto({ defaultFocusMinutes: 55 })))));
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(resolveOld).toBeTruthy());
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, defaultFocusMinutes: 70 }));
    act(() => useAuthStore.getState().setSession("new-session-token", user));
    await waitFor(() => expect(hook.result.current.draft.defaultFocusMinutes).toBe(55));
    await act(async () => { resolveOld(json(dto({ defaultFocusMinutes: 80, browserNotificationsEnabled: true }))); });
    expect(hook.result.current.draft.defaultFocusMinutes).toBe(55);
    expect(hook.result.current.draft.browserNotificationsEnabled).toBe(false);
  });
  it("routes guest writes to the standard local 403 without any network request", async () => {
    useAuthStore.getState().enterGuestPreview(); const fetch = vi.fn(); vi.stubGlobal("fetch", fetch);
    const hook = renderHook(() => usePreferencesEditor(), { wrapper });
    await waitFor(() => expect(hook.result.current.isLoading).toBe(false));
    act(() => hook.result.current.setDraft({ ...hook.result.current.draft, defaultFocusMinutes: 30 }));
    await act(async () => { await expect(hook.result.current.save()).rejects.toMatchObject({ status: 403 }); });
    expect(fetch).not.toHaveBeenCalled();
  });
});

it("normalizes old cloud responses with explicit scheduled-focus defaults", async () => {
 const legacy: Record<string, unknown> = dto(); delete legacy.autoStartScheduledFocus; delete legacy.focusLeadNoticeMinutes;
 vi.stubGlobal("fetch", vi.fn(async () => json(legacy)));
 const hook = renderHook(() => useUserPreferences(), {wrapper});
 await waitFor(() => expect(hook.result.current.isSuccess).toBe(true));
 expect(hook.result.current.preferences.autoStartScheduledFocus).toBe(true);
 expect(hook.result.current.preferences.focusLeadNoticeMinutes).toBe(5);
});
