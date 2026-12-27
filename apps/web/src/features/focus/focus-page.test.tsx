import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter, useLocation } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { FocusPage } from "./focus-page";
import { useFocusSession } from "./focus-session";

const profile: ApiComponents["UserProfile"] = { id: "focus-user", displayName: "专注测试", email: "focus@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-19T00:00:00Z", updatedAt: "2026-11-19T00:00:00Z" };
const task = { id: "task-1", userId: profile.id, title: "真实专注任务", notes: "实际任务说明", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", status: "planned", startAt: "2026-11-19T02:00:00Z", endAt: "2026-11-19T03:00:00Z", durationMinutes: 60, reminderMinutes: 0, createdAt: "2026-11-19T00:00:00Z", updatedAt: "2026-11-19T00:00:00Z" };
const energy = { localDay: "2026-11-19", timezone: "Asia/Shanghai", computedAt: "2026-11-19T06:00:00Z", score: 55, tier: "steady", dataFreshness: "baseline_only", drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 25, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "服务端节律基线" }, diagnostics: { baselineReadyDays: 0 }, focusShields: [], hourlyCurve: [] };
const caches: QueryClient[] = []; let requests: Request[]; let microtasks: ApiComponents["MicrotaskDTO"][];
const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { "Content-Type": "application/json" } });
function Location() { return <output aria-label="当前路径">{useLocation().pathname}</output>; }
function mount() { const cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); caches.push(cache); return render(<QueryClientProvider client={cache}><MemoryRouter><FocusPage /><Location /></MemoryRouter></QueryClientProvider>); }
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date("2026-11-19T02:30:00Z"));
  localStorage.clear(); requests = []; microtasks = []; useAuthStore.getState().setSession("access", profile);
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); const path = new URL(request.url).pathname;
    if (path.endsWith("/schedule/items")) return json({ items: [task, { ...task, id: "task-2", title: "下一项真实任务", startAt: "2026-11-19T04:00:00Z", endAt: "2026-11-19T05:00:00Z" }], baselineVersion: "v", baselineLocalDay: "2026-11-19" });
    if (path.endsWith("/mood/entries")) { if (request.method === "GET") return json({ items: [] }); const body = await request.clone().json(); return json({ id: "cloud-mood", userId: profile.id, recordedAt: "2026-11-19T02:30:00Z", createdAt: "2026-11-19T02:30:00Z", ...body }); }
    if (path.endsWith("/microtasks")) return json({ items: microtasks });
    if (path.endsWith("/rescue/history")) return json({ snapshots: [] });
    return json(energy);
  }));
});
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); vi.useRealTimers(); });

describe("日历数据可用性", () => {
  it("加载与失败时不显示虚假的空日程，重试成功后恢复安排", async () => {
    const original = globalThis.fetch;
    let fail = true;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) =>
      fail && request.url.includes("/schedule/items")
        ? new Response(null, { status: 503 }) : original(request)));
    mount();
    expect(screen.getAllByText("正在读取日历安排…")).toHaveLength(2);
    const retry = await screen.findByRole("button", { name: "重试读取日历" });
    expect(screen.getByText("服务暂时不可用，请稍后重试")).toBeTruthy();
    expect(screen.queryByText("今天还没有安排。")).toBeNull();
    expect(screen.queryByText(/暂时没有更多待办/)).toBeNull();
    expect(screen.getAllByText(/日历读取失败/)).toHaveLength(2);
    fail = false;
    fireEvent.click(retry);
    await screen.findAllByText("真实专注任务");
    expect(screen.queryByText(/日历读取失败/)).toBeNull();
  });

  it("后台刷新失败时保留已有安排并标注来源", async () => {
    mount();
    await screen.findAllByText("真实专注任务");
    const original = globalThis.fetch;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) =>
      request.url.includes("/schedule/items") ? new Response(null, { status: 503 }) : original(request)));
    await act(async () => { await caches.at(-1)!.refetchQueries(); });
    expect(await screen.findAllByText(/显示上次读取的安排/)).toHaveLength(2);
    expect(screen.getAllByText("真实专注任务").length).toBeGreaterThan(0);
  });
});

