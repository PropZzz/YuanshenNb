import { selectOption } from "@/test/select-option";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { RescuePanel, suggestedDeadline } from "./rescue-panel";

const day = "2026-11-20";
const options: ApiComponents["RescueOptionsResponse"] = {
  day,
  baselineVersion: "baseline-v1",
  currentEnergyScore: 42,
  currentEnergyTier: "strained",
  dataFreshness: "baseline_only",
  aiAnalysis: {
    source: "llm",
    model: "gemini-2.5-flash",
    recommendedStrategy: "protect_recovery",
    headline: "建议先留出恢复缓冲再处理高负荷任务",
    reasoning: "当前精力吃紧，恢复策略可避免连续疲劳。",
    energyAssessment: "当前精力 42 分（吃紧）。",
    taskInsights: [{ title: "测试任务", recommendation: "安排在后续平稳窗口" }],
    suggestedAdjustments: ["完成后休息 15 分钟"],
  },
  options: (["protect_deadline", "protect_recovery", "minimize_changes"] as const).map(strategy => ({
    strategy, optionHash: `${strategy}-hash`, feasible: true, movedCount: 0, deferredCount: 0, recoveryMinutes: 15, overdueRiskCount: 0,
    energyMatchScore: strategy === "protect_recovery" ? 88 : 70,
    fatigueRiskLevel: strategy === "protect_recovery" ? "low" : "moderate",
    recommended: strategy === "protect_recovery",
    explanationTags: [{ code: "RECOVERY_BUFFER_GUARDED", tone: "positive", label: "已保留 15 分钟恢复缓冲" }],
    summary: "服务端给出的可执行方案", diffItems: [],
  })),
};
const json = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });
const caches: QueryClient[] = [];
function mount() {
  useAuthStore.getState().setSession("access", { id: "self", displayName: "测试", email: "self@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-19T00:00:00Z", updatedAt: "2026-11-19T00:00:00Z" });
  const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); caches.push(cache);
  render(<QueryClientProvider client={cache}><RescuePanel day={day} forceOpen onClose={() => {}} /></QueryClientProvider>);
}
beforeEach(()=>{vi.useFakeTimers({toFake:["Date"]});vi.setSystemTime(new Date("2026-11-19T02:00:00Z"));});
afterEach(() => { cleanup();vi.useRealTimers(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });

it("uses the reference drawer and prevents a deadline in the past from reaching the rescue engine",async()=>{
 const previews:unknown[]=[];vi.stubGlobal("fetch",vi.fn(async(request:Request)=>{if(request.url.endsWith("/options")){previews.push(await request.json());return json(options);}return json({snapshots:[]});}));
 mount();expect(screen.getByRole("dialog",{name:"调整日程安排"}).getAttribute("data-surface")).toBe("drawer");
 const user=userEvent.setup();await user.type(screen.getByLabelText("紧急任务"),"过期插单");
 const deadline=screen.getByLabelText("最晚完成时间");await user.clear(deadline);await user.type(deadline,"2000-01-01T10:00");await user.click(screen.getByRole("button",{name:"生成三套方案"}));
 expect(await screen.findByText(/截止时间必须晚于现在/)).toBeTruthy();expect(previews).toHaveLength(0);
});

it("prefills a capture task without requesting or applying a rescue until the user asks", async () => {
  const writes: string[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { if (request.method === "POST") writes.push(request.url); return json({ snapshots: [] }); }));
  useAuthStore.getState().setSession("access", { id: "self", displayName: "测试", email: "self@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-19T00:00:00Z", updatedAt: "2026-11-19T00:00:00Z" });
  const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); caches.push(cache);
  render(<QueryClientProvider client={cache}><RescuePanel day={day} forceOpen onClose={() => {}} initialUrgentTask={{ title: "来自快速录入的修复", notes: "先核对", durationMinutes: 45, cognitiveLoad: "medium", deadlineAt: "2026-11-20T10:00:00Z" }} /></QueryClientProvider>);
  await waitFor(() => expect((screen.getByLabelText("紧急任务") as HTMLTextAreaElement).value).toBe("来自快速录入的修复"));
  expect(screen.getByLabelText("需要时长").getAttribute("data-value")).toBe("45");
  expect((screen.getByLabelText("最晚完成时间") as HTMLInputElement).value).toBe("2026-11-20T18:00");
  expect(writes).toEqual([]);
});

it("previews fatigue recovery without inventing an urgent task and only applies after confirmation", async () => {
  const previews: unknown[] = [], applies: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/options")) { previews.push(await request.json()); return json(options); }
    if (request.url.endsWith("/apply")) { applies.push(await request.json()); return json({ snapshotId: "snapshot" }); }
    return json({ snapshots: [] });
  }));
  mount(); const user = userEvent.setup();
  await selectOption(user, screen.getByLabelText("救援原因"), "wearable_fatigue");
  expect(screen.queryByLabelText("紧急任务")).toBeNull();
  await user.click(screen.getByRole("button", { name: "生成三套方案" }));
  await screen.findByRole("button", { name: "确认调整日程" });
  expect(previews).toEqual([{ day, triggerReason: "wearable_fatigue" }]); expect(applies).toEqual([]);
  await user.click(screen.getByRole("button", { name: "确认调整日程" }));
  await waitFor(() => expect(applies).toEqual([{ day, triggerReason: "wearable_fatigue", strategy: "protect_recovery", baselineVersion: "baseline-v1", expectedOptionHash: "protect_recovery-hash" }]));
});

