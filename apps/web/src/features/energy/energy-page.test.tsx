import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { EnergyPage } from "./energy-page";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";

const snapshot: ApiComponents["EnergyTodayResponse"] = {
  localDay: "2026-11-19", timezone: "Asia/Shanghai", computedAt: "2026-11-19T06:00:00Z", score: 37, tier: "strained", dataFreshness: "baseline_only",
  drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 7, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "未连接穿戴，当前为节律基线估算" },
  diagnostics: { baselineReadyDays: 0 }, focusShields: [],
  hourlyCurve: [{ hourStartAt: "2026-11-19T01:00:00Z", score: 52, tier: "strained" }, { hourStartAt: "2026-11-19T02:00:00Z", score: 56, tier: "steady" }, { hourStartAt: "2026-11-19T03:00:00Z", score: 50, tier: "strained" }],
};
const caches: QueryClient[] = [];
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
function mount() { const cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); caches.push(cache); render(<QueryClientProvider client={cache}><MemoryRouter><EnergyPage /></MemoryRouter></QueryClientProvider>); }
beforeEach(() => { localStorage.clear(); useAuthStore.getState().setSession("access", { id: "user-1", displayName: "测试用户", email: "person@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" }); });
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });

describe("wearable energy insights", () => {
  it("offers contextual AI relief only for an actual server overload alert", async () => {
    let overloaded=false;
    const alert={triggerReason:"wearable_fatigue",message:"需要减负",recommendRescue:true};
    vi.stubGlobal("fetch",vi.fn(async(request:Request)=>{
      if(request.url.includes("/energy/today")) return json({...snapshot,...(overloaded?{overloadAlert:alert}:{})});
      if(request.url.includes("/planning/moods")) return json({items:[]});
      return json({items:[]});
    }));
    mount(); await screen.findByText("今日精力变化");
    expect(screen.queryByRole("button",{name:"让 AI 帮我减负重排"})).toBeNull();
    overloaded=true;
    await userEvent.click(screen.getByRole("button",{name:"刷新精力数据"}));
    await userEvent.click(await screen.findByRole("button",{name:"让 AI 帮我减负重排"}));
    expect(useAssistantBridgeStore.getState().launchRequest?.autoSend).toBe(true);
    expect(useAssistantBridgeStore.getState().uiContext).toEqual({activeRoute:"/energy",focusedDay:snapshot.localDay});
  });
  it("records cloud moods when randomUUID is unavailable on an HTTP deployment", async () => {
    vi.stubGlobal("crypto", {});
    const entry = { id: "cloud-1", userId: "user-1", emotion: "Focused", note: "", kind: "checkin", recordedAt: new Date().toISOString(), createdAt: new Date().toISOString() };
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => new URL(request.url).pathname === "/api/v1/mood/entries" ? json(request.method === "POST" ? entry : { items: [] }, request.method === "POST" ? 201 : 200) : json(snapshot))); mount(); await screen.findByRole("meter");
    await userEvent.setup().click(screen.getByRole("button", { name: "记录打卡" }));
    expect(await screen.findByText("已保存到云端，仅本人可见。")).toBeTruthy();
    expect(localStorage.getItem("shixu:mood-journal:user-1")).toBeNull();
  });
  it("records a private cloud mood without overwriting measured energy", async () => {
    const requests: Request[] = [];
    let entries: unknown[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); if (new URL(request.url).pathname !== "/api/v1/mood/entries") return json(snapshot); if (request.method === "POST") { const body = await request.clone().json(); const entry = { ...body, id: "cloud-1", userId: "user-1", recordedAt: new Date().toISOString(), createdAt: new Date().toISOString() }; entries = [entry]; return json(entry, 201); } return json({ items: entries }); })); mount();
    await screen.findByRole("meter"); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "轻微疲倦 Fatigued" }));
    await user.type(screen.getByLabelText("添加状态笔记"), "真实的云端状态记录");
    await user.click(screen.getByRole("button", { name: "记录打卡" }));
    expect(await screen.findByText("真实的云端状态记录")).toBeTruthy();
    expect(screen.getByRole("meter").getAttribute("aria-valuenow")).toBe("37");
    expect(requests.filter(request => request.method === "POST")).toHaveLength(1);
    expect(new URL(requests.find(request => request.method === "POST")!.url).pathname).toBe("/api/v1/mood/entries");
    expect(localStorage.getItem("shixu:mood-journal:user-1")).toBeNull();
    await user.click(screen.getByRole("button", { name: "查看打卡详情" }));
    expect(within(screen.getByRole("dialog")).getByText(/云端.*仅本人可见/)).toBeTruthy();
  });
  it("does not claim a five-minute breathing exercise is complete before its timer finishes", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(snapshot))); mount(); await screen.findByRole("meter"); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "开始 5 分钟呼吸练习" }));
    const dialog = screen.getByRole("dialog", { name: "5分钟极简节律重置" });
    expect((within(dialog).getByRole("button", { name: "完成呼吸并记入恢复" }) as HTMLButtonElement).disabled).toBe(true);
    expect(within(dialog).getByRole("button", { name: "开始 5 分钟练习" })).toBeTruthy();
    expect(localStorage.getItem("shixu:mood-journal:user-1")).toBeNull();
  });
  it("renders only the server score, real UTC chart points and an honest baseline state", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(snapshot))); mount();
    await screen.findByRole("heading", { name: "今日精力变化" });
    expect(screen.getAllByText("根据作息估算").length).toBeGreaterThan(0);
    expect(screen.getByRole("meter", { name: "个人精力电量" }).getAttribute("aria-valuenow")).toBe("37");
    const chart = screen.getByRole("img", { name: "24 小时精力预测曲线" });
    expect(chart.querySelectorAll("circle[data-hour]").length).toBe(snapshot.hourlyCurve.length);
    expect(chart.querySelector("circle[data-hour]")?.getAttribute("data-hour")).toBe(snapshot.hourlyCurve[0].hourStartAt);
    expect(screen.getByText("暂无个人 HRV 参考值")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "数据来源" })).toBeTruthy();
    expect(screen.queryByText("穿戴实时同步中")).toBeNull();
    expect(screen.getByText("暂时没有合适的专注时段")).toBeTruthy();
  });

  it.each([
    ["well_rested", "充分休息"], ["sleep_deprived", "睡眠不足"], ["high_stress", "连续高压"],
  ] as const)("requires explicit confirmation before seeding the %s replay", async (scenario, label) => {
    const requests: Request[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { requests.push(request); return request.method === "POST" ? json({ day: snapshot.localDay, scenario, seededCount: 12, latestEnergy: { ...snapshot, dataFreshness: "replay_demo" } } satisfies ApiComponents["ReplaySeedResponse"]) : json(snapshot); }));
    mount(); await screen.findByRole("heading", { name: "今日精力变化" }); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "测试回放" }));
    const dialog = screen.getByRole("dialog"); await user.click(within(dialog).getByRole("radio", { name: new RegExp(label) }));
    expect(requests.filter(request => request.method === "POST").length).toBe(0);
    expect((within(dialog).getByRole("button", { name: "确认载入回放" }) as HTMLButtonElement).disabled).toBe(true);
    await user.click(within(dialog).getByRole("checkbox", { name: /我了解/ }));
    await user.click(within(dialog).getByRole("button", { name: "确认载入回放" }));
    await waitFor(() => expect(requests.filter(request => request.method === "POST").length).toBe(1));
    const request = requests.find(request => request.method === "POST")!;
    expect(new URL(request.url).pathname).toBe("/api/v1/biometrics/replay-seed");
    expect(JSON.parse(await request.clone().text())).toMatchObject({ scenario });
    await waitFor(() => expect(screen.getAllByText("回放测试源").length).toBeGreaterThan(0));
  });

  it("shows server failures and retries instead of rendering invented samples", async () => {
    let available = false;
    vi.stubGlobal("fetch", vi.fn(async (request:Request) => request.url.includes("/mood/entries") ? json({items:[]}) : available ? json(snapshot) : json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", code: "SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, detail: "精力数据暂不可用" }, 503)));
    mount(); expect((await screen.findByRole("alert")).textContent).toContain("精力数据暂不可用");
    expect(screen.queryByRole("meter")).toBeNull(); expect(screen.queryByRole("img", { name: "24 小时精力预测曲线" })).toBeNull();
    expect((screen.getByRole("button", { name: "关怀建议" }) as HTMLButtonElement).disabled).toBe(true);
    const note = screen.getByLabelText("添加状态笔记") as HTMLInputElement;
    await userEvent.type(note,"心情草稿");
    available = true; await userEvent.setup().click(screen.getByRole("button", { name: "重新加载" }));
    await screen.findByRole("meter", { name: "个人精力电量" });
    expect(screen.getByLabelText("添加状态笔记")).toBe(note);
    expect(note.value).toBe("心情草稿");
  });

  it("keeps a failed replay visible in the confirmation dialog", async () => {
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" ? json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", code: "SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, detail: "回放写入失败，请稍后重试" }, 503) : json(snapshot)));
    mount(); await screen.findByRole("meter"); const user = userEvent.setup(); await user.click(screen.getByRole("button", { name: "测试回放" }));
    await user.click(screen.getByRole("checkbox", { name: /我了解/ })); await user.click(screen.getByRole("button", { name: "确认载入回放" }));
    await waitFor(() => expect(within(screen.getByRole("dialog")).getByRole("alert").textContent).toContain("回放写入失败"));
  });

  it("supports keyboard scrubbing on the energy curve and exposes focus-shield schedule handoff links", async () => {
    const withShield: ApiComponents["EnergyTodayResponse"] = {
      ...snapshot,
      focusShields: [{ startAt: "2026-11-19T02:00:00Z", endAt: "2026-11-19T03:00:00Z", avgScore: 56, source: "auto_peak" }],
    };
    vi.stubGlobal("fetch", vi.fn(async () => json(withShield)));
    mount();
    const scrubber = await screen.findByRole("group", { name: /精力曲线交互标尺/ });
    const user = userEvent.setup();
    scrubber.focus();
    await user.keyboard("{ArrowRight}");
    const status = screen.getByRole("status");
    expect(status.textContent).toContain("10:00");
    expect(status.textContent).toContain("56 分");
    expect(status.textContent).toContain("深度专注保护窗");
    await user.keyboard("{ArrowRight}");
    expect(status.textContent).toContain("11:00");
    expect(status.textContent).toContain("50 分");
    await user.keyboard("{ArrowLeft}");
    expect(status.textContent).toContain("10:00");
    const cta = screen.getByRole("link", { name: /在 10:00 到 11:00 安排深度专注/ });
    expect(cta.getAttribute("href")).toBe("/calendar?new=1&day=2026-11-19&time=10%3A00&endTime=11%3A00&category=deep_work&title=%E6%B7%B1%E5%BA%A6%E4%B8%93%E6%B3%A8%E4%BF%9D%E6%8A%A4");
  });

  it("renders V3 sleep debt, nap, live stress, mood calibration, and confidence diagnostics when provided", async () => {
    const v3Snapshot: ApiComponents["EnergyTodayResponse"] = {
      ...snapshot,
      score: 79,
      tier: "steady",
      dataFreshness: "live_wearable",
      drivers: {
        ...snapshot.drivers,
        sleepRecoveryScore: 78.5,
        sleepDurationMinutes: 450,
        sleepEfficiency: 0.92,
        sleepDebtMinutes: 95,
        napDurationMinutes: 30,
        liveStressDrainScore: 4.2,
        focusLoadDrainScore: 3.1,
        moodAdjustmentScore: -3.5,
        contextSwitchCount: 2,
      },
      diagnostics: {
        baselineReadyDays: 10,
        primarySource: "health_connect",
        hrvBaselineMs: 58.2,
        rhrBaselineBpm: 56.0,
        modelConfidence: 0.88,
        estimatedSleepMidpointHour: 3.5,
        circadianRegularityScore: 91,
      },
    };
    vi.stubGlobal("fetch", vi.fn(async () => json(v3Snapshot)));
    mount();
    await screen.findByText(/效率 92%/);
    expect(screen.getByText(/多日睡眠债 95 分钟/)).toBeTruthy();
    expect(screen.getByText(/午睡 \+30 分钟/)).toBeTruthy();
    expect(screen.getByText(/近期身体负担 −4.2/)).toBeTruthy();
    expect(screen.getByText(/心境软校准 -3\.5/)).toBeTruthy();
    expect(screen.getByText(/模型置信度/)).toBeTruthy();
    expect(screen.getAllByText(/03:30/).length).toBeGreaterThanOrEqual(2);
  });
});
