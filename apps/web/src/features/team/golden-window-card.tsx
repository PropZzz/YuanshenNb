import { useEffect, useState } from "react";
import { CalendarCheck, Clock3, ShieldCheck } from "@/components/ui/reference-icons";
import type { ApiComponents } from "@/api/client";
import { Button } from "@/components/ui/button";
import { displayDay, localDate, localTime } from "@/lib/datetime";
import "./golden-window-card.css";

type Props = {
  result?: ApiComponents["RecommendMeetingResponse"];
  timezone: string;
  solo?: boolean;
  canPlan: boolean;
  onPlan: () => void;
};

export function GoldenWindowCard({ result, timezone, canPlan, onPlan, solo }: Props) {
  const [selected, setSelected] = useState(0);
  useEffect(() => { setSelected(0); }, [result]);
  const windows = result?.recommendations ?? [];
  const current = windows[selected] ?? windows[0];
  const compact = solo && !result;
  return <section className={compact ? "solo-planner surface-card" : "team-golden-card"} aria-label="推荐会议时段">
    {compact ? <div><h2>一起安排会议</h2><p>邀请成员后可对照大家的空闲时间。</p></div> : <>
    <div className="flex justify-between items-center gap-2">
      <span className="golden-tag"><CalendarCheck size={13} />{current ? `推荐 ${current.rank}` : "推荐会议时段"}</span>
      {current && <span className="golden-score">综合匹配 {current.score}/100</span>}
    </div>
    <h2 aria-live="polite">{current ? <>{displayDay(localDate(current.startAt, timezone), { month: "numeric", day: "numeric" })} <time>{localTime(current.startAt, timezone)} — {localTime(current.endAt, timezone)}</time></> : result ? "暂时没有合适的时段" : "找个大家都方便的时间"}</h2>
    <p>{current?.summary ?? (result ? "可尝试延长搜索日期、缩短会议，或调整可选参会成员后重新比较。" : "结合成员的空闲时间与精力，推荐最多三个时段。")}</p>
    {windows.length > 1 && <div className="golden-window-switcher" role="group" aria-label="推荐窗口切换">
      {windows.map((window, index) => <button key={window.rank} type="button" aria-label={`查看第 ${window.rank} 推荐窗口`} aria-pressed={current === window} onClick={() => setSelected(index)}>
        <span>推荐 {window.rank}</span><time>{localTime(window.startAt, timezone)}–{localTime(window.endAt, timezone)}</time>
      </button>)}
    </div>}
    </>}
    <div className={compact ? "solo-action" : "golden-footer"}>{!compact && <span><ShieldCheck size={15} />确认后才会创建会议</span>}<Button variant={compact ? "outline" : "secondary"} onClick={onPlan} disabled={!canPlan}><Clock3 size={15} />查找会议时间</Button></div>
  </section>;
}