it("invalidates the preview when the user changes the task after calculation", async () => {
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/options") ? json(options) : json({ snapshots: [] })));
  mount(); const user = userEvent.setup();
  await user.type(screen.getByLabelText("紧急任务"), "旧任务");
  await user.click(screen.getByRole("button", { name: "生成三套方案" }));
  await screen.findByRole("button", { name: "确认调整日程" });
  await user.type(screen.getByLabelText("紧急任务"), "已改变");
  expect(screen.queryByRole("button", { name: "确认调整日程" })).toBeNull();
});

it("retains one idempotency key when retrying the same rescue after a temporary failure", async () => {
  const keys: (string | null)[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/options")) return json(options);
    if (request.url.endsWith("/apply")) {
      keys.push(request.headers.get("Idempotency-Key"));
      return keys.length === 1 ? json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", code: "SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, detail: "临时故障，请重试" }, 503) : json({ snapshotId: "snapshot" });
    }
    return json({ snapshots: [] });
  }));
  mount(); const user = userEvent.setup(); await user.type(screen.getByLabelText("紧急任务"), "重试任务");
  await user.click(screen.getByRole("button", { name: "生成三套方案" })); await user.click(await screen.findByRole("button", { name: "确认调整日程" }));
  await screen.findByText(/临时故障，请重试/); await user.click(screen.getByRole("button", { name: "确认调整日程" }));
  await waitFor(() => expect(keys).toHaveLength(2)); expect(keys[0]).toBeTruthy(); expect(keys[1]).toBe(keys[0]);
});

it("uses a secure v4 UUID fallback on HTTP and retains it when retrying",async()=>{
 const secureRandom=globalThis.crypto.getRandomValues.bind(globalThis.crypto),keys:(string|null)[]=[];vi.stubGlobal("crypto",{getRandomValues:secureRandom});
 vi.stubGlobal("fetch",vi.fn(async(request:Request)=>{if(request.url.endsWith("/options"))return json(options);if(request.url.endsWith("/apply")){keys.push(request.headers.get("Idempotency-Key"));return keys.length===1?json({type:"https://shixu.app/errors/SERVICE_UNAVAILABLE",code:"SERVICE_UNAVAILABLE",title:"Unavailable",status:503,detail:"临时故障，请重试"},503):json({snapshotId:"snapshot"});}return json({snapshots:[]});}));
 mount();const user=userEvent.setup();await selectOption(user, screen.getByLabelText("救援原因"), "wearable_fatigue");await user.click(screen.getByRole("button",{name:"生成三套方案"}));await user.click(await screen.findByRole("button",{name:"确认调整日程"}));
 await waitFor(()=>expect(keys).toHaveLength(1));expect(keys[0]).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
 await screen.findByText(/临时故障，请重试/);await user.click(screen.getByRole("button",{name:"确认调整日程"}));await waitFor(()=>expect(keys).toHaveLength(2));expect(keys[1]).toBe(keys[0]);
});

it("discards a delayed preview after the user changes its input", async () => {
  let resolvePreview!: (response: Response) => void;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/options")
    ? new Promise<Response>(resolve => { resolvePreview = resolve; })
    : json({ snapshots: [] })));
  mount(); const user = userEvent.setup();
  await user.type(screen.getByLabelText("紧急任务"), "原始任务");
  await user.click(screen.getByRole("button", { name: "生成三套方案" }));
  await selectOption(user, screen.getByLabelText("救援原因"), "team_meeting_overload");
  await act(async () => { resolvePreview(json(options)); });
  expect(screen.queryByRole("button", { name: "确认调整日程" })).toBeNull();
  expect(screen.queryByLabelText("紧急任务")).toBeNull();
});

it("救援建议按本地日期留足任务时长和缓冲，不推迟已有余量的期限", () => {
  const zone = "Asia/Shanghai";
  const now = Date.parse(day + "T09:21:00Z");
  expect(suggestedDeadline(day, zone, now, 75)).toBe("2026-11-21T18:00");
  expect(suggestedDeadline(day, "America/New_York", now, 75)).toBe(day + "T18:00");
  expect(suggestedDeadline("2026-11-22", zone, now, 480)).toBe("2026-11-22T18:00");
  expect(suggestedDeadline(day, zone, Date.parse(day + "T08:15:00Z"), 75)).toBe(day + "T18:00");
});

it("renders energy and LLM analysis card by default without any AI toggle checkbox", async () => {
  const previews: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/options")) {
      previews.push(await request.json());
      return json(options);
    }
    return json({ snapshots: [] });
  }));
  mount();
  const user = userEvent.setup();
  await selectOption(user, screen.getByLabelText("救援原因"), "wearable_fatigue");
  expect(screen.queryAllByRole("checkbox")).toHaveLength(0);
  await user.click(screen.getByRole("button", { name: "生成三套方案" }));
  expect(await screen.findByText("建议先留出恢复缓冲再处理高负荷任务")).toBeTruthy();
  expect(screen.getByText("推荐")).toBeTruthy();
  expect(screen.getAllByText(/当前精力 42 分/).length).toBeGreaterThanOrEqual(1);
  expect(previews).toEqual([{ day, triggerReason: "wearable_fatigue" }]);
});

it("accepts a custom urgent task duration via numeric input", async () => {
  const previews: Array<{ urgentTask?: { durationMinutes?: number } }> = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/options")) {
      previews.push(await request.json());
      return json(options);
    }
    return json({ snapshots: [] });
  }));
  mount();
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("紧急任务"), "自定义时长修复");
  const durInput = screen.getByLabelText("需要时长");
  await user.clear(durInput);
  await user.type(durInput, "50");
  await user.click(screen.getByRole("button", { name: "生成三套方案" }));
  await waitFor(() => expect(previews).toHaveLength(1));
  expect(previews[0].urgentTask?.durationMinutes).toBe(50);
});
