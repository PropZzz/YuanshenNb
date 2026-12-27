import { useEffect, useMemo, useRef, useState, type MouseEvent } from "react";
import { CalendarPlus, Circle, LockKeyhole, ShieldCheck, Users } from "@/components/ui/reference-icons";
import type { ApiComponents } from "@/api/client";
import { Button } from "@/components/ui/button";
import { dayRange, localTime, localDate } from "@/lib/datetime";
import "./team-time-map.css";

type Member = ApiComponents["MemberAvailabilityView"];
type Slot = ApiComponents["AvailabilitySlot"];
type ViewMode = "timeline" | "availability";
type AvailabilityTier = "all" | "high" | "low" | "none";

const HOUR_MS = 3_600_000;
const SLOT_MS = 1_800_000;
const HOUR_WIDTH = 64;
const slotLabels = { busy: "忙碌", focus_shield: "深度专注保护", soft_busy: "可协商安排" } as const;
const tierLabels: Record<AvailabilityTier, string> = {
  all: "全员无占用",
  high: "多数空闲",
  low: "少数空闲",
  none: "全员占用",
};

export interface AvailabilityBucket {
  start: number;
  end: number;
  startIso: string;
  rangeLabel: string;
  startLabel: string;
  endLabel: string;
  hourKey: number;
  hourLabel: string;
  freeMembers: Member[];
  softBusyMembers: Member[];
  focusShieldMembers: Member[];
  busyMembers: Member[];
  freeCount: number;
  total: number;
  tier: AvailabilityTier;
}

// Display geometry only: preserve all server intervals and separate overlaps into rows.
function projectSlots(slots: Slot[], from: number, to: number) {
  const ends: number[] = [];
  return slots.map(slot => ({ slot, start: Math.max(from, Date.parse(slot.startAt)), end: Math.min(to, Date.parse(slot.endAt)) }))
    .filter(item => item.end > item.start)
    .sort((a, b) => a.start - b.start || a.end - b.end)
    .map(item => {
      let lane = ends.findIndex(end => end <= item.start);
      if (lane < 0) lane = ends.length;
      ends[lane] = item.end;
      return { ...item, lane, left: (item.start - from) / (to - from) * 100, width: (item.end - item.start) / (to - from) * 100 };
    });
}

function buildAvailabilitySlots(members: Member[], from: number, to: number, timezone: string): AvailabilityBucket[] {
  const total = members.length;
  const buckets: AvailabilityBucket[] = [];
  for (let start = from; start < to; start += SLOT_MS) {
    const end = Math.min(to, start + SLOT_MS);
    const freeMembers: Member[] = [];
    const softBusyMembers: Member[] = [];
    const focusShieldMembers: Member[] = [];
    const busyMembers: Member[] = [];

    for (const member of members) {
      let hasShield = false;
      let hasBusy = false;
      let hasSoft = false;
      for (const slot of member.slots) {
        const sStart = Date.parse(slot.startAt);
        const sEnd = Date.parse(slot.endAt);
        if (sStart < end && sEnd > start) {
          if (slot.kind === "focus_shield") hasShield = true;
          else if (slot.kind === "busy") hasBusy = true;
          else if (slot.kind === "soft_busy") hasSoft = true;
        }
      }
      if (hasShield) focusShieldMembers.push(member);
      else if (hasBusy) busyMembers.push(member);
      else if (hasSoft) softBusyMembers.push(member);
      else freeMembers.push(member);
    }

    const freeCount = freeMembers.length;
    const ratio = total > 0 ? freeCount / total : 0;
    const tier: AvailabilityTier = freeCount === total ? "all" : freeCount === 0 ? "none" : ratio >= 0.5 ? "high" : "low";
    const startLabel = localTime(start, timezone);
    const endLabel = end === to ? "24:00" : localTime(end, timezone);
    const hourKey = Math.floor((start - from) / HOUR_MS);
    const hourStart = from + hourKey * HOUR_MS;

    buckets.push({
      start,
      end,
      startIso: new Date(start).toISOString(),
      rangeLabel: `${startLabel}–${endLabel}`,
      startLabel,
      endLabel,
      hourKey,
      hourLabel: localTime(hourStart, timezone),
      freeMembers,
      softBusyMembers,
      focusShieldMembers,
      busyMembers,
      freeCount,
      total,
      tier,
    });
  }
  return buckets;
}

function summarizeAvailability(buckets: AvailabilityBucket[]) {
  let allFreeCount = 0;
  let bestStart = -1;
  let bestEnd = -1;
  let runStart = -1;
  let runEnd = -1;
  for (let i = 0; i < buckets.length; i++) {
    const bucket = buckets[i];
    if (bucket.tier === "all") {
      allFreeCount++;
      if (runStart < 0) runStart = i;
      runEnd = i;
      if (runEnd - runStart > bestEnd - bestStart) {
        bestStart = runStart;
        bestEnd = runEnd;
      }
    } else {
      runStart = -1;
      runEnd = -1;
    }
  }
  const longestLabel = bestStart >= 0 ? `${buckets[bestStart].startLabel}–${buckets[bestEnd].endLabel}` : null;
  return { allFreeCount, longestLabel };
}

