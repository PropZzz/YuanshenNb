import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { PreferencesDrawer } from "./preferences-drawer";
import { DEFAULT_USER_PREFERENCES } from "./user-preferences";

const user: ApiComponents["UserProfile"] = { id: "preferences-user", displayName: "测试用户", email: "preference@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" };
const caches: QueryClient[] = [];
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const preferences = (patch = {}) => ({ userId: user.id, ...DEFAULT_USER_PREFERENCES, ...patch, updatedAt: null });
const requestPermission = vi.fn();
let permission: NotificationPermission;
class BrowserNotification { static get permission() { return permission; } static requestPermission = requestPermission; }
function mount(onClose = vi.fn()) {
  const cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  caches.push(cache);
  return { ...render(<QueryClientProvider client={cache}><PreferencesDrawer open onClose={onClose} /></QueryClientProvider>), onClose };
}
beforeEach(() => { useAuthStore.getState().setSession("access", { ...user }); permission = "default"; requestPermission.mockReset(); vi.stubGlobal("Notification", BrowserNotification); vi.stubGlobal("isSecureContext", true); vi.stubGlobal("fetch", vi.fn(async () => json(preferences()))); });
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); document.documentElement.classList.remove("dark"); });

describe("original independent preferences drawer", () => {
  it("previews a theme without persisting it and restores the saved theme on close", async () => {
    const fetch = vi.fn(async () => json(preferences())); vi.stubGlobal("fetch", fetch);
    const { onClose } = mount(); const event = userEvent.setup();
    await event.click(screen.getByRole("button", { name: "深色模式" }));
    expect(document.documentElement.classList.contains("dark")).toBe(true);
    expect(useAuthStore.getState().user?.themeMode).toBe("light");
    expect(fetch.mock.calls.length).toBe(1);
    expect(requestPermission).not.toHaveBeenCalled();
    await event.click(within(screen.getByRole("dialog")).getByRole("button", { name: "关闭" }));
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(document.documentElement.classList.contains("dark")).toBe(false);
  });
  it("describes the current language and page-open notification limitations honestly", async () => {
    mount();
    for (const name of ["语言与国际化", "系统通知与外部提醒", "外观模式与强调色", "时序引擎行为偏好"]) expect(screen.getByRole("heading", { name })).toBeTruthy();
    expect(screen.getByText("当前界面使用简体中文，暂不支持切换语言。")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /English|简体中文/ })).toBeNull();
    await waitFor(() => expect((screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement).disabled).toBe(false));
    expect(screen.getByText(/关闭页面后不会推送/)).toBeTruthy();
    expect((screen.getByRole("button", { name: "截止橙 #E5A15B" }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByText("重排前显示代价比较确认")).toBeTruthy();
  });
  it("persists only the supported theme after explicit save", async () => {
    const requests: Request[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); return json(request.method === "GET" ? preferences() : { ...user, themeMode: "dark" }); }));
    const { onClose } = mount(); const event = userEvent.setup();
    await event.click(screen.getByRole("button", { name: "深色模式" }));
    await event.click(screen.getByRole("button", { name: "保存并应用配置" }));
    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1));
    const writes = requests.filter(request => request.method !== "GET");
    expect(writes.length).toBe(1); expect(writes[0].method).toBe("PATCH");
    expect(new URL(writes[0].url).pathname).toBe("/api/v1/auth/me");
    expect(JSON.parse(await writes[0].clone().text())).toEqual({ themeMode: "dark" });
    expect(useAuthStore.getState().user?.themeMode).toBe("dark");
  });
  it("leaves an unsuccessful save open and rolls the preview back when dismissed", async () => {
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "GET" ? json(preferences()) : json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", code: "SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, detail: "外观保存失败" }, 503)));
    const { onClose } = mount(); const event = userEvent.setup();
    await event.click(screen.getByRole("button", { name: "深色模式" })); await event.click(screen.getByRole("button", { name: "保存并应用配置" }));
    expect((await screen.findByRole("alert")).textContent).toContain("外观保存失败");
    expect(onClose).not.toHaveBeenCalled(); expect(useAuthStore.getState().themeMode).toBe("light");
    await event.click(within(screen.getByRole("dialog")).getByRole("button", { name: "关闭" }));
    expect(document.documentElement.classList.contains("dark")).toBe(false);
  });
});

