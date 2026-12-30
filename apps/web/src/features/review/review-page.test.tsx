import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { cleanup, render, renderHook, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { ReviewPage } from "@/features/legacy/review-page";
import { downloadText } from "@/features/legacy/local-data";
import { useInvalidateSchedule } from "@/features/calendar/queries";
import { queryKeys } from "@/api/query-keys";
import { useAuthStore } from "@/stores/auth-store";
import { localDate, shiftDay, weekDays } from "@/lib/datetime";
import { emptyReviewSummary } from "./__fixtures__/summary";

vi.mock("@/features/legacy/local-data", async importOriginal => ({ ...await importOriginal<typeof import("@/features/legacy/local-data")>(), downloadText: vi.fn() }));
let cache: QueryClient;
const requests: URL[] = [];
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
function populated(from: string, to: string) {
  const out = emptyReviewSummary(from, to);
  const daily = [
    { localDay: from, score: 88, tier: "peak" as const, dataFreshness: "live_wearable" as const, computedAt: `${from}T06:00:00Z` },
    { localDay: shiftDay(from, 2), score: 56, tier: "steady" as const, dataFreshness: "replay_demo" as const, computedAt: `${shiftDay(from, 2)}T06:00:00Z` },
  ];
  out.energy = { daily, recordedDays: 2, averageScore: 72, peakDay: daily[0], lowestDay: daily[1] };
  out.schedule = { totalItems: 14, completedItems: 9, pendingItems: 5, cancelledItems: 2, completionRate: 9 / 14, totalPlannedMinutes: 600, completedPlannedMinutes: 360, byCategory: [{ category: "deep_work", itemCount: 14, completedCount: 9, plannedMinutes: 600 }] };
  out.rescue = { totalCount: 25, appliedCount: 18, revertedCount: 7, byReason: { urgent_task: 20, team_meeting_overload: 3, wearable_fatigue: 2 }, byStrategy: { protect_deadline: 12, protect_recovery: 8, minimize_changes: 5 } };
  return out;
}
function mount() { return render(<QueryClientProvider client={cache}><MemoryRouter><ReviewPage /></MemoryRouter></QueryClientProvider>); }
beforeEach(() => {
  localStorage.clear(); requests.length = 0; vi.mocked(downloadText).mockClear();
  useAuthStore.getState().setSession("access", { id: "review-user", displayName: "测试", email: "review@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" });
  cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const url = new URL(request.url); requests.push(url);
    if (url.pathname.endsWith("/review/summary")) return json(populated(url.searchParams.get("from")!, url.searchParams.get("to")!));
    if (url.pathname.endsWith("/rescue/history")) return json({ snapshots: [] });
    return json({ items: [], baselineVersion: "empty", baselineLocalDay: "2026-11-19" });
  }));
});
afterEach(() => { cleanup(); cache.clear(); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });

it("uses complete server period aggregates even when the latest-history list is empty", async () => {
  mount();
  const metric = await screen.findByText("平均精力");
  await waitFor(() => expect(metric.closest("article")?.textContent).toContain("72"));
  expect(metric.closest("article")?.textContent).toContain("已记录 2 天");
  expect(screen.getByText("日程调整").closest("article")?.textContent).toContain("25");
  expect(screen.getByText("日程调整").closest("article")?.textContent).toContain("已撤销 7 次");
  expect(screen.getByText("日程完成率").closest("article")?.textContent).toContain("64%");
  const reasons = screen.getByRole("group", { name: "周期救援触发原因" });
  expect(within(reasons).getByText("20 次")).toBeTruthy();
  expect(screen.getByRole("group", { name: "周期救援采纳策略" })).toBeTruthy();
  expect(requests.some(url => url.pathname.endsWith("/energy/today"))).toBe(false);
});

it("shows all three rescue strategies in results without a duplicate engineering explanation", async () => {
  mount();
  const section = (await screen.findByRole("heading", { name: "调整原因与方案" })).closest("section")!;
  for (const strategy of ["优先赶上截止时间", "多留休息时间", "少调整现有安排"]) expect(section.textContent).toContain(strategy);
  expect(screen.queryByRole("heading", { name: "服务端调度策略说明" })).toBeNull();
  expect(screen.queryByRole("heading", { name: "时序调度算法微调" })).toBeNull();
  expect(within(section).queryByRole("slider")).toBeNull();
});

it("keeps absent energy dates empty and exposes score, tier and freshness for each real point", async () => {
  mount(); const chart = await screen.findByRole("img", { name: "周期精力走势" });
  const [first] = weekDays(localDate(new Date(), "Asia/Shanghai"));
  expect([...chart.querySelectorAll("circle[data-day]")].map(point => point.getAttribute("data-day"))).toEqual([first, shiftDay(first, 2)]);
  expect(chart.querySelectorAll("polyline")).toHaveLength(0);
  expect(chart.querySelector("circle")?.textContent).toContain("88 分");
  expect(chart.querySelector("circle")?.textContent).toContain("精力峰值");
  expect(chart.querySelector("circle")?.textContent).toContain("穿戴实时");
  expect(chart.querySelectorAll("circle")[1].textContent).toContain("回放测试源");
});

