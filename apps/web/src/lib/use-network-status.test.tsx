import { act, cleanup, render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { ToastProvider } from "@/components/ui/toast";
import { useNetworkStatus } from "./use-network-status";
import { createApiClient } from "@/api/client";

let online: boolean, cache: QueryClient;
function Status({ enabled = true }) { const status = useNetworkStatus(enabled); return <output>{status ? "在线" : "已离线 · 只读缓存"}</output>; }
function mount(enabled = true) { cache = new QueryClient(); cache.setQueryData(["cached"], "已缓存日程"); return render(<QueryClientProvider client={cache}><ToastProvider><Status enabled={enabled}/></ToastProvider></QueryClientProvider>); }
function network(value: boolean) { act(() => { online = value; window.dispatchEvent(new Event(value ? "online" : "offline")); }); }
beforeEach(() => { online = true; vi.spyOn(navigator, "onLine", "get").mockImplementation(() => online); });
afterEach(() => { cleanup(); cache?.clear(); vi.restoreAllMocks(); });
it("switches offline immediately, preserves cached data and invalidates on one recovery", () => {
  mount(); network(false); expect(screen.getByText("已离线 · 只读缓存")).toBeTruthy();
  expect(cache.getQueryData(["cached"])).toBe("已缓存日程"); expect(cache.getQueryState(["cached"])?.isInvalidated).toBe(false);
  network(true); expect(screen.getByText("在线")).toBeTruthy(); expect(cache.getQueryState(["cached"])?.isInvalidated).toBe(true);
  network(true); expect(screen.getAllByText("网络已恢复，正在同步")).toHaveLength(1);
});
it("reads the initial offline state and stays silent for locked preview", () => {
  online = false; mount(false); expect(screen.getByText("已离线 · 只读缓存")).toBeTruthy(); network(true);
  expect(cache.getQueryState(["cached"])?.isInvalidated).toBe(false); expect(screen.queryByLabelText("操作提示")).toBeNull();
});
it("rejects offline writes without sending or replaying them after recovery", async () => {
  const fetcher = vi.fn(); const client = createApiClient({ baseUrl: "http://localhost", fetch: fetcher }); online = false;
  await expect(client.DELETE("/api/v1/schedule/items/{id}", { params: { path: { id: "cached-id" } } })).rejects.toThrow("只读");
  network(true); expect(fetcher).not.toHaveBeenCalled();
});