describe("explicit cloud notification preferences", () => {
  it("requests permission only after enabling and saves the whole preferences document", async () => {
    requestPermission.mockImplementation(async () => { permission = "granted"; return permission; });
    const puts: unknown[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { if (request.method === "PUT") { const body = JSON.parse(await request.clone().text()); puts.push(body); return json(preferences(body)); } return json(preferences()); }));
    const { onClose } = mount(); const event = userEvent.setup();
    await waitFor(() => expect((screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement).disabled).toBe(false));
    expect(requestPermission).not.toHaveBeenCalled();
    await event.click(screen.getByRole("checkbox", { name: "浏览器桌面提醒" }));
    expect(requestPermission).toHaveBeenCalledTimes(1);
    await event.click(screen.getByRole("checkbox", { name: "专注时段免打扰" }));
    await event.click(screen.getByRole("button", { name: "保存并应用配置" }));
    await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
    expect(puts).toEqual([{ ...DEFAULT_USER_PREFERENCES, browserNotificationsEnabled: true, quietDuringFocus: true }]);
  });
  it.each(["denied", "default"] as const)("never appears enabled when permission is %s", async result => {
    requestPermission.mockResolvedValue(result); mount(); const event = userEvent.setup();
    const checkbox = screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement;
    await waitFor(() => expect(checkbox.disabled).toBe(false)); await event.click(checkbox);
    expect(checkbox.checked).toBe(false); expect(screen.getByText(/桌面提醒未开启/)).toBeTruthy();
  });
  it("explains unsupported browsers without requesting permission", async () => {
    vi.stubGlobal("Notification", undefined); mount(); const event = userEvent.setup();
    const checkbox = screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement;
    await waitFor(() => expect(checkbox.disabled).toBe(false)); await event.click(checkbox);
    expect(checkbox.checked).toBe(false); expect(requestPermission).not.toHaveBeenCalled(); expect(screen.getByText(/当前浏览器不支持桌面提醒/)).toBeTruthy();
  });
  it("keeps guest enabling local, read-only and free of permission prompts", async () => {
    useAuthStore.getState().enterGuestPreview(); const network = vi.fn(); vi.stubGlobal("fetch", network); mount(); const event = userEvent.setup();
    const checkbox = screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement;
    await waitFor(() => expect(checkbox.disabled).toBe(false)); await event.click(checkbox);
    expect((await screen.findByRole("alert")).textContent).toMatch(/游客/); expect(checkbox.checked).toBe(false);
    expect(network).not.toHaveBeenCalled(); expect(requestPermission).not.toHaveBeenCalled();
  });
  it("merges a delayed permission grant into the latest quiet draft", async () => {
    let grant!: (value: NotificationPermission) => void;
    requestPermission.mockImplementation(() => new Promise<NotificationPermission>(resolve => { grant = resolve; }));
    mount(); const event = userEvent.setup(); const checkbox = screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement;
    await waitFor(() => expect(checkbox.disabled).toBe(false)); await event.click(checkbox);
    await event.click(screen.getByRole("checkbox", { name: "专注时段免打扰" }));
    await act(async () => { permission = "granted"; grant(permission); });
    expect(checkbox.checked).toBe(true);
    expect((screen.getByRole("checkbox", { name: "专注时段免打扰" }) as HTMLInputElement).checked).toBe(true);
  });
  it.each(["reset", "close", "save"] as const)("ignores a delayed permission grant after %s", async action => {
    let grant!: (value: NotificationPermission) => void;
    requestPermission.mockImplementation(() => new Promise<NotificationPermission>(resolve => { grant = resolve; }));
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => json(request.method === "PUT" ? preferences(JSON.parse(await request.clone().text())) : preferences())));
    const { onClose } = mount(); const event = userEvent.setup(); const checkbox = screen.getByRole("checkbox", { name: "浏览器桌面提醒" }) as HTMLInputElement;
    await waitFor(() => expect(checkbox.disabled).toBe(false)); await event.click(checkbox);
    await event.click(screen.getByRole("checkbox", { name: "专注时段免打扰" }));
    if (action === "reset") await event.click(screen.getByRole("button", { name: "恢复默认设置" }));
    if (action === "close") await event.click(within(screen.getByRole("dialog")).getByRole("button", { name: "关闭" }));
    if (action === "save") { await event.click(screen.getByRole("button", { name: "保存并应用配置" })); await waitFor(() => expect(onClose).toHaveBeenCalledOnce()); }
    await act(async () => { permission = "granted"; grant(permission); });
    expect(checkbox.checked).toBe(false);
    expect((screen.getByRole("checkbox", { name: "专注时段免打扰" }) as HTMLInputElement).checked).toBe(action === "save");
  });
});