describe("focus screen wake lock", () => {
  const wakeDescriptor = Object.getOwnPropertyDescriptor(navigator, "wakeLock");
  const visibilityDescriptor = Object.getOwnPropertyDescriptor(document, "visibilityState");
  function lock() {
    const sentinel = { released: false, release: vi.fn(async () => { sentinel.released = true; }) };
    return sentinel;
  }
  function support(request: ReturnType<typeof vi.fn> | undefined) {
    Object.defineProperty(navigator, "wakeLock", { configurable: true, value: request ? { request } : undefined });
  }
  function visibility(state: DocumentVisibilityState) {
    Object.defineProperty(document, "visibilityState", { configurable: true, value: state });
    document.dispatchEvent(new Event("visibilitychange"));
  }
  async function enter() {
    const view = mount(); await screen.findByRole("heading", { name: task.title });
    fireEvent.click(screen.getByRole("button", { name: "沉浸 · 勿扰" }));
    return view;
  }
  beforeEach(() => { Object.defineProperty(document, "visibilityState", { configurable: true, value: "visible" }); });
  afterEach(() => {
    if (wakeDescriptor) Object.defineProperty(navigator, "wakeLock", wakeDescriptor); else Reflect.deleteProperty(navigator, "wakeLock");
    if (visibilityDescriptor) Object.defineProperty(document, "visibilityState", visibilityDescriptor); else Reflect.deleteProperty(document, "visibilityState");
  });

  it("requests only while running or immersive and releases after both stop", async () => {
    const sentinel = lock(), request = vi.fn().mockResolvedValue(sentinel); support(request);
    mount(); await screen.findByRole("heading", { name: task.title });
    expect(request).not.toHaveBeenCalled();
    act(() => useFocusSession.getState().start(profile.id, task.id, task.startAt));
    await waitFor(() => expect(request).toHaveBeenCalledExactlyOnceWith("screen"));
    fireEvent.click(screen.getByRole("button", { name: "沉浸 · 勿扰" }));
    act(() => useFocusSession.getState().pause());
    expect(sentinel.release).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "退出沉浸" }));
    await waitFor(() => expect(sentinel.release).toHaveBeenCalledTimes(1));
  });

  it("reacquires on becoming visible without accumulating active locks", async () => {
    const first = lock(), second = lock();
    const request = vi.fn().mockResolvedValueOnce(first).mockResolvedValueOnce(second); support(request);
    const view = await enter(); await waitFor(() => expect(request).toHaveBeenCalledTimes(1));
    await act(async () => visibility("hidden"));
    expect(first.release).toHaveBeenCalledTimes(1); expect(request).toHaveBeenCalledTimes(1);
    await act(async () => visibility("visible"));
    expect(request).toHaveBeenCalledTimes(2);
    await act(async () => visibility("visible")); expect(request).toHaveBeenCalledTimes(2);
    view.unmount(); expect(second.release).toHaveBeenCalledTimes(1);
    await act(async () => visibility("visible")); expect(request).toHaveBeenCalledTimes(2);
  });

  it("releases a request that resolves after deactivation", async () => {
    const sentinel = lock(); let resolve!: (value: typeof sentinel) => void;
    const request = vi.fn(() => new Promise<typeof sentinel>(done => { resolve = done; })); support(request);
    await enter(); expect(request).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole("button", { name: "退出沉浸" }));
    await act(async () => resolve(sentinel));
    expect(sentinel.release).toHaveBeenCalledTimes(1);
    await act(async () => visibility("visible")); expect(request).toHaveBeenCalledTimes(1);
  });

  it("releases a request that resolves after unmount", async () => {
    const sentinel = lock(); let resolve!: (value: typeof sentinel) => void;
    const request = vi.fn(() => new Promise<typeof sentinel>(done => { resolve = done; })); support(request);
    const view = await enter(); expect(request).toHaveBeenCalledTimes(1); view.unmount();
    await act(async () => resolve(sentinel)); expect(sentinel.release).toHaveBeenCalledTimes(1);
  });

  it("can reacquire while a hidden tab's late lock is still being released", async () => {
    const first = lock(), second = lock();
    let resolveRequest!: (value: typeof first) => void, finishRelease!: () => void;
    first.release.mockImplementation(() => new Promise<void>(done => { finishRelease = done; }));
    const request = vi.fn()
      .mockImplementationOnce(() => new Promise<typeof first>(done => { resolveRequest = done; }))
      .mockResolvedValueOnce(second);
    support(request); const view = await enter();
    await act(async () => visibility("hidden"));
    await act(async () => resolveRequest(first)); expect(first.release).toHaveBeenCalledTimes(1);
    await act(async () => visibility("visible"));
    expect(request).toHaveBeenCalledTimes(2);
    await act(async () => finishRelease()); view.unmount(); expect(second.release).toHaveBeenCalledTimes(1);
  });

  it("retries a late rejection after the tab became visible while its request was pending", async () => {
    const sentinel = lock(); let rejectRequest!: (reason: Error) => void;
    const request = vi.fn()
      .mockImplementationOnce(() => new Promise<never>((_resolve, reject) => { rejectRequest = reject; }))
      .mockResolvedValueOnce(sentinel);
    support(request); const view = await enter(); expect(request).toHaveBeenCalledTimes(1);
    await act(async () => { visibility("hidden"); visibility("visible"); });
    expect(request).toHaveBeenCalledTimes(1);
    await act(async () => rejectRequest(new Error("Original request became inactive")));
    expect(request).toHaveBeenCalledTimes(2);
    view.unmount(); expect(sentinel.release).toHaveBeenCalledTimes(1);
  });

  it("does not retry a permission rejection without a new visibility event", async () => {
    const request = vi.fn().mockRejectedValue(new Error("Permission denied")); support(request);
    const view = await enter();
    await act(async () => undefined); expect(request).toHaveBeenCalledTimes(1);
    view.unmount();
  });

  it("keeps a later activation separate from an earlier pending request", async () => {
    const first = lock(), second = lock();
    let resolveFirst!: (value: typeof first) => void, resolveSecond!: (value: typeof second) => void;
    const request = vi.fn()
      .mockImplementationOnce(() => new Promise<typeof first>(done => { resolveFirst = done; }))
      .mockImplementationOnce(() => new Promise<typeof second>(done => { resolveSecond = done; }));
    support(request); await enter(); expect(request).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole("button", { name: "退出沉浸" }));
    fireEvent.click(screen.getByRole("button", { name: "沉浸 · 勿扰" })); expect(request).toHaveBeenCalledTimes(2);
    await act(async () => { resolveSecond(second); resolveFirst(first); });
    expect(first.release).toHaveBeenCalledTimes(1); expect(second.release).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "退出沉浸" })); expect(second.release).toHaveBeenCalledTimes(1);
  });

  it("silently handles rejected requests and releases", async () => {
    const sentinel = lock(); sentinel.release.mockRejectedValue(new Error("Release denied"));
    const request = vi.fn().mockRejectedValueOnce(new Error("Permission denied")).mockResolvedValueOnce(sentinel); support(request);
    const view = await enter(); await waitFor(() => expect(request).toHaveBeenCalledTimes(1));
    await act(async () => visibility("visible")); expect(request).toHaveBeenCalledTimes(2);
    view.unmount(); await act(async () => undefined); expect(sentinel.release).toHaveBeenCalledTimes(1);
  });

  it("silently skips unsupported browsers", async () => {
    support(undefined); const view = await enter();
    await act(async () => { visibility("hidden"); visibility("visible"); });
    fireEvent.click(screen.getByRole("button", { name: "退出沉浸" })); view.unmount();
  });
});

