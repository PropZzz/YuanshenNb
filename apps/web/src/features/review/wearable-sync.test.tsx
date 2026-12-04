import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useAuthStore } from "@/stores/auth-store";
import { useRealtimeStatus } from "@/api/realtime-status";
import { IndependentAppSync } from "./wearable-sync";
import { emptyReviewSummary } from "./__fixtures__/summary";

let cache: QueryClient;
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
function mount() { return render(<QueryClientProvider client={cache}><IndependentAppSync /></QueryClientProvider>); }
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date("2026-12-04T04:00:00Z"));
  useAuthStore.getState().setSession("access", { id: "sync-user", displayName: "测试", email: "sync@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" });
  useRealtimeStatus.setState({ ownerId: "sync-user", state: "connected" });
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(() => { cleanup(); cache.clear(); vi.unstubAllGlobals(); vi.useRealTimers(); useRealtimeStatus.setState({ ownerId: null, state: "disconnected" }); useAuthStore.getState().clearSession(); });

it("distinguishes real receipt time from sampling and a newer replay, showing exact user-local time", async () => {
  const summary = emptyReviewSummary("2026-11-21", "2026-12-04");
  summary.wearable = { primaryWearableSource: "health_connect", latestWearableSyncAt: "2026-12-04T03:48:00Z", latestWearableRecordedAt: "2026-12-04T03:30:00Z", latestReplaySeedAt: "2026-12-04T03:59:00Z", periodSampleCounts: { health_connect: 10, ble_gatt: 3, replay_demo: 24 } };
  vi.stubGlobal("fetch", vi.fn(async () => json(summary)));
  mount(); await screen.findByText("12 分钟前");
  expect(screen.getByText("Health Connect")).toBeTruthy();
  expect(screen.getByText("2026/12/04 11:48:00")).toBeTruthy();
  expect(screen.getByText("2026/12/04 11:30:00")).toBeTruthy();
  expect(screen.getByText("真实穿戴样本").closest("div")?.textContent).toContain("13 条");
  expect(screen.getByText("回放测试样本").closest("div")?.textContent).toContain("24 条");
  expect(screen.getByText("网页 WS 连接").closest("div")?.textContent).toContain("已连接");
  expect(screen.getByText(/不代表设备当前在线/)).toBeTruthy();
});

it("does not label replay-only data or an open WebSocket as genuine independent-App sync", async () => {
  const summary = emptyReviewSummary(); summary.wearable.latestReplaySeedAt = "2026-12-04T03:59:00Z"; summary.wearable.periodSampleCounts.replay_demo = 40;
  vi.stubGlobal("fetch", vi.fn(async () => json(summary)));
  mount(); await screen.findByText("尚未收到独立 App 穿戴同步");
  expect(screen.queryByText("刚刚")).toBeNull();
  expect(screen.getByText("最近真实同步").closest("div")?.textContent).toContain("尚未同步");
  expect(screen.getByText("真实穿戴样本").closest("div")?.textContent).toContain("0 条");
  expect(screen.getByText("回放测试样本").closest("div")?.textContent).toContain("40 条");
});

it("shows the actual BLE badge and disconnected WebSocket independently", async () => {
  const summary = emptyReviewSummary(); summary.wearable.primaryWearableSource = "ble_gatt"; summary.wearable.latestWearableSyncAt = "2026-12-03T04:00:00Z";
  useRealtimeStatus.setState({ ownerId: "sync-user", state: "disconnected" });
  vi.stubGlobal("fetch", vi.fn(async () => json(summary)));
  mount(); await screen.findByText("BLE 心率设备");
  expect(screen.getByText("网页 WS 连接").closest("div")?.textContent).toContain("未连接");
  expect(screen.getByText("1 天前")).toBeTruthy();
});

it("shows loading and a retryable error rather than inventing a zero-sample state", async () => {
  let resolve!: (response: Response) => void;
  vi.stubGlobal("fetch", vi.fn(() => new Promise<Response>(done => { resolve = done; })));
  mount(); expect(screen.getByRole("status").textContent).toContain("正在读取独立 App 同步摘要");
  await waitFor(() => expect(typeof resolve).toBe("function"));
  resolve(json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, code: "SERVICE_UNAVAILABLE", detail: "同步摘要暂不可用" }, 503));
  expect((await screen.findByRole("alert")).textContent).toContain("同步摘要暂不可用");
  expect(screen.queryByText("真实穿戴样本")).toBeNull();
  vi.stubGlobal("fetch", vi.fn(async () => json(emptyReviewSummary())));
  await userEvent.setup().click(within(screen.getByRole("alert")).getByRole("button", { name: "重新加载" }));
  await screen.findByText("尚未收到独立 App 穿戴同步");
});

it("keeps guest replay samples local and explicitly disconnects the WS label", async () => {
  useAuthStore.getState().enterGuestPreview(); const fetch = vi.fn(); vi.stubGlobal("fetch", fetch);
  mount(); await screen.findByText("尚未收到独立 App 穿戴同步");
  expect(screen.getByText("网页 WS 连接").closest("div")?.textContent).toContain("游客预览 · 未连接");
  await waitFor(() => expect(fetch).not.toHaveBeenCalled());
});