it("requests date-only week/month ranges and refreshes when paging periods", async () => {
  mount(); await screen.findByRole("img", { name: "周期精力走势" }); const user = userEvent.setup();
  await user.click(screen.getByRole("button", { name: "月复盘" }));
  const month = localDate(new Date(), "Asia/Shanghai").slice(0, 7);
  await waitFor(() => expect(requests.some(url => url.pathname.endsWith("/review/summary") && url.searchParams.get("from") === `${month}-01`)).toBe(true));
  const count = requests.filter(url => url.pathname.endsWith("/review/summary")).length;
  await user.click(screen.getByRole("button", { name: "上个周期" }));
  await waitFor(() => expect(requests.filter(url => url.pathname.endsWith("/review/summary"))).toHaveLength(count + 1));
  for (const url of requests.filter(url => url.pathname.endsWith("/review/summary"))) { expect(url.searchParams.get("from")).toMatch(/^\d{4}-\d{2}-\d{2}$/); expect(url.searchParams.get("to")).toMatch(/^\d{4}-\d{2}-\d{2}$/); }
});

it("exports the actual reviewSummary and labels the limited snapshot log", async () => {
  mount(); const button = screen.getByRole("button", { name: "导出报告" });
  await waitFor(() => expect((button as HTMLButtonElement).disabled).toBe(false));
  await userEvent.setup().click(button);
  const report = JSON.parse(vi.mocked(downloadText).mock.calls[0][1]);
  expect(report.reviewSummary.rescue.totalCount).toBe(25);
  expect(report.reviewSummary.energy.recordedDays).toBe(2);
  expect(report.rescueDetailsComplete).toBe(false);
  expect(report.limitations).toContain("快照明细");
  expect(report.limitations).not.toContain("今日精力不是周期");
});

it("renders honest null metrics and links the empty trend to energy", async () => {
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { const url = new URL(request.url); if (url.pathname.endsWith("/review/summary")) return json(emptyReviewSummary(url.searchParams.get("from")!, url.searchParams.get("to")!)); return json(url.pathname.endsWith("/rescue/history") ? { snapshots: [] } : { items: [] }); }));
  mount(); await screen.findByRole("heading", { name: "本周期还没有精力记录" });
  expect(screen.getByText("平均精力").closest("article")?.textContent).toContain("—");
  expect(screen.getByText("日程完成率").closest("article")?.textContent).toContain("—");
  expect(screen.queryByRole("img", { name: "周期精力走势" })).toBeNull();
  expect(screen.getByRole("link", { name: "查看精力与穿戴同步" }).getAttribute("href")).toBe("/energy");
});

it("shows summary failures and disables export until retry succeeds", async () => {
  let ready = false;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => { const url = new URL(request.url); if (url.pathname.endsWith("/review/summary")) return ready ? json(emptyReviewSummary()) : json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, code: "SERVICE_UNAVAILABLE", detail: "周期统计暂不可用" }, 503); return json(url.pathname.endsWith("/rescue/history") ? { snapshots: [] } : { items: [] }); }));
  mount(); expect((await screen.findByRole("alert")).textContent).toContain("周期统计暂不可用");
  expect((screen.getByRole("button", { name: "导出报告" }) as HTMLButtonElement).disabled).toBe(true);
  ready = true; await userEvent.setup().click(screen.getByRole("button", { name: "重新加载" }));
  await screen.findByRole("heading", { name: "本周期还没有精力记录" });
});

it("invalidates all review ranges after schedule mutations and rescue undo", async () => {
  const key = queryKeys.review.summary("2026-11-01", "2026-11-30"); cache.setQueryData(key, { marker: true });
  const view = renderHook(() => useInvalidateSchedule(), { wrapper: ({ children }) => <QueryClientProvider client={cache}>{children}</QueryClientProvider> });
  await view.result.current(); expect(cache.getQueryState(key)?.isInvalidated).toBe(true);
});

it("keeps local notes and unsaved edits with the selected week",async()=>{
  mount();const user=userEvent.setup();
  const note=screen.getByLabelText("复盘笔记") as HTMLTextAreaElement;
  await user.type(note,"这周的笔记");
  await user.click(screen.getByRole("button",{name:"保存本机笔记"}));
  await user.click(screen.getByRole("button",{name:"上个周期"}));
  expect(note.value).toBe("");
  await user.type(note,"草稿");
  await user.click(screen.getByRole("button",{name:"下个周期"}));
  expect(note.value).toBe("这周的笔记");
  await user.click(screen.getByRole("button",{name:"上个周期"}));
  expect(note.value).toBe("草稿");
});
it("retries only failed schedule details without losing the period",async()=>{
  const original=vi.mocked(fetch).getMockImplementation()!;
  let fail=true;
  vi.stubGlobal("fetch",vi.fn(async(request:Request)=>fail && request.url.includes("/schedule/items") ? json({title:"Unavailable",status:503,code:"SERVICE_UNAVAILABLE",detail:"日程读取失败"},503):original(request)));
  mount();const retry=await screen.findByRole("button",{name:"重试加载日程明细"});
  fail=false;await userEvent.click(retry);
  await waitFor(()=>expect((screen.getByRole("button",{name:"导出报告"}) as HTMLButtonElement).disabled).toBe(false));
  expect(requests.filter(url=>url.pathname.endsWith("/review/summary"))).toHaveLength(1);
});
