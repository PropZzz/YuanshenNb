import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { focusManager, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { StrictMode } from "react";
import { useAuthStore } from "@/stores/auth-store";
import { EnergyPage } from "./energy-page";

const snapshot: ApiComponents["EnergyTodayResponse"] = {
  localDay: "2026-11-19", timezone: "Asia/Shanghai", computedAt: "2026-11-19T06:00:00Z", score: 37, tier: "strained", dataFreshness: "baseline_only",
  drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 7, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "根据作息估算" },
  diagnostics: { baselineReadyDays: 0 }, focusShields: [], hourlyCurve: [],
};
const profile = (id: string) => ({ id, displayName: id, email: `${id}@example.com`, timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" });
const entry = (id = "cloud-1", note = "云端记录") => ({ id, userId: "user-1", emotion: "Focused" as const, note, kind: "checkin" as const, recordedAt: new Date().toISOString(), createdAt: new Date().toISOString() });
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const failure = (detail: string) => json({ type: "about:blank", status: 503, title: "Unavailable", code: "SERVICE_UNAVAILABLE", detail }, 503);
const legacyKey = "shixu:mood-journal:user-1";
const legacy = (id: string, note = id) => ({ id, at: "2026-11-18T01:00:00Z", emotion: "Focused", note, kind: "checkin" });
const caches: QueryClient[] = [];
function mount(strict = false) {
  const cache = new QueryClient({ defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false }, mutations: { retry: false } } });
  caches.push(cache);
  const content = <QueryClientProvider client={cache}><MemoryRouter><EnergyPage /></MemoryRouter></QueryClientProvider>;
  render(strict ? <StrictMode>{content}</StrictMode> : content);
  return cache;
}
function mockApi(handle: (request: Request) => Response | Promise<Response>) {
  const requests: Request[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); return new URL(request.url).pathname.startsWith("/api/v1/mood/") ? handle(request) : json(snapshot); }));
  return requests;
}
beforeEach(() => { localStorage.clear(); useAuthStore.getState().setSession("access", profile("user-1")); });
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); focusManager.setFocused(undefined); vi.useRealTimers(); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });

