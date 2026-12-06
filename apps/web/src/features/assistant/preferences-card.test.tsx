import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { AssistantPreferencesCard } from "./preferences-card";
let cache: QueryClient;
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });
it("saves custom habits and voice auto-send through the generated preference contract", async () => {
  useAuthStore.getState().setSession("token", { id: "owner", displayName: "用户", email: "test@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" });
  let saved: unknown;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "PUT") { saved = await request.json(); return Response.json({ ...saved as object, updatedAt: new Date().toISOString() }); }
    return Response.json(saved ? { ...saved as object, updatedAt: "2026-12-06T09:00:00Z" } : { schedulingHabits: [], voiceAutoSend: false, updatedAt: "0001-01-01T00:00:00Z" });
  }));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<QueryClientProvider client={cache}><AssistantPreferencesCard /></QueryClientProvider>);
  await screen.findByLabelText("语音录完自动发送");
  await userEvent.click(screen.getByRole("button", { name: "午休 12:30–14:00 不排会" }));
  await userEvent.type(screen.getByLabelText("添加排程习惯"), "周五下午留给复盘");
  await userEvent.click(screen.getByRole("button", { name: "添加习惯" }));
  await userEvent.click(screen.getByLabelText("语音录完自动发送"));
  await userEvent.click(screen.getByRole("button", { name: "保存排程偏好" }));
  await waitFor(() => expect(saved).toEqual({ schedulingHabits: ["午休 12:30–14:00 不排会", "周五下午留给复盘"], voiceAutoSend: true }));
  expect(screen.getByRole("button", { name: "删除习惯 周五下午留给复盘" })).toBeDefined();
});
it("preserves unsaved habits when another device updates preferences", async () => {
  useAuthStore.getState().setSession("token", { id: "owner", displayName: "用户", email: "test@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" });
  vi.stubGlobal("fetch", vi.fn(async () => Response.json({ schedulingHabits: [], voiceAutoSend: false, updatedAt: "0001-01-01T00:00:00Z" })));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<QueryClientProvider client={cache}><AssistantPreferencesCard /></QueryClientProvider>);
  await screen.findByLabelText("语音录完自动发送");
  await userEvent.click(screen.getByRole("button", { name: "午休 12:30–14:00 不排会" }));
  act(() => cache.setQueryData(["assistant", "owner", useAuthStore.getState().sessionEpoch, "preferences"], { schedulingHabits: ["早晨留给写作"], voiceAutoSend: true, updatedAt: "2026-12-06T09:00:00Z" }));
  expect(await screen.findByText("另一端更新了偏好，已保留你当前的编辑。")).toBeDefined();
  expect(screen.getByRole("button", { name: "删除习惯 午休 12:30–14:00 不排会" })).toBeDefined();
  expect((screen.getByLabelText("语音录完自动发送") as HTMLInputElement).checked).toBe(false);
  await userEvent.click(screen.getByRole("button", { name: "使用云端偏好" }));
  expect(screen.getByRole("button", { name: "删除习惯 早晨留给写作" })).toBeDefined();
  expect((screen.getByLabelText("语音录完自动发送") as HTMLInputElement).checked).toBe(true);
});
it("limits habits to eight and validates the length before saving", async () => {
  useAuthStore.getState().setSession("token", { id: "owner", displayName: "用户", email: "test@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" });
  const habits = Array.from({ length: 7 }, (_, index) => `习惯${index}`);
  vi.stubGlobal("fetch", vi.fn(async () => Response.json({ schedulingHabits: habits, voiceAutoSend: false, updatedAt: "0001-01-01T00:00:00Z" })));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<QueryClientProvider client={cache}><AssistantPreferencesCard /></QueryClientProvider>);
  const input = await screen.findByLabelText("添加排程习惯");
  fireEvent.change(input, { target: { value: "字".repeat(81) } });
  await userEvent.click(screen.getByRole("button", { name: "添加习惯" }));
  expect(screen.getByRole("alert").textContent).toBe("每条习惯请写 1–80 个字");
  fireEvent.change(input, { target: { value: "第八条" } });
  await userEvent.click(screen.getByRole("button", { name: "添加习惯" }));
  expect((input as HTMLInputElement).disabled).toBe(true);
  expect((screen.getByRole("button", { name: "添加习惯" }) as HTMLButtonElement).disabled).toBe(true);
});
