import { useEffect, useState } from "react";
import { dayRange, localDate } from "@/lib/datetime";

type Boundary = { startAt: string; endAt: string; noticeAt?: string };

// Calendar cards need wall-clock boundaries, not a render every second.
export function useFocusBoundaryClock(tick: (now: number) => void, items: readonly Boundary[] | undefined, timezone: string) {
  useEffect(() => {
    let timeout: number;
    function schedule() {
      const now = Date.now();
      let next = Math.min(now - now % 60_000 + 60_000, Date.parse(dayRange(localDate(now, timezone), timezone).to));
      for (const item of items ?? []) for (const value of [item.noticeAt, item.startAt, item.endAt]) {
        const boundary = Date.parse(value ?? "");
        if (boundary > now) next = Math.min(next, boundary);
      }
      timeout = window.setTimeout(refresh, Math.max(1, next - now));
    }
    function refresh() { window.clearTimeout(timeout); tick(Date.now()); schedule(); }
    schedule();
    window.addEventListener("focus", refresh);
    document.addEventListener("visibilitychange", refresh);
    return () => { window.clearTimeout(timeout); window.removeEventListener("focus", refresh); document.removeEventListener("visibilitychange", refresh); };
  }, [tick, items, timezone]);
}

export function useFocusTick(running: boolean) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    if (!running) return;
    const tick = () => setNow(Date.now());
    tick();
    const interval = window.setInterval(tick, 1000);
    window.addEventListener("focus", tick);
    document.addEventListener("visibilitychange", tick);
    return () => { window.clearInterval(interval); window.removeEventListener("focus", tick); document.removeEventListener("visibilitychange", tick); };
  }, [running]);
  return running ? now : Date.now();
}
