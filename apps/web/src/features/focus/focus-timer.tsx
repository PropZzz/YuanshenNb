import { memo, useEffect, useRef } from "react";
import { Notice } from "@/components/ui/states";
import { formatTimer, remainingSeconds } from "./focus-clock";
import { playFocusCompleteChime } from "./focus-chime";
import { useFocusTick } from "./focus-timing";

type Timing = { startedAt: number | null; savedSeconds: number };
function elapsedAt({ startedAt, savedSeconds }: Timing, now: number) {
  return savedSeconds + (startedAt === null ? 0 : Math.max(0, Math.floor((now - startedAt) / 1000)));
}

export const FocusElapsed = memo(function FocusElapsed(props: Timing) {
  const now = useFocusTick(props.startedAt !== null);
  return <>{formatTimer(elapsedAt(props, now))}</>;
});

export const FocusTimer = memo(function FocusTimer(props: Timing & { total: number; mode: "flow" | "countdown" }) {
  const { startedAt, savedSeconds, total, mode } = props;
  const now = useFocusTick(startedAt !== null), elapsed = elapsedAt(props, now);
  const displayed = mode === "flow" ? elapsed : startedAt === null ? Math.max(0, total - savedSeconds) : remainingSeconds(startedAt + (total - savedSeconds) * 1000, now);
  const originalTitle = useRef("");
  const previousCountdown = useRef<{ startedAt: number; displayed: number } | null>(null);
  const chimedSessions = useRef(new Set<number>());
  useEffect(() => {
    originalTitle.current = document.title || "时序智配 · Temporal Intelligence Scheduler";
    return () => { document.title = originalTitle.current; };
  }, []);
  useEffect(() => {
    document.title = startedAt === null ? originalTitle.current
      : mode === "countdown" && displayed === 0 ? "专注时间已到 · 时序智配"
      : `${formatTimer(displayed)} · 专注中 · 时序智配`;
  }, [startedAt, displayed, mode]);
  useEffect(() => {
    const previous = previousCountdown.current;
    previousCountdown.current = mode === "countdown" && startedAt !== null ? { startedAt, displayed } : null;
    if (mode === "countdown" && startedAt !== null && previous?.startedAt === startedAt && previous.displayed > 0 && displayed === 0 && !chimedSessions.current.has(startedAt)) {
      chimedSessions.current.add(startedAt);
      void playFocusCompleteChime();
    }
  }, [startedAt, displayed, mode]);
  return <><div className="focus-timer"><svg viewBox="0 0 240 240" aria-hidden="true"><circle cx="120" cy="120" r="105"/><circle cx="120" cy="120" r="105" className="timer-progress" strokeDasharray={660} strokeDashoffset={660 * (1 - Math.min(1, elapsed / total))}/></svg><div><strong role="timer" aria-label="本次专注计时">{formatTimer(displayed)}</strong><span>{startedAt !== null ? "保持专注，按自己的节奏前进" : elapsed ? "已暂停 · 随时继续" : "准备好，进入专注"}</span></div></div>{mode === "countdown" && displayed === 0 && <Notice>计划专注时间已到。你可以继续工作，或主动标记任务完成。</Notice>}</>;
});
