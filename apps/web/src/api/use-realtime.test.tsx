import { act, cleanup, render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ShixuWsClientOptions, WsEvent } from "./ws";
import { useRealtime } from "./use-realtime";
import { ToastProvider } from "@/components/ui/toast";
import { useAuthStore } from "@/stores/auth-store";
import { queryKeys } from "./query-keys";
import { useRealtimeConnection } from "./realtime-status";
import { DEFAULT_USER_PREFERENCES } from "@/features/settings/user-preferences";
import { useFocusSession } from "@/features/focus/focus-session";

const sockets = vi.hoisted(() => [] as ShixuWsClientOptions[]);
vi.mock("./ws", () => ({ ShixuWsClient: class {
  constructor(options: ShixuWsClientOptions) { sockets.push(options); }
  connect() {} disconnect() {}
} }));

function assistantEvent(scope: "sessions" | "messages" | "providers" | "preferences", ownerId = user.id, sessionId?: string): WsEvent {
  return { type:"assistant.updated", version:1, eventId:crypto.randomUUID(), occurredAt:new Date().toISOString(), payload:{userId:ownerId,scope,...(sessionId ? {sessionId} : {})} };
}
it.each(["sessions", "messages", "providers"] as const)("silently refreshes only current account assistant %s data", scope => {
  mount(); const epoch=useAuthStore.getState().sessionEpoch, root=["assistant",user.id,epoch];
  const keys = [[...root,"sessions"],[...root,"messages","current"],[...root,"messages","another"],[...root,"providers"],["capture","capabilities",user.id,epoch],["assistant","other",epoch,"sessions"],["assistant",user.id,epoch-1,"sessions"]];
  for (const key of keys) cache.setQueryData(key,{marker:true});
  act(()=>sockets.at(-1)!.onEvent(assistantEvent(scope,user.id,"current")));
  const expected=scope==="sessions" ? [true,false,false,false,false,false,false] : scope==="messages" ? [true,true,false,false,false,false,false] : [false,false,false,true,true,false,false];
  expect(keys.map(key=>cache.getQueryState(key)?.isInvalidated)).toEqual(expected);
  expect(screen.queryByLabelText("操作提示")).toBeNull();
});
it("rejects foreign assistant events and late same-user login events", () => {
  mount();const previous=sockets.at(-1)!, invalidate=vi.spyOn(cache,"invalidateQueries");
  act(()=>previous.onEvent(assistantEvent("messages","other","current")));
  expect(invalidate).not.toHaveBeenCalled();
  act(()=>useAuthStore.getState().setSession("new-login",user));
  act(()=>previous.onEvent(assistantEvent("providers")));
  expect(invalidate).not.toHaveBeenCalled();
});
it("refreshes only the current owner's assistant preferences after a preference update", () => {
  mount(); const epoch = useAuthStore.getState().sessionEpoch;
  const keys = [["assistant", user.id, epoch, "preferences"], ["assistant", "other", epoch, "preferences"], ["assistant", user.id, epoch - 1, "preferences"], ["assistant", user.id, epoch, "providers"], ["preferences", user.id, epoch]];
  for (const key of keys) cache.setQueryData(key, { marker: true });
  act(() => sockets.at(-1)!.onEvent(assistantEvent("preferences")));
  expect(keys.map(key => cache.getQueryState(key)?.isInvalidated)).toEqual([true, false, false, false, false]);
  expect(screen.queryByLabelText("操作提示")).toBeNull();
});
const user = { id: "realtime-user", displayName: "同步测试", email: "sync@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-11-30T00:00:00Z", updatedAt: "2026-11-30T00:00:00Z" };
let cache: QueryClient;
function Realtime({ locked = false }) { const realtime = useRealtime(locked); return <><span data-testid="connection">{useRealtimeConnection()}</span><span data-testid="overload">{realtime.alert?.message}</span></>; }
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

function planningEvent(scope: "goals" | "microtasks" | "mood" | "focus" | "preferences", ownerId = user.id): WsEvent {
  return {
    type: "planning.updated", version: 1, eventId: crypto.randomUUID(), occurredAt: "2026-12-05T00:00:00Z",
    payload: { userId: ownerId, scope, action: "updated", itemIds: ["33333333-3333-4333-8333-333333333333"] },
  };
}

const planningScopes = ["goals", "microtasks", "mood"] as const;
function seedPlanningCaches() {
  const keys = [
    queryKeys.goals.all(user.id, 7),
    queryKeys.microtasks.all(user.id, 7),
    queryKeys.mood.entries(user.id, 7, { limit: 10 }),
    queryKeys.mood.entries(user.id, 7, { from: "2026-12-01", to: "2026-12-05" }),
    queryKeys.energy.today("2026-12-05"),
    queryKeys.schedule.itemsRoot,
    queryKeys.review.summary("2026-12-01", "2026-12-05"),
    queryKeys.workspaces.all,
  ];
  for (const key of keys) cache.setQueryData(key, { marker: true });
  return keys;
}

