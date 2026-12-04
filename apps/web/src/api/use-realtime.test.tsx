import { act, cleanup, render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ShixuWsClientOptions, WsEvent } from "./ws";
import { useRealtime } from "./use-realtime";
import { ToastProvider } from "@/components/ui/toast";
import { useAuthStore } from "@/stores/auth-store";
import { queryKeys } from "./query-keys";
import { useRealtimeConnection } from "./realtime-status";

const sockets = vi.hoisted(() => [] as ShixuWsClientOptions[]);
vi.mock("./ws", () => ({ ShixuWsClient: class {
  constructor(options: ShixuWsClientOptions) { sockets.push(options); }
  connect() {} disconnect() {}
} }));
const user = { id: "realtime-user", displayName: "同步测试", email: "sync@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-11-30T00:00:00Z", updatedAt: "2026-11-30T00:00:00Z" };
let cache: QueryClient;
function Realtime({ locked = false }) { useRealtime(locked); return <span data-testid="connection">{useRealtimeConnection()}</span>; }
function mount(locked = false) {
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(<QueryClientProvider client={cache}><ToastProvider><Realtime locked={locked}/></ToastProvider></QueryClientProvider>);
}
function receive(type: WsEvent["type"]) {
  act(() => sockets.at(-1)!.onEvent({ type, version: 1, eventId: crypto.randomUUID(), occurredAt: new Date().toISOString(), payload: { workspaceId: "team-1" } } as WsEvent));
}
beforeEach(() => { vi.useFakeTimers(); sockets.length = 0; useAuthStore.getState().setSession("token", user); });
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.useRealTimers(); });

it("shows one polite toast per event type in five seconds while preserving every invalidation", () => {
  mount(); cache.setQueryData(queryKeys.energy.today("2026-11-30"), { score: 60 });
  receive("energy.updated"); receive("energy.updated");
  expect(screen.getAllByText("精力状态已更新")).toHaveLength(1);
  expect(cache.getQueryState(queryKeys.energy.today("2026-11-30"))?.isInvalidated).toBe(true);
  act(() => vi.advanceTimersByTime(4_999)); receive("energy.updated"); expect(screen.queryByText("精力状态已更新")).toBeNull();
  act(() => vi.advanceTimersByTime(1)); receive("energy.updated"); expect(screen.getByText("精力状态已更新")).toBeTruthy();
  receive("workspace.meeting_confirmed"); receive("workspace.meeting_cancelled"); receive("workspace.meeting_responded");
  for (const text of ["团队会议已确认", "团队会议已取消", "会议回复已更新"]) expect(screen.getByText(text)).toBeTruthy();
});
it("keeps availability and ordinary schedule updates silent", () => {
  mount(); receive("workspace.availability_changed"); receive("schedule.updated"); expect(screen.queryByLabelText("操作提示")).toBeNull();
});
it("does not connect or notify in locked preview even with an existing session", () => {
  mount(true); expect(sockets).toHaveLength(0); expect(screen.queryByLabelText("操作提示")).toBeNull();
});
it("keeps guest preview disconnected without obtaining a WebSocket ticket", () => {
  useAuthStore.setState({ status: "guest", accessToken: null });
  mount(); expect(sockets).toHaveLength(0); expect(screen.queryByLabelText("操作提示")).toBeNull();
});
it("does not connect for signed-out users and ignores events from a previous account", () => {
  useAuthStore.getState().clearSession(); const view = mount(); expect(sockets).toHaveLength(0);
  act(() => useAuthStore.getState().setSession("token", user)); const previous = sockets.at(-1)!;
  act(() => useAuthStore.getState().setSession("other", { ...user, id: "other-user" }));
  act(() => previous.onEvent({ type: "energy.updated", payload: {}, version: 1, eventId: "old", occurredAt: "2026-11-30T00:00:00Z" } as WsEvent));
  expect(screen.queryByLabelText("操作提示")).toBeNull(); view.unmount();
});

it("shares the existing socket state and ignores late state changes from an old account", () => {
  mount(); const previous = sockets.at(-1)!;
  expect(screen.getByTestId("connection").textContent).toBe("connecting");
  act(() => previous.onStateChange?.("connected"));
  expect(screen.getByTestId("connection").textContent).toBe("connected");
  expect(sockets).toHaveLength(1);
  act(() => useAuthStore.getState().setSession("other", { ...user, id: "other-user" }));
  expect(screen.getByTestId("connection").textContent).toBe("connecting");
  act(() => previous.onStateChange?.("connected"));
  expect(screen.getByTestId("connection").textContent).toBe("connecting");
  act(() => sockets.at(-1)!.onStateChange?.("disconnected"));
  expect(screen.getByTestId("connection").textContent).toBe("disconnected");
});

it.each(["energy.updated", "energy.overload_alert", "schedule.updated", "workspace.meeting_confirmed", "workspace.meeting_cancelled", "workspace.meeting_responded"] as const)("invalidates review summaries on %s", type => {
  mount(); const key = queryKeys.review.summary("2026-11-01", "2026-11-30");
  cache.setQueryData(key, { marker: true });
  receive(type);
  expect(cache.getQueryState(key)?.isInvalidated).toBe(true);
});