describe("private cloud mood journal", () => {
  it("loads and saves the journal under the app's strict lifecycle", async () => {
    let entries: ReturnType<typeof entry>[] = [];
    mockApi(request => { if (request.method === "POST") { entries = [entry()]; return json(entries[0], 201); } return json({ items: entries }); });
    mount(true); await screen.findByText("今天还没有心境记录");
    await userEvent.setup().click(screen.getByRole("button", { name: "记录打卡" }));
    await screen.findByText("已保存到云端，仅本人可见。");
    await screen.findByText("云端记录");
  });
  it("loads cloud entries and deletes only after a second explicit confirmation", async () => {
    let entries = [entry()];
    const requests = mockApi(request => { if (request.method === "DELETE") { entries = []; return new Response(null, { status: 204 }); } return json({ items: entries }); });
    mount(); await screen.findByText("云端记录"); const user = userEvent.setup();
    const get = requests.find(request => new URL(request.url).pathname === "/api/v1/mood/entries")!;
    expect(get.method).toBe("GET"); expect(Number(new URL(get.url).searchParams.get("limit"))).toBeLessThanOrEqual(500);
    await user.click(screen.getByRole("button", { name: "查看打卡详情" }));
    await user.click(within(screen.getByRole("dialog", { name: "心境打卡详情" })).getByRole("button", { name: "删除记录" }));
    expect(requests.filter(request => request.method === "DELETE")).toHaveLength(0);
    const confirmation = screen.getByRole("dialog", { name: "删除这条心境记录？" });
    await user.click(within(confirmation).getByRole("button", { name: "取消" }));
    expect(requests.filter(request => request.method === "DELETE")).toHaveLength(0);
    await user.click(within(screen.getByRole("dialog", { name: "心境打卡详情" })).getByRole("button", { name: "删除记录" }));
    await user.click(within(screen.getByRole("dialog", { name: "删除这条心境记录？" })).getByRole("button", { name: "确认删除" }));
    await waitFor(() => expect(requests.filter(request => request.method === "DELETE")).toHaveLength(1));
    expect(new URL(requests.find(request => request.method === "DELETE")!.url).pathname).toBe("/api/v1/mood/entries/cloud-1");
    await screen.findByText("今天还没有心境记录");
  });

  it("refreshes cloud entries when returning to the foreground despite the app default", async () => {
    const requests = mockApi(() => json({ items: [] }));
    mount(); await screen.findByText("今天还没有心境记录");
    const reads = () => requests.filter(request => new URL(request.url).pathname === "/api/v1/mood/entries");
    expect(reads()).toHaveLength(1);
    act(() => focusManager.setFocused(false)); act(() => focusManager.setFocused(true));
    await waitFor(() => expect(reads()).toHaveLength(2));
  });

  it("labels guest samples honestly, hides import prompts and rejects writes without changing samples", async () => {
    useAuthStore.getState().enterGuestPreview();
    localStorage.setItem("shixu:mood-journal:guest-preview", JSON.stringify([legacy("guest-old")]));
    const requests = mockApi(() => { throw new Error("Guest preview must use the static API"); });
    mount(); await screen.findByText(/游客预览演示样本：准备投入/);
    expect(screen.getAllByText(/游客示例 · 只读/).length).toBeGreaterThan(0);
    expect(screen.queryByText(/检测到 .* 条旧本机记录/)).toBeNull();
    expect(screen.queryByText("私有云端")).toBeNull();
    const user = userEvent.setup(); await user.type(screen.getByLabelText("添加状态笔记"), "游客不能写入");
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect((await screen.findByRole("alert")).textContent).toContain("只读");
    expect((screen.getByLabelText("添加状态笔记") as HTMLInputElement).value).toBe("游客不能写入");
    expect(screen.queryByText("已保存到云端，仅本人可见。")).toBeNull();
    expect(requests).toHaveLength(0);
    await user.click(screen.getAllByRole("button", { name: "查看打卡详情" })[0]);
    expect(within(screen.getByRole("dialog", { name: "心境打卡详情" })).getByText("这是游客只读示例，未保存到你的云端账号。")).toBeTruthy();
  });

  it("keeps check-in input and reports server failure without claiming success", async () => {
    mockApi(request => request.method === "POST" ? failure("心境写入失败") : json({ items: [] }));
    mount(); await screen.findByRole("meter"); const user = userEvent.setup();
    await user.type(screen.getByLabelText("添加状态笔记"), "请保留这条输入");
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect((await screen.findByRole("alert")).textContent).toContain("心境写入失败");
    expect((screen.getByLabelText("添加状态笔记") as HTMLInputElement).value).toBe("请保留这条输入");
    expect(screen.queryByText("已保存到云端，仅本人可见。")).toBeNull();
  });

  it.each([
    {}, { ...entry(), id: "" }, { ...entry(), userId: "another-account" },
    { ...entry(), emotion: "Invented" }, { ...entry(), kind: "measurement" },
    { ...entry(), note: 12 }, { ...entry(), recordedAt: "invalid" }, { ...entry(), createdAt: "2026-02-30T10:00:00Z" },
  ])("rejects malformed successful check-in responses and preserves the input (%j)", async payload => {
    mockApi(request => request.method === "POST" ? json(payload, 201) : json({ items: [] }));
    mount(); await screen.findByRole("meter"); const user = userEvent.setup();
    await user.type(screen.getByLabelText("添加状态笔记"), "响应异常时应保留");
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect((await screen.findByRole("alert")).textContent).toContain("云端心境响应格式异常");
    expect((screen.getByLabelText("添加状态笔记") as HTMLInputElement).value).toBe("响应异常时应保留");
    expect(screen.queryByText("已保存到云端，仅本人可见。")).toBeNull();
    expect(screen.queryByRole("button", { name: "查看打卡详情" })).toBeNull();
  });

  it("keeps originals and a pending import when a successful response is malformed", async () => {
    const original = JSON.stringify([legacy("old-1")]); localStorage.setItem(legacyKey, original);
    const requests = mockApi(request => request.method === "POST" ? json({}, 201) : json({ items: [] }));
    mount(); const user = userEvent.setup(); await user.click(await screen.findByRole("button", { name: "导入旧本机记录" }));
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    expect((await screen.findByRole("alert")).textContent).toContain("云端心境响应格式异常");
    expect(localStorage.getItem(legacyKey)).toBe(original);
    expect(JSON.parse(localStorage.getItem("shixu:mood-journal-import:user-1") ?? "{}").pending).toEqual(expect.any(String));
    expect(screen.queryByText("旧本机记录已全部导入云端，对应本机旧数据已清除。")).toBeNull();
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    expect((await screen.findByRole("alert")).textContent).toContain("上次导入的结果尚未确认");
    expect(requests.filter(request => request.method === "POST")).toHaveLength(1);
  });

  it("reports malformed or foreign list data as an error without presenting an empty cloud journal", async () => {
    mockApi(() => json({ items: [entry(), { ...entry("foreign"), userId: "another-account" }] }));
    mount(); expect((await screen.findByRole("alert")).textContent).toContain("云端心境响应格式异常");
    expect(screen.queryByText("今天还没有心境记录")).toBeNull();
    expect(screen.queryByText("云端记录")).toBeNull();
  });

  it("keeps a failed deletion in its confirmation dialog and leaves the cloud entry visible", async () => {
    const requests = mockApi(request => request.method === "DELETE" ? failure("心境删除失败") : json({ items: [entry()] }));
    mount(); await screen.findByText("云端记录"); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "查看打卡详情" }));
    await user.click(screen.getByRole("button", { name: "删除记录" }));
    await user.click(screen.getByRole("button", { name: "确认删除" }));
    const confirmation = screen.getByRole("dialog", { name: "删除这条心境记录？" });
    await waitFor(() => expect(within(confirmation).getByRole("alert").textContent).toContain("心境删除失败"));
    expect(requests.filter(request => request.method === "DELETE")).toHaveLength(1);
    expect(screen.queryByText("今天还没有心境记录")).toBeNull();
    await user.click(within(confirmation).getByRole("button", { name: "取消" }));
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "删除这条心境记录？" })).toBeNull());
    expect(within(screen.getByRole("dialog", { name: "心境打卡详情" })).getByText("云端记录")).toBeTruthy();
  });

  it("shows loading, read failures and retry without disguising them as empty data", async () => {
    let resolve!: (response: Response) => void;
    let recovered = false;
    mockApi(() => recovered ? json({ items: [] }) : new Promise<Response>(done => { resolve = done; }));
    mount(); await screen.findByText("正在读取云端心境记录");
    expect(screen.queryByText("今天还没有心境记录")).toBeNull();
    await act(async () => { resolve(failure("心境列表读取失败")); });
    expect((await screen.findByRole("alert")).textContent).toContain("心境列表读取失败");
    expect(screen.queryByText("今天还没有心境记录")).toBeNull();
    recovered = true; await userEvent.setup().click(screen.getByRole("button", { name: "重新加载" }));
    await screen.findByText("今天还没有心境记录");
  });

  it("reuses the client offline write guard and preserves the note", async () => {
    const requests = mockApi(() => json({ items: [] })); mount(); await screen.findByRole("meter");
    vi.stubGlobal("navigator", { onLine: false }); const user = userEvent.setup();
    await user.type(screen.getByLabelText("添加状态笔记"), "离线待保存");
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect((await screen.findByRole("alert")).textContent).toContain("当前已离线");
    expect(requests.filter(request => request.method === "POST")).toHaveLength(0);
    expect((screen.getByLabelText("添加状态笔记") as HTMLInputElement).value).toBe("离线待保存");
  });

  it("disables a pending check-in to prevent repeated writes", async () => {
    let resolve!: (response: Response) => void;
    const requests = mockApi(request => request.method === "POST" ? new Promise<Response>(done => { resolve = done; }) : json({ items: [] }));
    mount(); await screen.findByRole("meter"); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect((screen.getByRole("button", { name: "记录打卡" }) as HTMLButtonElement).disabled).toBe(true);
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect(requests.filter(request => request.method === "POST")).toHaveLength(1);
    await act(async () => { resolve(json(entry(), 201)); });
    await screen.findByText("已保存到云端，仅本人可见。");
  });

  it("imports old local entries only after an explicit action and confirmation", async () => {
    localStorage.setItem(legacyKey, JSON.stringify([legacy("old-1"), legacy("old-2")]));
    const requests = mockApi(async request => request.method === "POST" ? json({ ...entry(), ...await request.clone().json() }, 201) : json({ items: [] }));
    mount(); await screen.findByText(/检测到 2 条旧本机记录/); const user = userEvent.setup();
    expect(requests.filter(request => request.method === "POST")).toHaveLength(0);
    await user.click(screen.getByRole("button", { name: "导入旧本机记录" }));
    expect(requests.filter(request => request.method === "POST")).toHaveLength(0);
    expect(localStorage.getItem(legacyKey)).not.toBeNull();
    await user.click(within(screen.getByRole("dialog", { name: "导入旧本机心境记录？" })).getByRole("button", { name: "确认导入云端" }));
    await waitFor(() => expect(localStorage.getItem(legacyKey)).toBeNull());
    const writes = requests.filter(request => request.method === "POST"); expect(writes).toHaveLength(2);
    expect(await writes[0].clone().json()).toMatchObject({ emotion: "Focused", note: "old-1", kind: "checkin", recordedAt: "2026-11-18T01:00:00Z" });
    expect(new URL(writes[0].url).pathname).toBe("/api/v1/mood/entries");
  });

  it("preserves the original on partial import failure and skips uploaded entries when retried", async () => {
    const original = JSON.stringify([legacy("old-1"), legacy("old-2")]); localStorage.setItem(legacyKey, original);
    let fail = true;
    const requests = mockApi(async request => { if (request.method !== "POST") return json({ items: [] }); const body = await request.clone().json(); return body.note === "old-2" && fail ? failure("第二条导入失败") : json({ ...entry(), ...body }, 201); });
    mount(); const user = userEvent.setup(); await user.click(await screen.findByRole("button", { name: "导入旧本机记录" }));
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    expect((await screen.findByRole("alert")).textContent).toContain("第二条导入失败");
    expect(localStorage.getItem(legacyKey)).toBe(original);
    cleanup(); mount(); fail = false;
    await user.click(await screen.findByRole("button", { name: "导入旧本机记录" }));
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    await waitFor(() => expect(localStorage.getItem(legacyKey)).toBeNull());
    const bodies = await Promise.all(requests.filter(request => request.method === "POST").map(request => request.clone().json()));
    expect(bodies.filter(body => body.note === "old-1")).toHaveLength(1);
    expect(bodies.filter(body => body.note === "old-2")).toHaveLength(2);
  });

  it("hides old account data and ignores late writes after the session changes", async () => {
    let resolve!: (response: Response) => void;
    mockApi(request => request.method === "POST" ? new Promise<Response>(done => { resolve = done; }) : json({ items: request.headers.get("Authorization") === "Bearer access" ? [entry()] : [] }));
    mount(); await screen.findByText("云端记录"); const user = userEvent.setup();
    await user.type(screen.getByLabelText("添加状态笔记"), "旧账户的草稿");
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    act(() => useAuthStore.getState().setSession("second-access", profile("user-2")));
    await screen.findByText("今天还没有心境记录");
    expect(screen.queryByText("云端记录")).toBeNull();
    expect((screen.getByLabelText("添加状态笔记") as HTMLInputElement).value).toBe("");
    await act(async () => { resolve(json(entry("late", "旧账户的草稿"), 201)); });
    expect(screen.queryByText("已保存到云端，仅本人可见。")).toBeNull();
    expect(screen.queryByText("旧账户的草稿")).toBeNull();
  });

  it("uses a new cache and clears drafts even when the same account starts a new session", async () => {
    let resolve!: (response: Response) => void;
    mockApi(request => request.headers.get("Authorization") === "Bearer access" ? new Promise<Response>(done => { resolve = done; }) : json({ items: [entry("new-session", "新会话记录")] }));
    const cache = mount(); await screen.findByText("正在读取云端心境记录"); const user = userEvent.setup();
    await user.type(screen.getByLabelText("添加状态笔记"), "旧会话草稿");
    const oldEpoch = useAuthStore.getState().sessionEpoch;
    act(() => useAuthStore.getState().setSession("new-access", profile("user-1")));
    await screen.findByText("新会话记录");
    expect((screen.getByLabelText("添加状态笔记") as HTMLInputElement).value).toBe("");
    await act(async () => { resolve(json({ items: [entry("late", "旧会话晚到响应")] })); });
    expect(screen.queryByText("旧会话晚到响应")).toBeNull();
    expect(cache.getQueryCache().findAll({ queryKey: ["mood", "user-1", oldEpoch] })).toHaveLength(0);
  });

  it("stops an import on account change without clearing the old local records", async () => {
    const original = JSON.stringify([legacy("old-1"), legacy("old-2")]); localStorage.setItem(legacyKey, original);
    let resolve!: (response: Response) => void;
    const requests = mockApi(request => request.method === "POST" ? new Promise<Response>(done => { resolve = done; }) : json({ items: [] }));
    mount(); const user = userEvent.setup(); await user.click(await screen.findByRole("button", { name: "导入旧本机记录" }));
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    act(() => useAuthStore.getState().setSession("second-access", profile("user-2")));
    await act(async () => { resolve(json(entry(), 201)); });
    expect(requests.filter(request => request.method === "POST")).toHaveLength(1);
    expect(localStorage.getItem(legacyKey)).toBe(original);
    expect(screen.queryByText(/检测到 2 条旧本机记录/)).toBeNull();
  });

  it("persists an uncertain import attempt and refuses a duplicate retry after remount", async () => {
    const original = JSON.stringify([legacy("old-1")]); localStorage.setItem(legacyKey, original);
    const requests = mockApi(request => { if (request.method === "POST") throw new TypeError("Response lost"); return json({ items: [] }); });
    mount(); const user = userEvent.setup(); await user.click(await screen.findByRole("button", { name: "导入旧本机记录" }));
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    expect((await screen.findByRole("alert")).textContent).toContain("无法连接服务端");
    expect(localStorage.getItem(legacyKey)).toBe(original);
    cleanup(); mount();
    await user.click(await screen.findByRole("button", { name: "导入旧本机记录" }));
    await user.click(screen.getByRole("button", { name: "确认导入云端" }));
    expect((await screen.findByRole("alert")).textContent).toContain("上次导入的结果尚未确认");
    expect(requests.filter(request => request.method === "POST")).toHaveLength(1);
    expect(localStorage.getItem(legacyKey)).toBe(original);
  });

  it("waits for five minutes and explicit completion, then keeps failed breathing saves retryable", async () => {
    // Keep the retry scenario within one local day regardless of when CI runs.
    vi.useFakeTimers({ shouldAdvanceTime: true, now: new Date("2026-12-05T04:00:00Z") });
    let fail = true;
    const requests = mockApi(request => request.method === "POST" ? fail ? failure("呼吸记录保存失败") : json({ ...entry(), kind: "breathing" }, 201) : json({ items: [] }));
    mount(); await screen.findByRole("meter");
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    await user.click(screen.getByRole("button", { name: "开始 5 分钟呼吸练习" }));
    await user.click(screen.getByRole("button", { name: "开始 5 分钟练习" }));
    await act(async () => { vi.advanceTimersByTime(300000); });
    expect(requests.filter(request => request.method === "POST")).toHaveLength(0);
    await user.click(screen.getByRole("button", { name: "完成呼吸并记入恢复" }));
    expect((await screen.findByRole("alert")).textContent).toContain("呼吸记录保存失败");
    expect(screen.getByRole("dialog", { name: "5分钟极简节律重置" })).toBeTruthy();
    fail = false; await user.click(screen.getByRole("button", { name: "完成呼吸并记入恢复" }));
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "5分钟极简节律重置" })).toBeNull());
    const writes = requests.filter(request => request.method === "POST"); expect(writes).toHaveLength(2);
    expect(await writes[0].clone().json()).toMatchObject({ emotion: "Serene", kind: "breathing" });
  });
});

it("慢请求完成时区分上一条打卡和新输入的内容",async()=>{
  let resolve!:(response:Response)=>void;
  mockApi(request=>request.method==="POST"?new Promise<Response>(done=>{resolve=done;}):json({items:[]}));
  mount();await screen.findByRole("meter");
  const user=userEvent.setup();
  const note=screen.getByLabelText("添加状态笔记") as HTMLInputElement;
  await user.type(note,"早晨");
  await user.click(screen.getByRole("button",{name:"记录打卡"}));
  await user.clear(note);
  await user.type(note,"午后");
  await act(async()=>{resolve(json(entry("first","早晨"),201));});
  await screen.findByText("上一条已保存，当前修改尚未提交。");
  expect(screen.queryByText("已保存到云端，仅本人可见。")).toBeNull();
  expect(note.value).toBe("午后");
});
