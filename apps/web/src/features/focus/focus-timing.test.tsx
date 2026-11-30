import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useFocusBoundaryClock, useFocusTick } from "./focus-timing";

beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(new Date("2026-11-24T02:30:05Z")); });
afterEach(() => { cleanup(); vi.useRealTimers(); });

describe("focus rendering cadence", () => {
  it("keeps idle cards quiet until the next aligned minute", () => {
    const tick = vi.fn();
    renderHook(() => useFocusBoundaryClock(tick, undefined, "Asia/Shanghai"));
    act(() => vi.advanceTimersByTime(54_999)); expect(tick).not.toHaveBeenCalled();
    act(() => vi.advanceTimersByTime(1)); expect(tick).toHaveBeenCalledExactlyOnceWith(Date.now());
    act(() => vi.advanceTimersByTime(60_000)); expect(tick).toHaveBeenCalledTimes(2);
  });
  it("wakes at second-precision schedule boundaries before the next minute", () => {
    const tick = vi.fn();
    renderHook(() => useFocusBoundaryClock(tick, [{ startAt: "2026-11-24T02:30:12Z", endAt: "2026-11-24T02:30:20Z" }], "Asia/Shanghai"));
    act(() => vi.advanceTimersByTime(7_000)); expect(tick).toHaveBeenCalledTimes(1);
    act(() => vi.advanceTimersByTime(8_000)); expect(tick).toHaveBeenCalledTimes(2);
  });
  it("refreshes on focus and visibility changes and removes listeners on unmount", () => {
    const tick = vi.fn(); const view = renderHook(() => useFocusBoundaryClock(tick, [], "Asia/Shanghai"));
    act(() => { window.dispatchEvent(new Event("focus")); document.dispatchEvent(new Event("visibilitychange")); });
    expect(tick).toHaveBeenCalledTimes(2); view.unmount();
    act(() => { window.dispatchEvent(new Event("focus")); vi.advanceTimersByTime(60_000); });
    expect(tick).toHaveBeenCalledTimes(2);
  });
  it("isolates second ticks and stops them when paused", () => {
    let renders = 0;
    const view = renderHook(({ running }) => { renders++; return useFocusTick(running); }, { initialProps: { running: false } });
    act(() => vi.advanceTimersByTime(3_000)); expect(renders).toBe(1);
    view.rerender({ running: true }); const before = renders;
    act(() => vi.advanceTimersByTime(1_000)); expect(renders).toBe(before + 1); expect(view.result.current).toBe(Date.now());
    view.rerender({ running: false }); const paused = renders;
    act(() => vi.advanceTimersByTime(3_000)); expect(renders).toBe(paused);
  });
  it("refreshes at the local midnight boundary", () => {
    vi.setSystemTime(new Date("2026-11-24T15:59:58Z")); const tick = vi.fn();
    renderHook(() => useFocusBoundaryClock(tick, [], "Asia/Shanghai"));
    act(() => vi.advanceTimersByTime(2_000)); expect(tick).toHaveBeenCalledExactlyOnceWith(Date.parse("2026-11-24T16:00:00Z"));
  });
});