it.each(planningScopes)("silently invalidates only the caches affected by planning %s", scope => {
  mount(); const keys = seedPlanningCaches();
  const expectedKeys: (readonly string[])[] = scope === "goals" ? [["goals"], ["microtasks"]] : scope === "mood" ? [["mood"], queryKeys.energy.todayRoot] : [[scope]];
  const expectedRoots = expectedKeys.map(k => k[0]);
  const invalidate = vi.spyOn(cache, "invalidateQueries");
  act(() => sockets.at(-1)!.onEvent(planningEvent(scope)));
  expect(invalidate.mock.calls).toEqual(expectedKeys.map(queryKey => [{ queryKey }]));
  for (const key of keys) {
    expect(cache.getQueryState(key)?.isInvalidated).toBe(expectedRoots.includes(key[0]));
  }
  expect(screen.queryByLabelText("操作提示")).toBeNull();
});

it.each(planningScopes)("ignores planning %s events for another owner", scope => {
  mount(); const keys = seedPlanningCaches();
  const invalidate = vi.spyOn(cache, "invalidateQueries");
  act(() => sockets.at(-1)!.onEvent(planningEvent(scope, "other-user")));
  expect(invalidate).not.toHaveBeenCalled();
  for (const key of keys) expect(cache.getQueryState(key)?.isInvalidated).toBe(false);
  expect(screen.queryByLabelText("操作提示")).toBeNull();
});

it("ignores planning events from the previous account's socket after an account switch", () => {
  mount(); const previous = sockets.at(-1)!;
  act(() => useAuthStore.getState().setSession("other", { ...user, id: "other-user" }));
  const keys = seedPlanningCaches(); const invalidate = vi.spyOn(cache, "invalidateQueries");
  act(() => previous.onEvent(planningEvent("goals", "other-user")));
  expect(invalidate).not.toHaveBeenCalled();
  for (const key of keys) expect(cache.getQueryState(key)?.isInvalidated).toBe(false);
});

it.each(["focus", "preferences"] as const)("invalidates only affected query roots on planning %s", scope => {
  mount(); seedPlanningCaches();
  cache.setQueryData(["focus", user.id, useAuthStore.getState().sessionEpoch], { sessions: [] });
  cache.setQueryData(queryKeys.preferences.all(user.id, useAuthStore.getState().sessionEpoch), { userId: user.id, ...DEFAULT_USER_PREFERENCES, updatedAt: null });
  const invalidate = vi.spyOn(cache, "invalidateQueries");
  act(() => sockets.at(-1)!.onEvent(planningEvent(scope)));
  const expectedKeys: (readonly string[])[] = scope === "focus" ? [["focus"], ["review"], ["goals"], queryKeys.energy.todayRoot] : [["preferences"]];
  expect(invalidate.mock.calls).toEqual(expectedKeys.map(queryKey => [{ queryKey }]));
  expect(screen.queryByLabelText("操作提示")).toBeNull();
});

it("silences ordinary sync toasts during opted-in focus while keeping invalidations and overload banners", () => {
  mount(); const epoch = useAuthStore.getState().sessionEpoch;
  cache.setQueryData(queryKeys.preferences.all(user.id, epoch), { userId: user.id, ...DEFAULT_USER_PREFERENCES, quietDuringFocus: true, updatedAt: null });
  cache.setQueryData(queryKeys.energy.today("2026-12-05"), { marker: true });
  act(() => useFocusSession.getState().start(user.id, "focus-task", "2026-12-05T00:00:00Z"));
  receive("energy.updated"); receive("workspace.meeting_confirmed");
  expect(screen.queryByLabelText("操作提示")).toBeNull();
  expect(cache.getQueryState(queryKeys.energy.today("2026-12-05"))?.isInvalidated).toBe(true);
  act(() => sockets.at(-1)!.onEvent({ type: "energy.overload_alert", payload: { message: "请保留恢复缓冲" }, version: 1, eventId: "overload", occurredAt: new Date().toISOString() } as WsEvent));
  expect(screen.getByTestId("overload").textContent).toBe("请保留恢复缓冲");
  act(() => useFocusSession.getState().pause()); receive("energy.updated");
  expect(screen.getByText("精力状态已更新")).toBeTruthy();
});

it("rejects late socket events after a same-account new login epoch", () => {
  mount(); const previous = sockets.at(-1)!;
  act(() => useAuthStore.getState().setSession("same-account-new-login", user));
  expect(sockets).toHaveLength(2);
  act(() => previous.onEvent({ type: "energy.updated", payload: {}, version: 1, eventId: "old", occurredAt: new Date().toISOString() } as WsEvent));
  expect(screen.queryByLabelText("操作提示")).toBeNull();
});