describe("restored local focus tools", () => {
  it("adds and completes task-isolated local steps without writing schedule changes", async () => {
    mount(); await screen.findByRole("heading", { name: task.title }); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "添加子任务" }));
    await user.type(screen.getByLabelText("子任务内容"), "整理真实材料"); await user.click(within(screen.getByPlaceholderText("写下一个具体的小步骤").closest("form")!).getByRole("button", { name: "保存" }));
    const step = screen.getByRole("checkbox", { name: "整理真实材料" }); await user.click(step);
    expect((step as HTMLInputElement).checked).toBe(true); expect(screen.getByText("1 / 1 已完成")).toBeTruthy();
    const stored = JSON.parse(localStorage.getItem(`shixu:focus-steps:${profile.id}:task-1`) ?? "[]");
    expect(stored[0]).toMatchObject({ text: "整理真实材料", done: true });
    await user.click(screen.getByRole("button", { name: /下一项真实任务.*选择专注/ }));
    expect(screen.queryByRole("checkbox", { name: "整理真实材料" })).toBeNull();
    expect(requests.every(request => request.method === "GET")).toBe(true);
  });
  it("captures fleeting notes on Enter and reloads only the current account's local notes", async () => {
    const first = mount(); await screen.findByRole("heading", { name: task.title });
    await userEvent.setup().type(screen.getByLabelText("随手记"), "稍后核对材料{Enter}");
    expect(screen.getByText("稍后核对材料")).toBeTruthy(); first.unmount();
    mount(); expect(await screen.findByText("稍后核对材料")).toBeTruthy();
    await act(async () => useAuthStore.getState().setSession("next-access", { ...profile, id: "another-account" }));
    expect(screen.queryByText("稍后核对材料")).toBeNull();
  });
  it("records a quick subjective feeling in the cloud then opens energy without changing the server score", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    await userEvent.setup().click(screen.getByRole("button", { name: "疲惫" }));
    await waitFor(() => expect(screen.getByLabelText("当前路径").textContent).toBe("/energy"));
    const saved = requests.find(request => request.method === "POST" && new URL(request.url).pathname === "/api/v1/mood/entries");
    expect(await saved!.clone().json()).toMatchObject({ emotion: "Fatigued", kind: "checkin" });
    expect(localStorage.getItem(`shixu:mood-journal:${profile.id}`)).toBeNull();
    expect(requests.filter(request => request.method !== "GET")).toHaveLength(1);
  });
  it("keeps focus open and reports a failed quick feeling cloud save", async () => {
    const previous = globalThis.fetch;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" ? new Response(JSON.stringify({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, code: "SERVICE_UNAVAILABLE", detail: "体感暂未保存" }), { status: 503, headers: { "Content-Type": "application/json" } }) : previous(request)));
    mount(); await screen.findByRole("heading", { name: task.title }); await userEvent.setup().click(screen.getByRole("button", { name: "疲惫" }));
    await waitFor(() => expect(screen.getByRole("alert").textContent).toContain("体感暂未保存")); expect(screen.getByLabelText("当前路径").textContent).not.toBe("/energy");
  });  it("offers four honest synthesized soundscapes and reports unsupported audio instead of pretending to play", async () => {
    vi.stubGlobal("AudioContext", undefined); mount(); await screen.findByRole("heading", { name: task.title });
    const section = screen.getByRole("region", { name: "背景音" });
    for (const name of ["森林细雨", "咖啡馆", "海浪", "低沉背景音"]) expect(within(section).getByRole("button", { name: new RegExp(name) })).toBeTruthy();
    fireEvent.change(within(section).getByLabelText("音量"), { target: { value: "35" } });
    await userEvent.setup().click(within(section).getByRole("button", { name: /森林细雨/ }));
    expect((await within(section).findByRole("alert")).textContent).toContain("声音");
    expect(within(section).queryByText(/播放中/)).toBeNull();
  });
  it("offers a reversible local immersion view while preserving the existing task timer", async () => {
    mount(); await screen.findByRole("heading", { name: task.title }); const user = userEvent.setup();
    const before = screen.getByRole("timer", { name: "本次专注计时" }).textContent;
    await user.click(screen.getByRole("button", { name: "沉浸 · 勿扰" }));
    expect(screen.getByText(/不会屏蔽系统通知/)).toBeTruthy(); expect(screen.getByRole("timer").textContent).toBe(before);
    await user.click(screen.getByRole("button", { name: "退出沉浸" }));
    expect(screen.queryByRole("button", { name: "退出沉浸" })).toBeNull();
    expect(requests.every(request => request.method === "GET")).toBe(true);
  });
  it("shows real navigation for microtasks and teams without invented gaps or online peers", async () => {
    mount(); await screen.findByRole("heading", { name: task.title });
    expect(screen.getByRole("heading", { name: "可安排的小任务" })).toBeTruthy();
    expect(screen.getByRole("link", { name: /查看小任务/ }).getAttribute("href")).toBe("/microtasks");
    expect(screen.getByRole("link", { name: /查看团队/ }).getAttribute("href")).toBe("/team");
    expect(screen.queryByText(/正在静默冲刺|探测到 15m 缝隙/)).toBeNull();
  });
  it("lists cloud short microtasks and does not treat unimported local tasks as cloud records", async () => {
    localStorage.setItem(`shixu:local-workspace:v1:${profile.id}`, JSON.stringify({ version: 1, tasks: [{ id: "old-local", title: "未导入的本机小事", description: "", duration: 5, priority: "P2", load: "low", tags: [], completed: false, createdAt: "2026-11-19T00:00:00Z" }], goals: [], drafts: {} }));
    microtasks = [{ id: "m1", userId: profile.id, title: "核对文档链接", description: "", durationMinutes: 10, priority: "P2", cognitiveLoad: "low", tags: [], completed: false, completedAt: null, goalId: null, archived: false, createdAt: "2026-11-19T00:00:00Z", updatedAt: "2026-11-19T00:00:00Z" }];
    mount(); await screen.findByRole("heading", { name: task.title });
    expect(await screen.findByText("核对文档链接")).toBeTruthy(); expect(screen.queryByText("未导入的本机小事")).toBeNull();
    expect(screen.getByRole("link", { name: "将 核对文档链接 排入日历" }).getAttribute("href")).toContain("/calendar?new=1");
    expect(requests.some(request => new URL(request.url).pathname === "/api/v1/microtasks")).toBe(true);
  });});
