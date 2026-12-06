import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter, useLocation } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { CalendarPage } from "./calendar-page";
import { TimeMap } from "./time-map";
import { useAuthStore } from "@/stores/auth-store";
import { useAssistantBridgeStore as bridge } from "@/stores/assistant-bridge-store";
import type { ApiComponents } from "@/api/client";

const user = { id: "focus-owner", displayName: "甲", email: "a@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-06T00:00:00Z", updatedAt: "2026-12-06T00:00:00Z" };
const item: ApiComponents["ScheduleItemDTO"] = { id: "saved-item", userId: user.id, title: "刚保存的安排", notes: "", startAt: "2026-12-08T12:00:00Z", endAt: "2026-12-08T13:00:00Z", category: "deep_work", cognitiveLoad: "medium", flexibility: "flexible", status: "planned", durationMinutes: 60, reminderMinutes: 10, createdAt: "2026-12-06T00:00:00Z", updatedAt: "2026-12-06T00:00:00Z" };
let cache: QueryClient;
beforeEach(() => {
  localStorage.clear();
  useAuthStore.getState().setSession("token", user);
});
afterEach(() => {
  cleanup(); cache?.clear(); useAuthStore.getState().clearSession();
  vi.unstubAllGlobals(); vi.useRealTimers(); localStorage.clear();
});
function Location() { return <output aria-label="日历地址">{useLocation().search}</output>; }

it("opens the saved date in day view, clears stale drawers and consumes focus exactly once", async () => {
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => new Response(JSON.stringify(request.url.includes("rescue/history") ? { snapshots: [] } : request.url.includes("/schedule/items") ? { items: [item] } : { localDay: "2026-12-08", score: 70, dataFreshness: "baseline_only", hourlyCurve: [], focusShields: [] }), { headers: { "Content-Type": "application/json" } })));
  bridge.getState().requestCalendarFocus({ day: "2026-12-08", highlightItemId: item.id });
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<QueryClientProvider client={cache}><MemoryRouter initialEntries={["/calendar?day=2026-12-01&view=month&new=1&time=09:00"]}><CalendarPage/><Location/></MemoryRouter></QueryClientProvider>);
  await waitFor(() => expect(screen.getByLabelText("日历地址").textContent).toContain("day=2026-12-08"));
  expect(screen.getByLabelText("日历地址").textContent).toContain("view=day");
  expect(screen.getByLabelText("日历地址").textContent).not.toContain("new=");
  expect(bridge.getState().calendarFocus).toBeNull();
  const saved = await screen.findByRole("button", { name: "刚保存的安排 20:00至21:00" });
  expect(saved.classList.contains("assistant-item-highlight")).toBe(true);
});

it("highlights and scrolls to the saved item once, then removes the highlight after 2.5 seconds", () => {
  vi.useFakeTimers();
  const scrollTo = vi.fn();
  vi.stubGlobal("matchMedia", vi.fn(() => ({ matches: true })));
  const { rerender } = render(<TimeMap days={["2026-12-08"]} items={[item]} timezone="Asia/Shanghai" showEnergy={false} onEdit={() => {}} onCreate={() => {}}/>);
  Object.defineProperty(screen.getByLabelText("日程时间地图"), "scrollTo", { value: scrollTo, configurable: true });
  rerender(<TimeMap days={["2026-12-08"]} items={[item]} timezone="Asia/Shanghai" showEnergy={false} onEdit={() => {}} onCreate={() => {}} highlightItemId={item.id} highlightRequestId="request-1"/>);
  const saved = screen.getByRole("button", { name: "刚保存的安排 20:00至21:00" });
  expect(saved.classList.contains("assistant-item-highlight")).toBe(true);
  expect(scrollTo).toHaveBeenLastCalledWith(expect.objectContaining({ behavior: "auto" }));
  act(() => vi.advanceTimersByTime(1_250));
  rerender(<TimeMap days={["2026-12-08"]} items={[{ ...item, startAt: "2026-12-08T12:15:00Z" }]} timezone="Asia/Shanghai" showEnergy={false} onEdit={() => {}} onCreate={() => {}} highlightItemId={item.id} highlightRequestId="request-1"/>);
  act(() => vi.advanceTimersByTime(1_250));
  expect(saved.classList.contains("assistant-item-highlight")).toBe(false);
});

it("clears a visible highlight immediately on account changes", () => {
  const { container } = render(<TimeMap days={["2026-12-08"]} items={[item]} timezone="Asia/Shanghai" showEnergy={false} onEdit={() => {}} onCreate={() => {}} highlightItemId={item.id} highlightRequestId="request-2"/>);
  expect(container.querySelector(".assistant-item-highlight")).not.toBeNull();
  act(() => useAuthStore.getState().setSession("other", { ...user, id: "other-owner" }));
  expect(container.querySelector(".assistant-item-highlight")).toBeNull();
});
