import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { WsConnectionState } from "@/api/ws";
import { ToastProvider } from "@/components/ui/toast";
import { applyThemeToDom, useAuthStore } from "@/stores/auth-store";
import { AppShell } from "./workbench-shell";
import { DEFAULT_USER_PREFERENCES } from "@/features/settings/user-preferences";
import { AssistantModal } from "@/features/assistant/assistant-modal";

const realtime = vi.hoisted(() => ({ state: "connected" as WsConnectionState }));
vi.mock("@/api/use-realtime", () => ({ useRealtime: () => ({ state: realtime.state, alert: null, dismissAlert: vi.fn() }) }));
vi.mock("@/features/energy/queries", async importOriginal => ({ ...await importOriginal<typeof import("@/features/energy/queries")>(), useEnergy: () => ({ data: undefined, isError: false }) }));
const profile = { id: "shell-test", displayName: "界面测试", email: "shell@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
let cache: QueryClient;
let online = true;
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
beforeEach(() => {
  useAuthStore.getState().setSession("shell-token", profile); realtime.state = "connected"; online = true;
  vi.spyOn(navigator, "onLine", "get").mockImplementation(() => online);
  vi.stubGlobal("scrollTo", vi.fn()); vi.stubGlobal("fetch", vi.fn(async (request: Request) => json(new URL(request.url).pathname === "/api/v1/auth/preferences" ? { userId: profile.id, ...DEFAULT_USER_PREFERENCES, updatedAt: null } : { ok: true, dbStatus: "up" })));
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });
function mount(path = "/focus", locked = false) {
  cache = new QueryClient({ defaultOptions: { queries: { retry: false, retryDelay: 0 } } });
  return render(<QueryClientProvider client={cache}><ToastProvider><MemoryRouter initialEntries={[path]}><AppShell previewLocked={locked}><h1>工作视图</h1></AppShell></MemoryRouter></ToastProvider></QueryClientProvider>);
}
function pill() { return document.querySelector(".connection-pill")!; }
function expectState(state: string) {
  expect([...pill().classList].filter(value => value.startsWith("is-"))).toEqual([state]);
  expect(pill().querySelector(".status-dot")?.getAttribute("aria-hidden")).toBe("true");
}

it("marks only a healthy authenticated realtime connection as connected", async () => {
  mount(); await screen.findByText("实时同步已连接"); expectState("is-connected");
});

it("opens AI capture with Ctrl Shift A and registers the action without creating a schedule", async () => {
  // Resolve the split module before measuring the shell interaction. Browser
  // coverage exercises the actual cold-load boundary; modal tests cover its UI.
  expect(AssistantModal).toBeTypeOf("function");
  mount(); await screen.findByText("实时同步已连接");
  expect(screen.getByRole("button", { name: "打开 AI 调度助手" })).toBeDefined();
  fireEvent.keyDown(window, { key: "a", ctrlKey: true, shiftKey: true });
  await screen.findByRole("dialog", { name: "AI 调度助手" });
  expect((vi.mocked(fetch).mock.calls as [Request][]).some(([request]) => new URL(request.url).pathname.endsWith("/schedule/items") && request.method === "POST")).toBe(false);
});
it.each(["connecting", "disconnected"] as const)("marks %s realtime as reconnecting after health succeeds", async state => {
  realtime.state = state; mount(); await screen.findByText("实时同步重连中"); expectState("is-reconnecting");
});
it("marks a pending health check as reconnecting even while realtime says connected", () => {
  vi.stubGlobal("fetch", vi.fn(() => new Promise<Response>(() => {}))); mount();
  expect(screen.getByText("正在连接")).toBeTruthy(); expectState("is-reconnecting");
});
it("switches an authenticated connection to offline and back with network events", async () => {
  mount(); await screen.findByText("实时同步已连接");
  act(() => { online = false; window.dispatchEvent(new Event("offline")); });
  expect(screen.getByText("离线")).toBeTruthy(); expectState("is-offline");
  act(() => { online = true; window.dispatchEvent(new Event("online")); });
  await screen.findByText("实时同步已连接"); expectState("is-connected");
});
it("marks a failed health check as offline even with an open realtime connection", async () => {
  vi.stubGlobal("fetch", vi.fn(async () => json({ detail: "服务暂不可用" }, 503))); mount();
  await screen.findByText("服务暂不可用"); expectState("is-offline");
});
it("keeps guest preview neutral with no network calls, including when offline", () => {
  online = false; useAuthStore.getState().enterGuestPreview(); mount();
  expect(screen.getByText("游客")).toBeTruthy(); expectState("is-neutral"); expect(fetch).not.toHaveBeenCalled();
});
it("keeps the locked authentication backdrop neutral without health requests", () => {
  mount("/login", true); expect(screen.getByText("等待登录验证")).toBeTruthy(); expectState("is-neutral"); expect(fetch).not.toHaveBeenCalled();
});
it("retains nine desktop entries and makes energy the third of five mobile destinations", () => {
  mount("/energy"); const nav = screen.getByRole("navigation", { name: "移动端导航" });
  expect([...nav.querySelectorAll("a")].map(link => link.getAttribute("href"))).toEqual(["/focus", "/calendar", "/energy", "/team", "/profile"]);
  const energy = within(nav).getByRole("link", { name: "情绪与能量" });
  expect(energy.getAttribute("aria-current")).toBe("page"); expect(energy.querySelector("small")?.textContent).toBe("精力");
  expect(screen.getByRole("navigation", { name: "主导航" }).querySelectorAll("a")).toHaveLength(9);
});
it("keeps microtasks reachable under the profile mobile destination", async () => {
  mount("/microtasks"); const nav = screen.getByRole("navigation", { name: "移动端导航" });
  expect(within(nav).getByRole("link", { name: "我的" }).getAttribute("aria-current")).toBe("page");
  const desktop = screen.getByRole("navigation", { name: "主导航" });
  expect(within(desktop).getByRole("link", { name: "微任务" }).getAttribute("aria-current")).toBe("page");
  await userEvent.setup().click(within(nav).getByRole("link", { name: "情绪与能量" }));
  await waitFor(() => expect(within(nav).getByRole("link", { name: "情绪与能量" }).getAttribute("aria-current")).toBe("page"));
});
it("removes both header add shortcuts on calendar and restores them on focus", async () => {
  mount("/calendar"); expect(document.querySelector(".mobile-quick-add")).toBeNull(); expect(document.querySelector(".topbar-add")).toBeNull();
  await userEvent.setup().click(within(screen.getByRole("navigation", { name: "移动端导航" })).getByRole("link", { name: "专注" }));
  expect(document.querySelector(".mobile-quick-add")?.getAttribute("aria-label")).toBe("新增日程");
  expect(document.querySelector(".topbar-add")?.textContent).toContain("新增日程");
});

async function command(search: string) {
  fireEvent.keyDown(document.body, { key: "k", ctrlKey: true });
  const input = await screen.findByRole("textbox", { name: "搜索命令" });
  fireEvent.change(input, { target: { value: search } });
  fireEvent.keyDown(input, { key: "Enter" });
}
it("preserves all fifteen navigation commands and supports keyword searches for actions", async () => {
  mount(); fireEvent.keyDown(document.body, { key: "k", metaKey: true });
  const results = screen.getByRole("listbox", { name: "命令结果" });
  for (const label of ["专注", "智能日历", "情绪与能量", "微任务", "目标", "团队", "智能复盘", "连接与设备", "我的", "日历与文本导入", "蓝牙设备", "账户设置", "新增日程", "查看日程救援方案", "快速捕获微任务"]) {
    expect(within(results).getByText(label, { exact: true, selector: "span" })).toBeTruthy();
  }
  fireEvent.change(screen.getByRole("textbox", { name: "搜索命令" }), { target: { value: "theme" } });
  expect(within(results).getAllByRole("option")).toHaveLength(1);
  expect(within(results).getByRole("option", { name: /切换深色.*浅色外观/ })).toBeTruthy();
});
it("executes the preferences action from the command keyboard selection", async () => {
  mount(); await command("打开偏好设置");
  expect(await screen.findByRole("dialog", { name: "偏好设置" })).toBeTruthy();
});
it("keeps arrow selection and Enter navigation available for route commands", async () => {
  mount(); fireEvent.keyDown(document.body, { key: "k", ctrlKey: true });
  const input = screen.getByRole("textbox", { name: "搜索命令" });
  fireEvent.keyDown(input, { key: "ArrowDown" });
  expect(screen.getByRole("option", { selected: true }).textContent).toContain("智能日历");
  fireEvent.keyDown(input, { key: "ArrowUp" });
  expect(screen.getByRole("option", { selected: true }).textContent).toContain("专注");
  fireEvent.keyDown(input, { key: "ArrowDown" }); fireEvent.keyDown(input, { key: "Enter" });
  await waitFor(() => expect(document.querySelector(".desktop-breadcrumb")?.textContent).toContain("智能日历"));
});
it("opens account switching from a direct command", async () => {
  mount(); await command("切换账户");
  const dialog = await screen.findByRole("dialog", { name: "切换账户" });
  expect(within(dialog).getByLabelText("邮箱地址")).toBeTruthy();
});
it("exits guest preview through the same cleanup used by its banner", async () => {
  useAuthStore.getState().enterGuestPreview(); mount(); cache.setQueryData(["preview-test"], { value: 1 });
  await command("退出游客预览");
  await waitFor(() => expect(useAuthStore.getState().status).toBe("unauthenticated"));
  expect(cache.getQueryData(["preview-test"])).toBeUndefined();
  expect(document.querySelector(".desktop-breadcrumb")?.textContent).toContain("时间工作台");
  expect(fetch).not.toHaveBeenCalled();
});
it("toggles the guest's actual system appearance without sending a network write", async () => {
  useAuthStore.getState().enterGuestPreview(); useAuthStore.setState({ themeMode: "system" }); applyThemeToDom("dark"); mount();
  await command("切换深色");
  await screen.findByText("已切换当前浏览外观（游客模式不保存到服务器）");
  expect(useAuthStore.getState().themeMode).toBe("light");
  expect(document.documentElement.classList.contains("dark")).toBe(false);
  expect(fetch).not.toHaveBeenCalled();
});
it("saves an authenticated theme change with PATCH before updating the session", async () => {
  const requests: Request[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    requests.push(request);
    return request.method === "PATCH" ? json({ ...profile, themeMode: "dark" }) : json({ ok: true, dbStatus: "up" });
  }));
  mount(); await command("切换深色");
  await waitFor(() => expect(useAuthStore.getState().themeMode).toBe("dark"));
  const writes = requests.filter(request => request.method === "PATCH");
  expect(writes).toHaveLength(1); expect(new URL(writes[0].url).pathname).toBe("/api/v1/auth/me");
  expect(await writes[0].json()).toEqual({ themeMode: "dark" });
  expect(cache.getQueryData(["auth", "me"])).toMatchObject({ themeMode: "dark" });
  expect(await screen.findByText(/已切换.*保存/)).toBeTruthy();
});
it("reports a failed theme save without changing the saved appearance", async () => {
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "PATCH" ? json({ type: "about:blank", title: "Unavailable", status: 503, detail: "外观服务暂时不可用", code: "SERVICE_UNAVAILABLE" }, 503) : json({ ok: true })));
  mount(); await command("切换深色");
  expect(await screen.findByRole("alert")).toHaveProperty("textContent", expect.stringContaining("外观服务暂时不可用"));
  expect(useAuthStore.getState().themeMode).toBe("light");
  expect(document.documentElement.classList.contains("dark")).toBe(false);
});
it("does not apply an old account's pending theme response after switching accounts", async () => {
  let resolveSave!: (response: Response) => void;
  vi.stubGlobal("fetch", vi.fn((request: Request) => request.method === "PATCH" ? new Promise<Response>(resolve => { resolveSave = resolve; }) : Promise.resolve(json({ ok: true }))));
  mount(); await command("切换深色"); await waitFor(() => expect(resolveSave).toBeTypeOf("function"));
  act(() => useAuthStore.getState().setSession("other-token", { ...profile, id: "other-user" }));
  await act(async () => { resolveSave(json({ ...profile, themeMode: "dark" })); });
  expect(useAuthStore.getState().user?.id).toBe("other-user"); expect(useAuthStore.getState().themeMode).toBe("light");
  expect(screen.queryByText(/已切换.*保存/)).toBeNull();
  expect(cache.getQueryData(["auth", "me"])).toBeUndefined();
});
it("refuses an offline account theme write and shows the reason", async () => {
  online = false; mount(); await command("切换深色");
  expect(await screen.findByRole("alert")).toHaveProperty("textContent", expect.stringContaining("离线"));
  expect(useAuthStore.getState().themeMode).toBe("light");
  expect(vi.mocked(fetch).mock.calls.filter(([request]) => request instanceof Request && request.method === "PATCH")).toHaveLength(0);
});
it("refreshes cached view data from the action center", async () => {
  mount(); const invalidate = vi.spyOn(cache, "invalidateQueries"); await command("刷新当前页面数据");
  expect(invalidate).toHaveBeenCalledOnce(); expect(await screen.findByText("正在刷新当前视图数据")).toBeTruthy();
});
it("opens shortcut help with ? and closes it with Escape", async () => {
  mount(); fireEvent.keyDown(document.body, { key: "?", shiftKey: true });
  const dialog = await screen.findByRole("dialog", { name: "快捷键速查" });
  expect(within(dialog).getByText("使用键盘快速切换视图、触发救援与操作日程")).toBeTruthy();
  expect(within(dialog).getByText("全局导航与动作")).toBeTruthy(); expect(within(dialog).getByText("对选中日程发起删除确认")).toBeTruthy();
  fireEvent.keyDown(dialog, { key: "Escape" });
  await waitFor(() => expect(screen.queryByRole("dialog", { name: "快捷键速查" })).toBeNull());
});
it("opens shortcut help from its command action", async () => {
  mount(); await command("查看快捷键速查");
  expect(await screen.findByRole("dialog", { name: "快捷键速查" })).toBeTruthy();
});
it.each([
  ["打开偏好设置", "偏好设置"],
  ["查看快捷键速查", "快捷键速查"],
  ["切换账户", "切换账户"],
])("returns keyboard focus to the command trigger after %s closes", async (search, title) => {
  mount(); const opener = screen.getByRole("button", { name: "打开全局命令面板" }); opener.focus();
  await command(search);
  const dialog = await screen.findByRole("dialog", { name: title });
  await waitFor(() => expect(screen.queryByRole("dialog", { name: "全局命令" })).toBeNull());
  fireEvent.keyDown(dialog, { key: "Escape" });
  await waitFor(() => expect(screen.queryByRole("dialog", { name: title })).toBeNull());
  await waitFor(() => expect(document.activeElement).toBe(opener));
});
it("does not open help while typing, in a dialog, or in the locked shell", async () => {
  const view = mount(); const input = document.createElement("input"); document.body.append(input); input.focus();
  fireEvent.keyDown(input, { key: "?" }); expect(screen.queryByRole("dialog")).toBeNull(); input.remove();
  fireEvent.keyDown(document.body, { key: "k", ctrlKey: true }); fireEvent.keyDown(document.body, { key: "?" });
  expect(screen.queryByRole("dialog", { name: "快捷键速查" })).toBeNull();
  view.unmount(); mount("/login", true); fireEvent.keyDown(document.body, { key: "?" });
  expect(screen.queryByRole("dialog", { name: "快捷键速查" })).toBeNull();
});

it("keeps command shortcuts available beside a nonmodal scheduled focus notice", async () => {
  mount();
  const notice = document.createElement("section");
  notice.setAttribute("role", "dialog");
  notice.setAttribute("aria-modal", "false");
  document.body.append(notice);
  try {
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true });
    expect(await screen.findByRole("textbox", { name: "搜索命令" })).toBeTruthy();
  } finally {
    notice.remove();
  }
});