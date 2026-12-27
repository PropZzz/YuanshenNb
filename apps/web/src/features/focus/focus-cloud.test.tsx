import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { FocusPage } from "./focus-page";
import { useFocusSession } from "./focus-session";

const notify = vi.hoisted(() => vi.fn());
vi.mock("@/features/settings/use-browser-notifications", () => ({ notifyFocusCompletion: notify, notifySchedulePreStart: vi.fn() }));
const user: ApiComponents["UserProfile"] = { id: "cloud-focus-user", displayName: "Focus", email: "focus@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-05T00:00:00Z", updatedAt: "2026-12-05T00:00:00Z" };
const task: ApiComponents["ScheduleItemDTO"] = { id: "task-1", userId: user.id, title: "真实专注任务", notes: "", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", status: "planned", startAt: "2026-12-05T02:00:00Z", endAt: "2026-12-05T03:00:00Z", durationMinutes: 60, reminderMinutes: 0, createdAt: user.createdAt, updatedAt: user.updatedAt };
let cache: QueryClient, requests: Request[], items: ApiComponents["ScheduleItemDTO"][], failPatch: boolean, failRecord: boolean;
let preferences: ApiComponents["UserPreferencesDTO"];
function mount() { cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); return render(<QueryClientProvider client={cache}><MemoryRouter><FocusPage /></MemoryRouter></QueryClientProvider>); }
async function advance(seconds: number) { await act(async () => { vi.setSystemTime(Date.now() + seconds * 1000); window.dispatchEvent(new Event("focus")); }); }
const records = () => requests.filter(request => request.method === "POST" && new URL(request.url).pathname.endsWith("/focus/sessions"));
const json = (body: unknown, status = 200) => Response.json(body, { status });
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date("2026-12-05T02:30:00Z"));
  useAuthStore.getState().setSession("focus-access", user); useFocusSession.getState().clear(); useFocusSession.getState().setMode("flow");
  requests = []; items = [{ ...task }]; failPatch = false; failRecord = false; notify.mockClear();
  preferences = { userId: user.id, autoStartScheduledFocus: true, focusLeadNoticeMinutes: 5, defaultFocusMinutes: 35, shortBreakMinutes: 1, longBreakMinutes: 7, longBreakInterval: 2, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: true, updatedAt: user.updatedAt };
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    requests.push(request.clone()); const path = new URL(request.url).pathname;
    if (path.endsWith("/auth/preferences")) return json(preferences);
    if (path.endsWith("/goals")) return json({ items: [{ id: "goal-real", userId: user.id, title: "真实目标", description: "", priority: "P1", deadline: null, steps: [], createdAt: user.createdAt, updatedAt: user.updatedAt }] });
    if (request.method === "PATCH") {
      if (failPatch) return json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "日程保存失败", status: 503, detail: "未完成当前日程", code: "SERVICE_UNAVAILABLE" }, 503);
      const body = await request.json(); items = items.map(item => item.id === task.id ? { ...item, ...body } : item);
      return json({ item: items[0], baselineVersion: "v", baselineLocalDay: "2026-12-05" });
    }
    if (path.endsWith("/focus/sessions")) {
      if (failRecord) throw new Error("记录响应未知");
      const body = await request.json();
      if (body.scheduleItemId && !items.some(item => item.id === body.scheduleItemId)) return json({ type: "https://shixu.app/errors/VALIDATION_FAILED", title: "Invalid association", status: 422, detail: "scheduleItemId and goalId must belong to the current user", code: "VALIDATION_FAILED" }, 422);
      return json({ id: "focus-saved", userId: user.id, createdAt: user.updatedAt, ...body }, 201);
    }
    if (path.endsWith("/schedule/items")) {
      const url = new URL(request.url), from = Date.parse(url.searchParams.get("from")!), to = Date.parse(url.searchParams.get("to")!);
      return json({ items: items.filter(item => (item.status !== "cancelled" || url.searchParams.get("includeCancelled") === "true") && Date.parse(item.startAt) < to && Date.parse(item.endAt) > from), baselineVersion: "v", baselineLocalDay: "2026-12-05" });
    }
    if (path.endsWith("/microtasks")) return json({ items: [] });
    if (path.endsWith("/rescue/history")) return json({ snapshots: [] });
    return json({ localDay: "2026-12-05", timezone: user.timezone, computedAt: user.createdAt, score: 55, tier: "steady", dataFreshness: "baseline_only", drivers: { summary: "服务端节律基线" }, diagnostics: { baselineReadyDays: 0 }, focusShields: [], hourlyCurve: [] });
  }));
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("focus cloud recording controls", () => {
  it("saves one eligible pause with real seconds and starts a different run after resume", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(61); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    await waitFor(() => expect(records()).toHaveLength(1));
    expect(await records()[0].json()).toMatchObject({ title: task.title, scheduleItemId: task.id, durationSeconds: 61, completedTask: false });
    const firstKey = records()[0].headers.get("Idempotency-Key");
    await advance(120); fireEvent.click(screen.getByRole("button", { name: "继续专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    await waitFor(() => expect(records()).toHaveLength(2));
    expect(await records()[1].json()).toMatchObject({ durationSeconds: 60 });
    expect(records()[1].headers.get("Idempotency-Key")).not.toBe(firstKey);
  });

  it("keeps a failed record visible and retries the original payload with the same key", async () => {
    failRecord = true; mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    const retry = await screen.findByRole("button", { name: /重试保存.*真实专注任务/ });
    const initial = await records()[0].clone().json(); failRecord = false; await advance(90); fireEvent.click(retry);
    await waitFor(() => expect(records()).toHaveLength(2));
    expect(await records()[1].json()).toEqual(initial);
    expect(records()[1].headers.get("Idempotency-Key")).toBe(records()[0].headers.get("Idempotency-Key"));
  });

  it("marks completedTask only after the schedule PATCH succeeds, including subminute work", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(2); fireEvent.click(screen.getByRole("button", { name: "完成当前任务" }));
    await waitFor(() => expect(records()).toHaveLength(1));
    expect(await records()[0].json()).toMatchObject({ durationSeconds: 2, completedTask: true });
    expect(items[0].status).toBe("completed");
  });

  it("stops at the click time, preserves measured work, and records false when task completion fails", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(61); failPatch = true; fireEvent.click(screen.getByRole("button", { name: "完成当前任务" }));
    await screen.findByText("未完成当前日程");
    expect(screen.getByRole("timer").textContent).toBe("01:01");
    await waitFor(() => expect(records()).toHaveLength(1));
    expect(await records()[0].json()).toMatchObject({ durationSeconds: 61, completedTask: false });
    expect(items[0].status).toBe("in_progress");
  });

  it("starts a custom goal-linked countdown using the cloud default without a calendar PATCH", async () => {
    items = []; mount(); await screen.findByRole("heading", { name: "今天没有更多日程" });
    fireEvent.click(screen.getByRole("button", { name: "自定义专注" }));
    fireEvent.change(screen.getByLabelText("专注名称"), { target: { value: "研究真实目标" } });
    fireEvent.click(await screen.findByRole("combobox", { name: "关联目标" }));
    fireEvent.click(await screen.findByRole("option", { name: "真实目标" }));
    fireEvent.click(screen.getByRole("button", { name: "使用此专注" }));
    fireEvent.click(screen.getByRole("button", { name: "任务倒计时" }));
    expect(screen.getByRole("timer").textContent).toBe("35:00");
    fireEvent.click(screen.getByRole("button", { name: "开始专注" }));
    await advance(60); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    await waitFor(() => expect(records()).toHaveLength(1));
    expect(await records()[0].json()).toMatchObject({ title: "研究真实目标", scheduleItemId: null, goalId: "goal-real", durationSeconds: 60 });
    expect(requests.some(request => request.method === "PATCH")).toBe(false);
  });

  it("uses explicit rest periods without recording rest time and can auto-start the next focus", async () => {
    preferences.autoStartNextFocus = true; mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(61); fireEvent.click(screen.getByRole("button", { name: /开始短休息/ }));
    expect(screen.getByRole("timer").textContent).toBe("01:00");
    expect(screen.getByText(/短休息中/)).toBeTruthy();
    await advance(60);
    await screen.findByRole("button", { name: "暂停专注" });
    expect(screen.getByRole("timer").textContent).toBe("00:00");
    await waitFor(() => expect(records()).toHaveLength(1));
    await advance(60); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    await waitFor(() => expect(records()).toHaveLength(2));
    expect(await records()[1].json()).toMatchObject({ durationSeconds: 60 });
  });

  it("uses the configured long break interval and waits for a click when auto-start is off", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); fireEvent.click(screen.getByRole("button", { name: /开始短休息/ }));
    await advance(60); await screen.findByRole("button", { name: "开始专注" });
    expect(screen.queryByRole("button", { name: "暂停专注" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); fireEvent.click(screen.getByRole("button", { name: /开始长休息/ }));
    expect(screen.getByRole("timer").textContent).toBe("07:00");
    expect(screen.getByText(/长休息中/)).toBeTruthy();
    await waitFor(() => expect(records()).toHaveLength(2));
  });

  it("saves a valid running segment before an external calendar cancellation clears the timer", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(61); items[0].status = "cancelled";
    await act(async () => { await cache.invalidateQueries({ queryKey: ["schedule", "items"] }); });
    await screen.findByText(/日程已变更.*计时已停止/);
    await waitFor(() => expect(records()).toHaveLength(1));
    expect(await records()[0].json()).toMatchObject({ durationSeconds: 61, completedTask: false, scheduleItemId: task.id });
    expect(useFocusSession.getState().startedAt).toBeNull();
  });

  it("keeps the schedule association when another client moves it outside the loaded window", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    const run = useFocusSession.getState().run!;
    await advance(61); items[0] = { ...items[0], startAt: "2027-03-05T02:00:00Z", endAt: "2027-03-05T03:00:00Z" };
    await act(async () => { await cache.invalidateQueries({ queryKey: ["schedule", "items"] }); });
    await waitFor(() => expect(records()).toHaveLength(1));
    expect(await records()[0].json()).toMatchObject({ title: task.title, durationSeconds: 61, scheduleItemId: task.id, startedAt: new Date(run.startedAt).toISOString(), endedAt: new Date(run.startedAt + 61_000).toISOString() });
    expect(records()[0].headers.get("Idempotency-Key")).toBe(run.key);
    expect(requests.some(request => new URL(request.url).searchParams.get("includeCancelled") === "true")).toBe(false);
    expect(screen.queryByRole("button", { name: "解除失效关联后另存" })).toBeNull();
  });

  it("uses the authoritative first-write rejection before offering a new-key copy of a physically deleted schedule", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    const run = useFocusSession.getState().run!;
    await advance(61); items = [];
    await act(async () => { await cache.invalidateQueries({ queryKey: ["schedule", "items"] }); });
    const detach = await screen.findByRole("button", { name: "解除失效关联后另存" });
    expect(records()).toHaveLength(1);
    const original = await records()[0].clone().json();
    expect(original).toMatchObject({ title: task.title, scheduleItemId: task.id, durationSeconds: 61, startedAt: new Date(run.startedAt).toISOString(), endedAt: new Date(run.startedAt + 61_000).toISOString() });
    expect(records()[0].headers.get("Idempotency-Key")).toBe(run.key);
    fireEvent.click(detach);
    await waitFor(() => expect(records()).toHaveLength(2));
    expect(await records()[1].json()).toEqual({ ...original, scheduleItemId: null, goalId: null });
    expect(records()[1].headers.get("Idempotency-Key")).not.toBe(run.key);
  });

  it("keeps an unknown-response payload immutable after its schedule disappears", async () => {
    failRecord = true; mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    await screen.findByRole("button", { name: /重试保存/ });
    const first = records()[0]; const firstBody = await first.clone().json();
    items = []; await act(async () => { await cache.invalidateQueries({ queryKey: ["schedule", "items"] }); });
    expect(screen.queryByRole("button", { name: "解除失效关联后另存" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: /重试保存/ }));
    await waitFor(() => expect(records()).toHaveLength(2));
    expect(await records()[1].json()).toEqual(firstBody);
    expect(records()[1].headers.get("Idempotency-Key")).toBe(first.headers.get("Idempotency-Key"));
  });

  it("allows an explicit new-key copy without invalid links only after a definitive 422 rejection", async () => {
    failRecord = true; mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    await screen.findByRole("button", { name: /重试保存/ });
    const original = records()[0], body = await original.clone().json();
    expect(screen.queryByRole("button", { name: "解除失效关联后另存" })).toBeNull();
    items = []; failRecord = false;
    await act(async () => { await cache.invalidateQueries({ queryKey: ["schedule", "items"] }); });
    fireEvent.click(screen.getByRole("button", { name: /重试保存/ }));
    const detach = await screen.findByRole("button", { name: "解除失效关联后另存" });
    expect(records()).toHaveLength(2);
    expect(await records()[1].clone().json()).toEqual(body);
    fireEvent.click(detach);
    await waitFor(() => expect(records()).toHaveLength(3));
    expect(await records()[2].json()).toEqual({ ...body, scheduleItemId: null, goalId: null });
    expect(records()[2].headers.get("Idempotency-Key")).not.toBe(original.headers.get("Idempotency-Key"));
  });

  it("ignores a delayed start after the same account signs into a new session epoch", async () => {
    const previous = fetch; let release!: () => void;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { if (request.method === "PATCH") await new Promise<void>(resolve => { release = resolve; }); return previous(request); }));
    mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "开始专注" }));
    await waitFor(() => expect(release).toBeTypeOf("function"));
    await act(async () => { useAuthStore.getState().setSession("new-sign-in", user); release(); });
    await waitFor(() => expect(requests.some(request => request.method === "PATCH")).toBe(true));
    expect(useFocusSession.getState().startedAt).toBeNull();
    expect(records()).toHaveLength(0);
  });

  it("notifies once when a real countdown reaches zero without saving automatically", async () => {
    items[0].durationMinutes = 1; mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "任务倒计时" }));
    fireEvent.click(screen.getByRole("button", { name: "开始专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(60); await advance(10);
    expect(notify).toHaveBeenCalledTimes(1);
    expect(notify).toHaveBeenCalledWith({ ownerId: user.id, sessionEpoch: useAuthStore.getState().sessionEpoch, segmentId: useFocusSession.getState().run?.countdownCycleId, title: task.title });
    expect(records()).toHaveLength(0);
    const firstKey = useFocusSession.getState().run?.key;
    fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    fireEvent.click(screen.getByRole("button", { name: "继续专注" })); await screen.findByRole("button", { name: "暂停专注" });
    await advance(1);
    expect(useFocusSession.getState().run?.key).not.toBe(firstKey);
    expect(notify).toHaveBeenCalledTimes(1);
  });

  it("lets a guest run local focus without any real request or cloud write", async () => {
    useAuthStore.getState().enterGuestPreview();
    mount(); await screen.findByRole("heading", { level: 1 });
    expect(screen.getByText(/本次预览仅作本地计时/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "开始专注" }));
    await screen.findByRole("button", { name: "暂停专注" });
    await advance(61); fireEvent.click(screen.getByRole("button", { name: "暂停专注" }));
    expect(screen.getByRole("timer").textContent).toBe("01:01");
    expect(fetch).not.toHaveBeenCalled();
    expect(requests).toHaveLength(0);
  });
});

it("完成时携带原版本，不能覆盖其他设备的取消操作，保留合格的计时片段", async () => {
  mount();
  await screen.findByRole("heading", {name:task.title});
  fireEvent.click(screen.getByRole("button", { name:"开始专注" }));
  await screen.findByRole("button", {name:"暂停专注"});
  await advance(75);
  const original = globalThis.fetch;
  const revision = items[0].updatedAt;
  let expected: string | null = null;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "PATCH") {
      expected = request.headers.get("X-Expected-Updated-At");
      items = [];
      return json({type:"about:blank",title:"Conflict",status:409,code:"STALE_BASELINE_VERSION",detail:"calendar changed"},409);
    }
    return original(request);
  }));
  fireEvent.click(screen.getByRole("button",{name:"完成当前任务"}));
  await waitFor(()=>expect(records()).toHaveLength(1));
  expect(expected).toBe(revision);
  expect(await records()[0].json()).toMatchObject({durationSeconds:75,completedTask:false});
  await waitFor(()=>expect(screen.queryByRole("heading",{name:task.title})).toBeNull());
  expect(screen.getByText(/本次未标记完成/)).toBeTruthy();
});
