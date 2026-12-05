import { act, cleanup, render, renderHook, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, expect, it, vi } from "vitest";
import { ProfileWeek } from "@/features/settings/profile-week";
import { GoalsPage } from "@/features/legacy/goals-page";
import { useAuthStore } from "@/stores/auth-store";
import { ReviewSummary } from "./review-summary";
import { emptyReviewSummary } from "./__fixtures__/summary";
import { useReviewSummary } from "./queries";

const summary = () => {
  const out = emptyReviewSummary("2026-12-01", "2026-12-07");
  out.focus = { totalFocusMinutes: 70.5, sessionCount: 3, streakDays: 2, accuracyRatio: .705, daily: [{ localDay: "2026-12-01", focusMinutes: 45, sessionCount: 1 }, { localDay: "2026-12-03", focusMinutes: 25.5, sessionCount: 2 }], minutesByGoalId: { "goal-a": 45, "goal-b": 25.5 } };
  out.schedule.totalPlannedMinutes = 100; return out;
};
const caches: QueryClient[] = [];
function mount(node: React.ReactNode) { const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); caches.push(cache); render(<QueryClientProvider client={cache}><MemoryRouter>{node}</MemoryRouter></QueryClientProvider>); }
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });

it("shows actual focus bars even without energy or schedules and leaves unrecorded dates absent", () => {
  mount(<ProfileWeek summary={summary()} pending={false} error={null} retry={() => {}} plannedItems={[]} plansPending={false} plansError={null} />);
  const chart = screen.getByRole("img", { name: "近 7 天实际专注时长" });
  expect([...chart.querySelectorAll("rect[data-day]")].map(node => node.getAttribute("data-day"))).toEqual(["2026-12-01", "2026-12-03"]);
  expect(chart.textContent).toContain("25.5 分钟");
  expect(screen.queryByRole("img", { name: "近 7 天认知能量" })).toBeNull();
});

it("reports actual minutes and the actual/planned ratio rather than a made-up accuracy score", () => {
  mount(<ReviewSummary summary={summary()} />);
  const metric = screen.getByText("计划 vs 实际时长").closest("article")!;
  expect(metric.textContent).toContain("70.5 分钟");
  expect(metric.textContent).toContain("70.5%");
  expect(metric.textContent).toContain("计划 100 分钟");
});

it("keeps absent actual focus explicit and does not display a zero accuracy", () => {
  mount(<ReviewSummary summary={emptyReviewSummary()} />);
  const metric = screen.getByText("计划 vs 实际时长").closest("article")!;
  expect(metric.textContent).toContain("暂无实际专注记录");
  expect(metric.textContent).not.toContain("0% 精准度");
});

it("shows goal-linked measured focus and identifies its real 62-day period", async () => {
  useAuthStore.getState().setSession("token", { id: "statistics-user", email: "stats@example.test", displayName: "投入统计", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" });
  const requests: URL[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const url = new URL(request.url); requests.push(url);
    const data = url.pathname.endsWith("/review/summary") ? { ...summary(), from: url.searchParams.get("from"), to: url.searchParams.get("to") } : { items: [] };
    return new Response(JSON.stringify(data), { headers: { "Content-Type": "application/json" } });
  }));
  mount(<GoalsPage />);
  const label = await screen.findByText("认知投入");
  await waitFor(() => expect(label.closest("article")?.textContent).toContain("70.5"));
  expect(label.closest("article")?.textContent).toContain("近 62 天");
  expect(requests.some(url => url.pathname.endsWith("/review/summary"))).toBe(true);
});

it("does not reuse another login epoch's focus summary from the shared cache", async () => {
  const account = { id: "old-user", email: "stats@example.test", displayName: "统计", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
  useAuthStore.getState().setSession("old", account);
  vi.stubGlobal("fetch", vi.fn(async () => { const data = summary(); data.focus.totalFocusMinutes = useAuthStore.getState().user?.id === "old-user" ? 70.5 : 12; return new Response(JSON.stringify(data), { headers: { "Content-Type": "application/json" } }); }));
  const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); caches.push(cache);
  const { result } = renderHook(() => useReviewSummary("2026-12-01", "2026-12-07"), { wrapper: ({ children }) => <QueryClientProvider client={cache}>{children}</QueryClientProvider> });
  await waitFor(() => expect(result.current.data?.focus.totalFocusMinutes).toBe(70.5));
  act(() => useAuthStore.getState().setSession("new", { ...account, id: "new-user" }));
  await waitFor(() => expect(result.current.data?.focus.totalFocusMinutes).toBe(12));
});
