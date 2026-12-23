import { memo, useEffect, useRef } from "react";
import { Notice } from "@/components/ui/states";
import { formatTimer, remainingSeconds } from "./focus-clock";
import { playFocusCompleteChime } from "./focus-chime";
import { useFocusTick } from "./focus-timing";
import { registerFocusTimerMount, unregisterFocusTimerMount } from "./focus-session";

type Timing = { startedAt: number | null; savedSeconds: number };
function elapsedAt({ startedAt, savedSeconds }: Timing, now: number) {
  return savedSeconds + (startedAt === null ? 0 : Math.max(0, Math.floor((now - startedAt) / 1000)));
}

export const FocusElapsed = memo(function FocusElapsed(props: Timing) {
  const now = useFocusTick(props.startedAt !== null);
  return <>{formatTimer(elapsedAt(props, now))}</>;
});

export const FocusTimer = memo(function FocusTimer(props: Timing & { total: number; mode: "flow" | "countdown"; completionId?: string; onComplete?: () => void; resting?: boolean }) {
  const { startedAt, savedSeconds, total, mode } = props;
  const now = useFocusTick(startedAt !== null), elapsed = elapsedAt(props, now);
  const displayed = mode === "flow" ? elapsed : startedAt === null ? Math.max(0, total - savedSeconds) : remainingSeconds(startedAt + (total - savedSeconds) * 1000, now);
  const originalTitle = useRef("");
  const previousCountdown = useRef<{ startedAt: number; displayed: number } | null>(null);
  const chimedSessions = useRef(new Set<number>());
  const completedSegments = useRef(new Set<string | number>());
  useEffect(() => {
    registerFocusTimerMount();
    return () => unregisterFocusTimerMount();
  }, []);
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
  useEffect(() => {
    const key = props.completionId ?? startedAt;
    if (mode !== "countdown" || startedAt === null || displayed !== 0 || key === null || !props.onComplete || completedSegments.current.has(key)) return;
    completedSegments.current.add(key);
    props.onComplete();
  }, [mode, startedAt, displayed, props.completionId, props.onComplete]);
  const windowStart = mode === "flow" ? Math.floor(elapsed / 3600) * 60 : 0;
  const windowMinutes = mode === "flow" ? 60 : Math.max(1, total / 60);
  const progress = mode === "flow" ? (elapsed / 60 - windowStart) / 60 : Math.min(1, elapsed / Math.max(1, total));
  return <><div className="focus-timer"><div><strong role="timer" aria-label={props.resting ? "本次休息计时" : "本次专注计时"}>{formatTimer(displayed)}</strong><span>{props.resting ? "休息剩余" : mode === "countdown" ? "剩余时间" : "已专注"} · 分 : 秒{startedAt === null && elapsed > 0 ? " · 已暂停" : ""}</span></div></div>
    <div className="focus-tick-ruler" aria-hidden="true">
      <div className="focus-ticks">{Array.from({length:61},(_,i)=><i key={i} className={i % 5 === 0 ? "major" : ""} style={{left:`${i/60*100}%`}} />)}<b style={{left:`${Math.max(0,Math.min(100,progress*100))}%`}} /></div>
      <div className="focus-tick-labels">{Array.from({length:7},(_,i)=><span key={i}>{Math.round(windowStart+i*windowMinutes/6)}{i===6?" 分钟":""}</span>)}</div>
    </div>{mode === "countdown" && displayed === 0 && !props.resting && <Notice>计划专注时间已到。你可以继续工作、开始休息，或主动标记任务完成。</Notice>}</>;
});
