import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { DEFAULT_USER_PREFERENCES } from "./user-preferences";
import { FocusPreferencesEditor } from "./focus-preferences-editor";

const user = { id: "focus-preferences-user", displayName: "偏好用户", email: "focus-pref@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const json = (value: unknown, status = 200) => new Response(JSON.stringify(value), { status, headers: { "Content-Type": "application/json" } });
let cache: QueryClient;
beforeEach(() => { useAuthStore.getState().setSession("token", user); cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); });
afterEach(() => { cleanup(); cache.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });
function mount() { return render(<QueryClientProvider client={cache}><FocusPreferencesEditor /></QueryClientProvider>); }
it("edits bounded focus and rest values and saves all cloud preferences", async () => {
  const puts: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { const body = request.method === "PUT" ? JSON.parse(await request.clone().text()) : DEFAULT_USER_PREFERENCES; if (request.method === "PUT") puts.push(body); return json({ userId: user.id, ...body, updatedAt: null }); }));
  mount(); const event = userEvent.setup();
  const focus = await screen.findByRole("spinbutton", { name: "默认专注时长（分钟）" });
  await waitFor(() => expect((focus as HTMLInputElement).disabled).toBe(false));
  expect((focus as HTMLInputElement).min).toBe("15"); expect((focus as HTMLInputElement).max).toBe("90");
  const slider = screen.getByRole("slider", { name: "默认专注时长滑块" }) as HTMLInputElement;
  expect(slider.min).toBe("15"); expect(slider.max).toBe("90");
  await event.clear(focus); await event.type(focus, "35");
  expect(slider.value).toBe("35");
  await event.click(screen.getByRole("checkbox", { name: "休息结束后自动开始下一轮专注" }));
  await event.click(screen.getByRole("checkbox", { name: "专注时段免打扰" }));
  await event.click(screen.getByRole("button", { name: "保存专注偏好" }));
  await screen.findByText("专注偏好已保存");
  expect(puts).toEqual([{ ...DEFAULT_USER_PREFERENCES, defaultFocusMinutes: 35, autoStartNextFocus: true, quietDuringFocus: true }]);
});
it("retains an edited value after a server failure", async () => {
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "PUT" ? json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", detail: "偏好暂时无法保存", status: 503, code: "SERVICE_UNAVAILABLE" }, 503) : json({ userId: user.id, ...DEFAULT_USER_PREFERENCES, updatedAt: null })));
  mount(); const event = userEvent.setup(); const input = await screen.findByRole("spinbutton", { name: "短休息时长（分钟）" });
  await waitFor(() => expect((input as HTMLInputElement).disabled).toBe(false));
  await event.clear(input); await event.type(input, "7"); await event.click(screen.getByRole("button", { name: "保存专注偏好" }));
  expect((await screen.findByRole("alert")).textContent).toContain("偏好暂时无法保存");
  expect((input as HTMLInputElement).value).toBe("7");
});