export function TeamTimeMap({ members, day, timezone, onQuickPlan, workStart = 540 }: { workStart?: number; members: Member[]; day: string; timezone: string; onQuickPlan?: (hourStartAt: string) => void }) {
  const scroll = useRef<HTMLDivElement>(null);
  const [viewMode, setViewMode] = useState<ViewMode>("timeline");
  const [showAllDay, setShowAllDay] = useState(false);
  const [selectedStartMs, setSelectedStartMs] = useState<number | null>(null);

  const range = dayRange(day, timezone), from = Date.parse(range.from), to = Date.parse(range.to);
  const hours = (to - from) / HOUR_MS, timelineWidth = hours * HOUR_WIDTH;
  const ticks = Array.from({ length: Math.ceil(hours) + 1 }, (_, index) => Math.min(to, from + index * HOUR_MS));

  const [clock, setClock] = useState(Date.now);
  const today = localDate(clock, timezone);
  const first = Math.min(...members.flatMap(m => m.slots.map(slot => Date.parse(slot.startAt))));
  const lastPosition = useRef("");
  const manuallyScrolled = useRef(false);
  const initialHour = day === today ? (clock - from) / HOUR_MS - 0.75 :
    day < today && Number.isFinite(first) ? (first - from) / HOUR_MS - 0.5 : workStart / 60;
  useEffect(() => {
    const timer = window.setInterval(() => setClock(Date.now()), 60_000);
    return () => window.clearInterval(timer);
  }, []);
  useEffect(() => {
    const node = scroll.current;
    const key = [day, timezone, viewMode].join("/");
    if (key !== lastPosition.current) {
      manuallyScrolled.current = false;
      lastPosition.current = key;
    }
    if (!node || manuallyScrolled.current) return;
    node.scrollLeft = Math.max(0, initialHour * HOUR_WIDTH);
  }, [day, timezone, viewMode, initialHour]);
  function centerNow() {
    if (!scroll.current) return;
    manuallyScrolled.current = false;
    scroll.current.scrollLeft = Math.max(0, ((Date.now() - from) / HOUR_MS - 0.75) * HOUR_WIDTH);
  }

  useEffect(() => {
    setSelectedStartMs(null);
  }, [day, timezone]);

  const allBuckets = useMemo(() => buildAvailabilitySlots(members, from, to, timezone), [members, from, to, timezone]);
  const visibleBuckets = useMemo(() => {
    if (showAllDay || hours < 22) return allBuckets;
    const winStart = from + 8 * HOUR_MS;
    const winEnd = from + 22 * HOUR_MS;
    return allBuckets.filter(b => b.start >= winStart && b.start < winEnd);
  }, [allBuckets, from, hours, showAllDay]);

  const summary = useMemo(() => summarizeAvailability(visibleBuckets), [visibleBuckets]);
  const hourGroups = useMemo(() => {
    const groups: { hourKey: number; hourLabel: string; slots: AvailabilityBucket[] }[] = [];
    for (const bucket of visibleBuckets) {
      const last = groups[groups.length - 1];
      if (last && last.hourKey === bucket.hourKey) last.slots.push(bucket);
      else groups.push({ hourKey: bucket.hourKey, hourLabel: bucket.hourLabel, slots: [bucket] });
    }
    return groups;
  }, [visibleBuckets]);

  const selectedBucket = useMemo(() => {
    if (!visibleBuckets.length) return null;
    if (selectedStartMs !== null) {
      const found = visibleBuckets.find(b => b.start === selectedStartMs);
      if (found) return found;
    }
    return visibleBuckets.find(b => b.tier === "all") ?? visibleBuckets[0];
  }, [selectedStartMs, visibleBuckets]);

  if (members.length === 0) return <p className="team-map-empty">暂时没有可展示的共享安排。</p>;

  function handleTrackClick(event: MouseEvent<HTMLDivElement>) {
    if (!onQuickPlan || event.target !== event.currentTarget) return;
    const rect = event.currentTarget.getBoundingClientRect();
    if (rect.width <= 0) return;
    const hourIndex = Math.max(0, Math.min(Math.floor(hours) - 1, Math.floor(((event.clientX - rect.left) / rect.width) * hours)));
    onQuickPlan(new Date(from + hourIndex * HOUR_MS).toISOString());
  }

  return <div className="team-time-map">
    <div className="team-map-toolbar">
      <div className="team-map-mode-switch" role="group" aria-label="团队日程视图模式">
        <button type="button" className={viewMode === "timeline" ? "is-active" : undefined} aria-pressed={viewMode === "timeline"} onClick={() => setViewMode("timeline")}>时间轴</button>
        <button type="button" className={viewMode === "availability" ? "is-active" : undefined} aria-pressed={viewMode === "availability"} onClick={() => setViewMode("availability")}>空闲人数</button>
      </div>
      {viewMode === "timeline" && day === today && <Button variant="outline" size="sm" onClick={centerNow}>回到现在</Button>}
      {viewMode === "availability" && hours >= 22 && (
        <div className="team-avail-range-switch" role="group" aria-label="空闲人数时间范围">
          <button type="button" className={!showAllDay ? "is-active" : undefined} aria-pressed={!showAllDay} onClick={() => setShowAllDay(false)}>常用 08:00–22:00</button>
          <button type="button" className={showAllDay ? "is-active" : undefined} aria-pressed={showAllDay} onClick={() => setShowAllDay(true)}>全天 24 小时</button>
        </div>
      )}
    </div>

    {viewMode === "timeline" ? <>
      <div className="team-map-legend" aria-label="共享安排图例">
        <span><i className="busy" />忙碌</span><span><i className="focus_shield" />深度专注保护</span><span><i className="soft_busy" />可协商安排</span>
        {onQuickPlan && <span className="team-map-legend-hint">点击空白时间可安排会议</span>}
      </div>
      <div ref={scroll} onPointerDown={() => { manuallyScrolled.current = true; }} onWheel={() => { manuallyScrolled.current = true; }} onKeyDown={() => { manuallyScrolled.current = true; }} className="team-map-scroll" role="region" tabIndex={0} aria-label="横向滚动查看全天共享安排">
        <table className="team-map-table" aria-label="成员共享日程时间轴" style={{ width: timelineWidth + 136 }}>
          <colgroup><col style={{ width: 136 }} /><col style={{ width: timelineWidth }} /></colgroup>
          <thead><tr><th scope="col" className="team-map-name">成员<span>{hours} 小时 · {timezone}</span></th><th scope="col" className="team-map-axis-cell"><span className="sr-only">所选日期的本地时间刻度</span><div className="team-map-axis">{day === today && <i className="team-now-mark" aria-hidden="true" style={{left: ((clock-from)/(to-from)*100)+"%"}} />}
            {ticks.map((at, index) => {
              const left = `${(at - from) / (to - from) * 100}%`;
              const posClass = index === 0 ? "first" : index === ticks.length - 1 ? "last" : undefined;
              const label = at === to ? "24:00" : localTime(at, timezone);
              const fullTitle = new Intl.DateTimeFormat("zh-CN", { timeZone: timezone, hour: "2-digit", minute: "2-digit", timeZoneName: "shortOffset" }).format(at);
              if (onQuickPlan && at < to) {
                return <button key={at} type="button" style={{ left }} className={`team-map-axis-btn ${posClass ?? ""}`} title={`${fullTitle} · 点击从此时间附近发起排会`} aria-label={`从 ${label} 附近发起智能排会`} onClick={() => onQuickPlan(new Date(at).toISOString())}><time dateTime={new Date(at).toISOString()}>{label}</time></button>;
              }
              return <time key={at} dateTime={new Date(at).toISOString()} style={{ left }} className={posClass} title={fullTitle}>{label}</time>;
            })}
          </div></th></tr></thead>
          <tbody>{members.map(member => {
            const slots = projectSlots(member.slots, from, to), lanes = Math.max(1, ...slots.map(slot => slot.lane + 1));
            return <tr key={member.userId}><th scope="row" className="team-map-name"><strong title={member.displayName}>{member.displayName}</strong><span>{member.timezone}</span></th><td className="team-map-slots-cell">
              <div className={`team-map-track ${onQuickPlan ? "is-interactive" : ""}`} style={{ height: lanes * 42 + 12, backgroundSize: `${HOUR_WIDTH}px 100%` }} onClick={handleTrackClick}>
                {slots.map(({ slot, lane, left, width }, index) => {
                  const label = member.privacyLevel === "full_title" && slot.title ? slot.title : slotLabels[slot.kind];
                  const period = `${localTime(slot.startAt, timezone)}–${localTime(slot.endAt, timezone)}`;
                  const Icon = slot.kind === "focus_shield" ? ShieldCheck : slot.kind === "busy" ? LockKeyhole : Circle;
                  return <div key={`${slot.startAt}-${index}`} className={`team-map-slot ${slot.kind}`} role="group" tabIndex={0} aria-label={`${label}，${period}，${slotLabels[slot.kind]}`} title={`${label} · ${period} · ${slotLabels[slot.kind]}`} style={{ left: `${left}%`, width: `${width}%`, top: lane * 42 + 6 }}><span><Icon size={11} /><strong>{label}</strong></span><time>{period}</time></div>;
                })}
                {slots.length === 0 && <span className="team-map-no-slots">没有共享占用记录</span>}
              </div>
            </td></tr>;
          })}</tbody>
        </table>
      </div>
      <p className="team-map-note">仅展示已授权的占用记录；未显示占用不代表全天空闲。横向滚动可查看全天，聚焦时间块可读取完整信息。</p>
    </> : <div className="team-avail-view">
      <div className="team-avail-meta">
        <div className="team-avail-legend" aria-label="空闲人数图例">
          <span><i className="tier-all" />全员无占用</span>
          <span><i className="tier-high" />多数空闲</span>
          <span><i className="tier-low" />少数空闲</span>
          <span><i className="tier-none" />全员占用</span>
        </div>
        <p className="team-avail-summary">
          <Users size={13} aria-hidden="true" />
          <span>
            共 <strong className="tabular-nums">{members.length}</strong> 位成员 · {summary.allFreeCount > 0 ? <><strong className="tabular-nums">{summary.allFreeCount}</strong> 个半小时段全员无占用{summary.longestLabel ? <> · 最长连续 <strong className="tabular-nums">{summary.longestLabel}</strong></> : null}</> : "当前范围暂无全员无占用时段"}
          </span>
        </p>
      </div>

      <div className="team-avail-scroll" role="region" tabIndex={0} aria-label="各时段空闲人数柱状分布">
        <div className="team-avail-chart" role="group" aria-label="每半小时空闲人数">
          {hourGroups.map(group => (
            <div key={group.hourKey} className="team-avail-hour">
              <div className="team-avail-hour-bars">
                {group.slots.map(bucket => {
                  const isSelected = selectedBucket?.start === bucket.start;
                  const heightRatio = bucket.total === 0 ? 0 : bucket.freeCount === 0 ? 0.1 : Math.max(0.2, bucket.freeCount / bucket.total);
                  const label = `${bucket.rangeLabel}，${bucket.freeCount}/${bucket.total} 人无占用（${tierLabels[bucket.tier]}）`;
                  return (
                    <button
                      key={bucket.start}
                      type="button"
                      className={`team-avail-bar-btn tier-${bucket.tier} ${isSelected ? "is-selected" : ""}`}
                      aria-pressed={isSelected}
                      aria-label={label}
                      title={label}
                      onClick={() => setSelectedStartMs(bucket.start)}
                    >
                      <span className="team-avail-count tabular-nums">{bucket.freeCount}</span>
                      <span className="team-avail-track">
                        <span className="team-avail-fill" style={{ transform: `scaleY(${heightRatio.toFixed(3)})` }} />
                      </span>
                    </button>
                  );
                })}
              </div>
              <span className="team-avail-hour-label tabular-nums">{group.hourLabel}</span>
            </div>
          ))}
        </div>
      </div>

      {selectedBucket && (
        <section className="team-avail-detail" aria-live="polite" aria-label="选中时段成员状态详情">
          <div className="team-avail-detail-head">
            <div className="team-avail-detail-title">
              <strong className="tabular-nums">{selectedBucket.rangeLabel}</strong>
              <span className={`team-avail-badge tier-${selectedBucket.tier}`}>
                {tierLabels[selectedBucket.tier]} · <span className="tabular-nums">{selectedBucket.freeCount}/{selectedBucket.total}</span> 人无占用
              </span>
            </div>
            {onQuickPlan && (
              <Button variant="secondary" size="sm" onClick={() => onQuickPlan(selectedBucket.startIso)}>
                <CalendarPlus size={14} />从此时间安排会议
              </Button>
            )}
          </div>
          <div className="team-avail-groups">
            {([
              { key: "free", label: "无占用", members: selectedBucket.freeMembers },
              { key: "soft", label: "可协商安排", members: selectedBucket.softBusyMembers },
              { key: "shield", label: "深度专注保护", members: selectedBucket.focusShieldMembers },
              { key: "busy", label: "忙碌", members: selectedBucket.busyMembers },
            ] as const).filter(group => group.members.length > 0).map(group => (
              <div key={group.key} className={`team-avail-group group-${group.key}`}>
                <span className="team-avail-group-label">{group.label}（<span className="tabular-nums">{group.members.length}</span>）</span>
                <div className="team-avail-chips">
                  {group.members.map(member => (
                    <span key={member.userId} className="team-avail-chip">
                      <i aria-hidden="true" />{member.displayName}
                    </span>
                  ))}
                </div>
              </div>
            ))}
          </div>
        </section>
      )}

      <p className="team-map-note">按 30 分钟粒度统计已授权的占用记录；未显示占用不代表全天空闲。点击柱状时段可查看成员占用详情并快速安排会议。</p>
    </div>}
  </div>;
}
