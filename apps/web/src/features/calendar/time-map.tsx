import { useCallback, useEffect, useId, useRef, useState, type KeyboardEvent, type PointerEvent as ReactPointerEvent } from "react";
import { ArrowRight, ChevronDown, LockKeyhole, ShieldCheck } from "@/components/ui/reference-icons";
import type { ApiComponents } from "@/api/client";
import { displayDay, localDate, localTime, minuteLabel } from "@/lib/datetime";
import { tierLabels } from "@/features/energy/queries";
import { Dialog } from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { dragInterval, layoutDayEvents, overlapGroups, projectDayInterval } from "./calendar-layout";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { useAuthStore } from "@/stores/auth-store";
import { AssistantGhostLayer } from "./assistant-ghost-layer";
import { defaultCalendarOptions, type CalendarOptions } from "./calendar-options";
import { AttributeLegend, ScheduleLocation, ScheduleMeta, readScheduleNotes, scheduleStyle } from "./schedule-presentation";

type Item = ApiComponents["ScheduleItemDTO"];
type RescuePlan = ApiComponents["RescueOptionPlan"];
type RescueDiff = ApiComponents["RescueDiffItem"];

function minuteOfDay(iso: string, timezone: string): number {
  const hhmm = localTime(iso, timezone);
  return Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
}

interface DragCreateState {
  pointerId: number;
  day: string;
  anchorMinute: number;
  currentMinute: number;
  moved: boolean;
}

interface DragMoveState {
  pointerId: number;
  kind: "move" | "resize";
  item: Item;
  interval?: ReturnType<typeof dragInterval>;
  error?: string;
  originDay: string;
  originStartMinute: number;
  originEndMinute: number;
  durationMinutes: number;
  pointerOffsetMinute: number;
  startX: number;
  startY: number;
  targetDay: string;
  targetStartMinute: number;
  targetEndMinute: number;
  moved: boolean;
}

export function TimeMap({
  selectedDay,
  onSelectDay,
  days,
  items,
  timezone,
  energy,
  showEnergy,
  onEdit,
  onRequestDelete,
  onCreate,
  onMoveOrResize,
  rescuePreview,
  highlightItemId,
  highlightRequestId,
  options = defaultCalendarOptions,
}: {
  selectedDay?: string;
  onSelectDay?: (day: string) => void;
  days: string[];
  items: Item[];
  timezone: string;
  energy?: ApiComponents["EnergyTodayResponse"];
  showEnergy: boolean;
  onEdit: (item: Item) => void;
  onRequestDelete?: (item: Item) => void;
  onCreate: (day: string, time?: string, endTime?: string) => void;
  onMoveOrResize?: (item: Item, startAt: string, endAt: string) => void;
  rescuePreview?: RescuePlan;
  highlightItemId?: string;
  highlightRequestId?: string;
  options?: CalendarOptions;
}) {
  const scroll = useRef<HTMLDivElement>(null);
  const datesRef = useRef<HTMLDivElement>(null);
  const bodyRef = useRef<HTMLDivElement>(null);
  const dayButtons = useRef(new Map<string, HTMLButtonElement>());
  const dayColumnRefs = useRef(new Map<string, HTMLDivElement>());
  const [offscreen, setOffscreen] = useState({ aboveCount: 0, aboveTop: 0, belowCount: 0, belowTop: 0 });

  const [now, setNow] = useState(() => new Date());
  const ownerId = useAuthStore(state => state.user?.id), epoch = useAuthStore(state => state.sessionEpoch);
  const consumedHighlight = useRef<string | undefined>(undefined);
  const [highlight, setHighlight] = useState<{ itemId: string; ownerId?: string; epoch: number }>();
  const today = localDate(now, timezone);
  const nowMinutes = Number(localTime(now, timezone).slice(0, 2)) * 60 + Number(localTime(now, timezone).slice(3));

  const hourHeight = options.hourHeight;
  const events = days.map(day => {
    const entries = layoutDayEvents(items, day, timezone);
    const groups = rescuePreview ? [] : overlapGroups(entries, hourHeight).filter(group =>
      days.length > 1 || group.entries.length >= 3 ||
      group.entries.every(entry => entry.item.title === group.entries[0].item.title));
    return { day, events: entries, groups };
  });
  const allEvents = events.flatMap(day => day.events);
  const [picker, setPicker] = useState<{ day: string; id: string } | null>(null);
  const [expandedWeek, setExpandedWeek] = useState<string>();
  const weekKey = days.join(",");
  const canGroup = events.some(entry => entry.groups.length);
  const expanded = canGroup && expandedWeek === weekKey;
  const grouped = canGroup && !expanded;
  const chosenDay = picker && grouped ? events.find(entry => entry.day === picker.day) : undefined;
  const chosenGroup = chosenDay?.groups.find(group =>
    group.entries.some(event => event.item.id === picker?.id));
  useEffect(() => { if (!chosenGroup && picker) setPicker(null); }, [chosenGroup, picker]);
  const expandedTarget = useRef<{ day:string; id:string } | null>(null);
  useEffect(() => {
    if (!expanded || !expandedTarget.current) return;
    const { day, id } = expandedTarget.current;
    const node = scroll.current;
    const column = dayColumnRefs.current.get(day);
    if (!node || !column) return;
    const gutter = node.querySelector<HTMLElement>(".map-timezone")?.offsetWidth ?? 0;
    node.scrollLeft += column.getBoundingClientRect().left - node.getBoundingClientRect().left - gutter;
    const target = Array.from(column.querySelectorAll<HTMLButtonElement>("[data-item-id]")).find(btn => btn.dataset.itemId === id);
    target?.focus({preventScroll:true});
    expandedTarget.current = null;
  }, [expanded]);
  const ghost = useAssistantBridgeStore(state => state.ghostPreview);
  const ghostHours = (ghost?.items ?? []).flatMap(item => days.flatMap(day => {
    const position = projectDayInterval(item, day, timezone);
    return position ? [Math.floor(position.startMinute / 60), Math.ceil(position.endMinute / 60)] : [];
  }));

  const rescueMinutes = (rescuePreview?.diffItems ?? []).flatMap(diff => {
    const out: number[] = [];
    if (days.includes(localDate(diff.afterStartAt, timezone))) {
      out.push(Math.floor(minuteOfDay(diff.afterStartAt, timezone) / 60), Math.ceil(minuteOfDay(diff.afterEndAt, timezone) / 60));
    }
    return out;
  });

  const startHour = Math.max(
    0,
    Math.min(
      options.startHour,
      ...allEvents.map(event => Math.floor(event.startMinute / 60)),
      ...rescueMinutes,
      ...ghostHours,
      ...(days.includes(today) ? [Math.floor(nowMinutes / 60)] : []),
    ),
  );
  const endHour = Math.min(
    24,
    Math.max(
      options.endHour,
      ...allEvents.map(event => Math.ceil(event.endMinute / 60)),
      ...rescueMinutes,
      ...ghostHours,
      ...(days.includes(today) ? [Math.floor(nowMinutes / 60) + 1] : []),
    ),
  );
  useEffect(() => {
    if (!ghost || !scroll.current) return;
    const target = ghost.items.find(item => item.variant === "move_to" || item.variant === "create") ?? ghost.items[0];
    const position = target && days.flatMap(day => {
      const projection = projectDayInterval(target, day, timezone);
      return projection ? [projection] : [];
    })[0];
    if (position) scroll.current.scrollTop = Math.max(0, (position.startMinute / 60 - startHour) * hourHeight - 80);
  }, [ghost, startHour, hourHeight, timezone, days.join(",")]);

  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), 60_000);
    return () => window.clearInterval(timer);
  }, []);

  const upcoming = !ghost && !rescuePreview ? events.find(group => group.day === (selectedDay ?? days[0]))?.events
    .filter(({ item }) => item.status === "planned" && Date.parse(item.startAt) >= now.getTime())
    .sort((a, b) => a.startMinute - b.startMinute)[0] : undefined;
  function locateNext() {
    if (!upcoming) return;
    scroll.current?.scrollIntoView?.({block: "center", inline: "nearest"});
    revealSelectedDay();
    scrollToOffset(Math.max(0, (upcoming.startMinute / 60 - startHour) * hourHeight - 48));
  }

  const updateOffscreen = useCallback(() => {
    const scroller = scroll.current;
    if (!scroller) return;
    const headerHeight = datesRef.current?.offsetHeight ?? 0;
    const visibleHeight = scroller.clientHeight - headerHeight;
    if (visibleHeight <= 40 || allEvents.length === 0) {
      setOffscreen(prev =>
        prev.aboveCount === 0 && prev.belowCount === 0 ? prev : { aboveCount: 0, aboveTop: 0, belowCount: 0, belowTop: 0 },
      );
      return;
    }
    const viewTop = scroller.scrollTop;
    const viewBottom = scroller.scrollTop + visibleHeight;
    let aboveCount = 0;
    let minAboveTop = Infinity;
    let belowCount = 0;
    let minBelowTop = Infinity;
    for (const ev of allEvents) {
      const top = (ev.startMinute / 60 - startHour) * hourHeight;
      const bottom = (ev.endMinute / 60 - startHour) * hourHeight;
      if (bottom <= viewTop + 4) {
        aboveCount++;
        if (top < minAboveTop) minAboveTop = top;
      } else if (top >= viewBottom - 4) {
        belowCount++;
        if (top < minBelowTop) minBelowTop = top;
      }
    }
    const next = {
      aboveCount,
      aboveTop: Number.isFinite(minAboveTop) ? Math.max(0, minAboveTop - 16) : 0,
      belowCount,
      belowTop: Number.isFinite(minBelowTop) ? Math.max(0, minBelowTop - 48) : 0,
    };
    setOffscreen(prev =>
      prev.aboveCount === next.aboveCount &&
      prev.belowCount === next.belowCount &&
      Math.abs(prev.aboveTop - next.aboveTop) < 1 &&
      Math.abs(prev.belowTop - next.belowTop) < 1
        ? prev
        : next,
    );
  }, [allEvents, hourHeight, startHour]);

  function scrollToOffset(top: number) {
    const scroller = scroll.current;
    if (!scroller) return;
    const reduced = typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (typeof scroller.scrollTo === "function") {
      scroller.scrollTo({ top, behavior: reduced ? "auto" : "smooth" });
    } else {
      scroller.scrollTop = top;
    }
    updateOffscreen();
  }

  useEffect(() => {
    if (scroll.current) {
      scroll.current.scrollTop =
        options.autoScroll && days.includes(today) ? Math.max(0, (nowMinutes / 60 - startHour - 1) * hourHeight) : 0;
    }
    updateOffscreen();
  }, [days.join(","), options.autoScroll, hourHeight, startHour]);

  function revealSelectedDay() {
      const node = scroll.current;
      if (!node || !selectedDay || days.length < 2) return;
      const target = Array.from(node.querySelectorAll<HTMLButtonElement>('.map-date')).find(button => button.getAttribute('aria-label') === '选择 ' + selectedDay);
      if (!target || node.scrollWidth <= node.clientWidth) return;
      const a = target.getBoundingClientRect(), b = node.getBoundingClientRect();
      const gutter = node.querySelector<HTMLElement>(".map-timezone")?.offsetWidth ?? 0;
      if (a.left < b.left + gutter) node.scrollLeft += a.left - b.left - gutter;
      else if (a.right > b.right) node.scrollLeft += a.right - b.right;
  }
  useEffect(() => {
    const node = scroll.current;
    if (!node || !selectedDay || days.length < 2) return;
    const reveal = revealSelectedDay;
    const frame = requestAnimationFrame(reveal);
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(reveal);
    observer?.observe(node);
    return () => { cancelAnimationFrame(frame); observer?.disconnect(); };
  }, [selectedDay, days.join(',')]);

  const focusItem = items.find(item => item.id === highlightItemId);
  const focusDay = focusItem && days.find(day => projectDayInterval(focusItem, day, timezone));
  useEffect(() => {
    if (!highlightRequestId || !focusItem || !focusDay || consumedHighlight.current === highlightRequestId) return;
    consumedHighlight.current = highlightRequestId;
    const position = projectDayInterval(focusItem, focusDay, timezone);
    if (!position) return;
    setHighlight({ itemId: focusItem.id, ownerId, epoch });
    const top = Math.max(0, (position.startMinute / 60 - startHour) * hourHeight - 80);
    const reduced = typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (typeof scroll.current?.scrollTo === "function") scroll.current.scrollTo({ top, behavior: reduced ? "auto" : "smooth" });
    else if (scroll.current) scroll.current.scrollTop = top;
  }, [highlightRequestId, focusItem?.id, focusItem?.startAt, focusDay, timezone, startHour, hourHeight]);
  useEffect(() => {
    if (!highlight) return;
    const timer = window.setTimeout(() => setHighlight(undefined), 2_500);
    return () => window.clearTimeout(timer);
  }, [highlight]);
  const highlightedItemId = highlight?.ownerId === ownerId && highlight?.epoch === epoch ? highlight?.itemId : undefined;

  useEffect(() => {
    updateOffscreen();
    const scroller = scroll.current;
    if (!scroller || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(() => updateOffscreen());
    observer.observe(scroller);
    return () => observer.disconnect();
  }, [updateOffscreen]);

  const tracks = events.map(({ events: entries }) => {
    const lanes = expanded ? entries.reduce((max, event) => Math.max(max, event.columns), 1) : 1;
    const width = lanes > 1 ? lanes * 112 + "px" : days.length > 1 ? "var(--week-day-min, 110px)" : "220px";
    return `minmax(${width},1fr)`;
  });
  const columns = `${options.timeRuler ? 58 : 0}px ${tracks.join(" ")}`;
  const [slot, setSlot] = useState<{ day: string; minute: number; kind: "pointer" | "keyboard" } | null>(null);
  const [hoveredHour, setHoveredHour] = useState<ApiComponents["HourlyEnergyPoint"] | null>(null);
  const [dragCreate, setDragCreate] = useState<DragCreateState | null>(null);
  const dragCreateRef = useRef<DragCreateState | null>(null);
  const [dragMove, setDragMove] = useState<DragMoveState | null>(null);
  const dragMoveRef = useRef<DragMoveState | null>(null);
  const suppressNextClick = useRef(false);
  const [dragError, setDragError] = useState<string>();
  function suppressDragClick() {
    suppressNextClick.current = true;
    // A cancelled touch or resize may not produce a synthetic click.
    window.setTimeout(() => { suppressNextClick.current = false; }, 0);
  }
  const help = useId();
  const pointerHint=slot?.kind==='pointer'&&!dragCreate?.moved&&!dragMove?.moved&&!rescuePreview&&slot.minute>=startHour*60&&slot.minute<endHour*60?slot:null;
  const pointerHintTop=pointerHint?Math.max(10,Math.min((endHour-startHour)*hourHeight-10,(pointerHint.minute/60-startHour)*hourHeight)):0;

  useEffect(() => {
    setSlot(previous => (previous?.day === selectedDay ? previous : null));
    setHoveredHour(null);
  }, [selectedDay, showEnergy]);

  const clampMinute = (value: number) => Math.max(startHour * 60, Math.min(endHour * 60 - 15, 1425, value));
  const initialMinute = clampMinute(9 * 60);

  useEffect(() => {
    if (slot?.kind === "keyboard") {
      scroll.current?.querySelector<HTMLElement>("[data-slot-preview]")?.scrollIntoView?.({
        block: "nearest",
        inline: "nearest",
      });
    }
  }, [slot]);

  function minuteFromClientY(element: HTMLElement, clientY: number, snap = 15): number {
    if (!Number.isFinite(clientY)) return startHour * 60;
    const rect = element.getBoundingClientRect();
    const raw = ((clientY - rect.top) / hourHeight) * 60 + startHour * 60;
    return Math.max(startHour * 60, Math.min(endHour * 60, Math.floor(raw / snap) * snap));
  }

  function pointerMinute(button: HTMLButtonElement, clientY: number) {
    return clampMinute(minuteFromClientY(button, clientY, 15));
  }

  function dayFromClientX(clientX: number, fallbackDay: string): string {
    for (const day of days) {
      const col = dayColumnRefs.current.get(day);
      if (!col) continue;
      const rect = col.getBoundingClientRect();
      if (clientX >= rect.left && clientX <= rect.right) {
        return day;
      }
    }
    return fallbackDay;
  }

  function moveSlot(event: KeyboardEvent<HTMLButtonElement>, day: string) {
    const current = slot?.day === day ? slot.minute : initialMinute;
    let minute = current;
    let target = day;
    if (event.key === "ArrowUp") minute = current - 15;
    else if (event.key === "ArrowDown") minute = current + 15;
    else if (event.key === "Home") minute = startHour * 60;
    else if (event.key === "End") minute = endHour * 60 - 15;
    else if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
      target = days[Math.max(0, Math.min(days.length - 1, days.indexOf(day) + (event.key === "ArrowRight" ? 1 : -1)))];
    } else return;
    event.preventDefault();
    setSlot({ day: target, minute: clampMinute(minute), kind: "keyboard" });
    if (target !== day) {
      dayButtons.current.get(target)?.focus({ preventScroll: true });
      onSelectDay?.(target);
    }
  }

  // Drag-to-Create Pointer Handlers
  function handleCreatePointerDown(event: ReactPointerEvent<HTMLButtonElement>, day: string) {
    if (rescuePreview || (event.button !== undefined && event.button !== 0)) return;
    const pointerId = event.pointerId ?? 1;
    const anchorMinute = clampMinute(minuteFromClientY(event.currentTarget, event.clientY, 15));
    setSlot(event.pointerType==='mouse'?{day,minute:anchorMinute,kind:'pointer'}:null);
    setHoveredHour(null);
    try {
      event.currentTarget.setPointerCapture?.(pointerId);
    } catch {
      // Ignore capture errors in synthetic browsers
    }
    const next: DragCreateState = {
      pointerId,
      day,
      anchorMinute,
      currentMinute: anchorMinute + 30,
      moved: false,
    };
    dragCreateRef.current = next;
    setDragCreate(next);
  }

  function handleCreatePointerMove(event: ReactPointerEvent<HTMLButtonElement>, day: string) {
    const pointerId = event.pointerId ?? 1;
    const active = dragCreateRef.current;
    if (active && active.pointerId === pointerId && active.day === day) {
      const next = Math.max(startHour * 60, Math.min(endHour * 60, minuteFromClientY(event.currentTarget, event.clientY, 15)));
      const updated: DragCreateState = {
        ...active,
        currentMinute: next,
        moved: active.moved || Math.abs(next - active.anchorMinute) >= 15,
      };
      dragCreateRef.current = updated;
      setDragCreate(updated);
      return;
    }
    if (event.pointerType === "mouse") {
      const minute = pointerMinute(event.currentTarget, event.clientY);
      setSlot(previous=>previous?.day===day&&previous.minute===minute&&previous.kind==='pointer'?previous:{day,minute,kind:'pointer'});
      setHoveredHour(showEnergy && energy?.localDay === day
        ? energy.hourlyCurve.find(point => Math.floor(minuteOfDay(point.hourStartAt, timezone) / 60) === Math.floor(minute / 60)) ?? null
        : null);
    }
  }

  function handleCreatePointerUp(event: ReactPointerEvent<HTMLButtonElement>, day: string) {
    const pointerId = event.pointerId ?? 1;
    const active = dragCreateRef.current;
    if (!active || active.pointerId !== pointerId || active.day !== day) return;
    dragCreateRef.current = null;
    setDragCreate(null);
    if (active.moved) {
      suppressDragClick();
      const startM = Math.min(active.anchorMinute, active.currentMinute);
      const endM = Math.min(endHour * 60, Math.max(startM + 15, Math.max(active.anchorMinute, active.currentMinute)));
      onCreate(day, minuteLabel(startM), minuteLabel(endM));
    }
  }

  // Drag-to-Move & Resize Pointer Handlers
  function handleEventPointerDown(
    event: ReactPointerEvent<HTMLElement>,
    item: Item,
    day: string,
    startMinute: number,
    endMinute: number,
    kind: "move" | "resize",
  ) {
    if (rescuePreview || !onMoveOrResize || item.meetingProposalId || (event.button !== undefined && event.button !== 0)) return;
    if (dragMoveRef.current || event.isPrimary === false) return;
    event.stopPropagation();
    setDragError(undefined);
    const pointerId = event.pointerId ?? 1;
    const clientX = Number.isFinite(event.clientX) ? event.clientX : 0;
    const clientY = Number.isFinite(event.clientY) ? event.clientY : 0;
    const col = dayColumnRefs.current.get(day);
    const pointerMin = col ? minuteFromClientY(col, clientY, 15) : startMinute;
    try {
      (event.currentTarget as HTMLElement).setPointerCapture?.(pointerId);
    } catch {
      // Ignore synthetic capture failures
    }
    const next: DragMoveState = {
      pointerId,
      kind,
      item,
      originDay: day,
      originStartMinute: startMinute,
      originEndMinute: endMinute,
      durationMinutes: endMinute - startMinute,
      pointerOffsetMinute: Math.max(0, pointerMin - startMinute),
      startX: clientX,
      startY: clientY,
      targetDay: day,
      targetStartMinute: startMinute,
      targetEndMinute: endMinute,
      moved: false,
    };
    dragMoveRef.current = next;
    setDragMove(next);
  }

  function previewDrag(next: DragMoveState) {
    try {
      next.interval = dragInterval(next.item, next.originDay, next.targetDay,
        next.kind === "move" ? next.targetStartMinute : next.targetEndMinute, timezone, next.kind);
      next.error = undefined;
    } catch (error) {
      next.interval = undefined;
      next.error = error instanceof Error ? error.message : "未能调整时间，请在日程详情中重试。";
    }
    dragMoveRef.current = next;
    setDragMove(next);
  }

  function handleEventPointerMove(event: ReactPointerEvent<HTMLElement>) {
    const pointerId = event.pointerId ?? 1;
    const active = dragMoveRef.current;
    if (!active || active.pointerId !== pointerId) return;
    const clientX = Number.isFinite(event.clientX) ? event.clientX : active.startX;
    const clientY = Number.isFinite(event.clientY) ? event.clientY : active.startY;
    const dist = Math.hypot(clientX - active.startX, clientY - active.startY);
    const moved = active.moved || dist >= 6;
    if (!moved) return;

    const targetDay = active.kind === "move" ? dayFromClientX(clientX, active.originDay) : active.originDay;
    const col = dayColumnRefs.current.get(targetDay) ?? bodyRef.current;
    if (!col) return;

    if (active.kind === "move") {
      const pointerMin = minuteFromClientY(col, clientY, 15);
      const nextStart = Math.max(
        startHour * 60,
        Math.min(endHour * 60 - active.durationMinutes, pointerMin - active.pointerOffsetMinute),
      );
      const snappedStart = Math.round(nextStart / 15) * 15;
      const updated: DragMoveState = {
        ...active,
        moved: true,
        targetDay,
        targetStartMinute: snappedStart,
        targetEndMinute: snappedStart + active.durationMinutes,
      };
      previewDrag(updated);
    } else {
      const pointerMin = minuteFromClientY(col, clientY, 15);
      const nextEnd = Math.max(active.originStartMinute + 15, Math.min(endHour * 60, pointerMin));
      const updated: DragMoveState = {
        ...active,
        moved: true,
        targetEndMinute: nextEnd,
      };
      previewDrag(updated);
    }
  }

  function cancelDrag(event: ReactPointerEvent<HTMLElement>) {
    if (dragMoveRef.current?.pointerId !== event.pointerId) return;
    dragMoveRef.current = null;
    setDragMove(null);
  }

  function handleEventPointerUp(event: ReactPointerEvent<HTMLElement>) {
    const pointerId = event.pointerId ?? 1;
    const active = dragMoveRef.current;
    if (!active || active.pointerId !== pointerId) return;
    dragMoveRef.current = null;
    setDragMove(null);
    if (!active.moved) return;

    suppressDragClick();
    const changed =
      active.targetDay !== active.originDay ||
      active.targetStartMinute !== active.originStartMinute ||
      active.targetEndMinute !== active.originEndMinute;
    if (!changed) return;
    if (active.error) setDragError(active.error);
    else if (active.interval) onMoveOrResize?.(active.item, active.interval.startAt, active.interval.endAt);
  }

  // Group Rescue diffItems by day for Visual Ghost-Timeline
  const diffByDay = new Map<string, { ghosts: RescueDiff[]; targets: RescueDiff[] }>();
  if (rescuePreview) {
    for (const day of days) diffByDay.set(day, { ghosts: [], targets: [] });
    for (const diff of rescuePreview.diffItems) {
      if (diff.beforeStartAt && diff.beforeEndAt && (diff.op === "move" || diff.op === "defer")) {
        const bDay = localDate(diff.beforeStartAt, timezone);
        diffByDay.get(bDay)?.ghosts.push(diff);
      }
      const aDay = localDate(diff.afterStartAt, timezone);
      if (diff.op !== "unchanged") {
        diffByDay.get(aDay)?.targets.push(diff);
      }
    }
  }

  const movedOrDeferredIds = new Set(
    (rescuePreview?.diffItems ?? [])
      .filter(d => d.itemId && (d.op === "move" || d.op === "defer"))
      .map(d => d.itemId!),
  );

  return (
    <div className={`surface-card time-map ${rescuePreview ? "is-rescue-staging" : ""}`}>
      {dragError && <div className="inline-error" role="alert">{dragError}</div>}
      {upcoming && <button type="button" className="map-next-jump" onClick={locateNext}>
        <strong>下一项 {localTime(upcoming.item.startAt, timezone)}</strong>
        <span>{upcoming.item.title}</span>定位
      </button>}
      {expanded && <div className="week-expanded">
        <span>已并排显示，可拖动调整时间</span>
        <Button variant="outline" onClick={() => setExpandedWeek(undefined)}>合并重叠日程</Button>
      </div>}
      <Dialog open={!!chosenGroup} onOpenChange={open => { if (!open) setPicker(null); }}
        title={chosenGroup?.dense ? "时段内的日程" : "重叠日程"} description={chosenDay ? displayDay(chosenDay.day, { month:"long", day:"numeric", weekday:"short" }) + " · 选择一项查看详情" : ""}
        footer={onMoveOrResize && <Button variant="outline" onClick={() => { expandedTarget.current = picker; setExpandedWeek(weekKey); setPicker(null); }}>并排调整时间</Button>}>
        <div className="week-overlap-list">
          {chosenGroup?.entries.map(({item}, index) => {
            const startDate = localDate(item.startAt, timezone), endDate = localDate(item.endAt, timezone);
            const overnight = startDate !== endDate;
            const { location } = readScheduleNotes(item.notes);
            return <button type="button" key={item.id} onClick={() => { setPicker(null); onEdit(item); }}>
              <span className="overlap-order">{index + 1}</span>
              <span className="overlap-description"><strong>{item.title}</strong>
                <small>{overnight && startDate.slice(5) + " "}{localTime(item.startAt, timezone)} – {overnight && endDate.slice(5) + " "}{localTime(item.endAt, timezone)} · {item.durationMinutes} 分钟</small>
                {(location || item.meetingProposalId || item.status !== "planned") &&
                  <small>{[location, item.meetingProposalId && "团队会议", item.status === "completed" ? "已完成" : item.status === "in_progress" && "进行中"].filter(Boolean).join(" · ")}</small>}
              </span><ArrowRight size={16} aria-hidden="true"/>
            </button>;
          })}
        </div>
      </Dialog>
      <div className="time-map-viewport">
        {offscreen.aboveCount > 0 && (
          <button
            type="button"
            className="map-offscreen-pill is-top"
            onClick={() => scrollToOffset(offscreen.aboveTop)}
          >
            <ChevronDown size={14} className="rotate-180" aria-hidden="true" />
            上方还有 {offscreen.aboveCount} 项安排
          </button>
        )}
        <div className="time-map-scroll" ref={scroll} tabIndex={0} aria-label="日程时间地图" onScroll={updateOffscreen}>
          <div className="time-map-inner" data-ruler={options.timeRuler} data-view={days.length === 1 ? "day" : "week"} style={{ minWidth: days.length > 1 ? "var(--week-min, 780px)" : undefined }}>
            <div ref={datesRef} className="time-map-dates" style={{ gridTemplateColumns: columns }}>
            <div className="map-timezone">
              {options.timeRuler && (
                <>
                  GMT
                  {new Intl.DateTimeFormat("en", { timeZone: timezone, timeZoneName: "shortOffset" })
                    .formatToParts(now)
                    .find(part => part.type === "timeZoneName")
                    ?.value.replace("GMT", "")}
                </>
              )}
            </div>
            {days.map(day => (
              <button
                type="button"
                key={day}
                className={`map-date ${day === today ? "today " : ""}${day === selectedDay ? "selected" : ""}`}
                aria-label={`选择 ${day}`}
                aria-pressed={day === selectedDay}
                aria-current={day === today ? "date" : undefined}
                onClick={() => onSelectDay?.(day)}
              >
                <span>{displayDay(day, { weekday: "short" })}</span>
                <strong>{Number(day.slice(-2))}</strong>
                <small>{events.find(value => value.day === day)?.events.length ?? 0} 项安排</small>
                {showEnergy && energy?.localDay === day && <span className="map-date-energy" title={`${energy.score} 分 · ${tierLabels[energy.tier] ?? "精力预测"}`}>精力 {energy.score}</span>}
              </button>
            ))}
          </div>

          <div
            ref={bodyRef}
            className="time-map-body"
            data-hour-height={hourHeight}
            style={{ gridTemplateColumns: columns, height: (endHour - startHour) * hourHeight }}
          >
            {options.timeRuler ? (
              <div className="map-hours">
                {Array.from({ length: endHour - startHour }, (_, index) => {
                  const hour = startHour + index;
                  return (
                    <span key={hour} style={{ top: index * hourHeight }}>
                      {minuteLabel(hour * 60)}
                    </span>
                  );
                })}
                {hoveredHour && (
                  <div
                    className="map-energy-tooltip"
                    data-pointer-time-hint={pointerHint?true:undefined}
                    style={{
                      top: Math.max(
                        6,
                        (Number(localTime(hoveredHour.hourStartAt, timezone).slice(0, 2)) - startHour) * hourHeight,
                      ),
                    }}
                  >
                    <strong>{pointerHint?minuteLabel(pointerHint.minute):localTime(hoveredHour.hourStartAt, timezone)}</strong>
                    <span>
                      {hoveredHour.score} 分 · {tierLabels[hoveredHour.tier]}
                    </span>
                  </div>
                )}
                {pointerHint&&!hoveredHour&&<time data-pointer-time-hint className="map-pointer-time" aria-hidden="true" style={{top:pointerHintTop}}>{minuteLabel(pointerHint.minute)}</time>}
              </div>
            ) : (
              <div aria-hidden="true" />
            )}

            {events.map(({ day, events: dayEvents, groups }) => {
              const hidden = new Set(grouped ? groups.flatMap(group => group.entries) : []);
              const preview = dragMove?.interval && projectDayInterval(dragMove.interval, day, timezone);
              const dayDiffs = diffByDay.get(day);
              return (
                <div
                  className="map-day"
                  data-day={day}
                  data-selected={day === selectedDay}
                  key={day}
                  ref={node => {
                    if (node) dayColumnRefs.current.set(day, node);
                    else dayColumnRefs.current.delete(day);
                  }}
                  style={{ backgroundSize: `100% ${hourHeight}px` }}
                >
                  <AssistantGhostLayer day={day} timezone={timezone} startHour={startHour} endHour={endHour} hourHeight={hourHeight} />
                  {showEnergy && energy?.localDay === day && (
                    <>
                      <div className="map-energy-wash" aria-hidden="true">
                        {energy.hourlyCurve
                          .filter(point => {
                            const hour = Number(localTime(point.hourStartAt, timezone).slice(0, 2));
                            return hour >= startHour && hour < endHour;
                          })
                          .map(point => (
                            <i
                              key={point.hourStartAt}
                              className={`energy-wash-${point.tier}`}
                              style={{
                                top: (Number(localTime(point.hourStartAt, timezone).slice(0, 2)) - startHour) * hourHeight,
                                height: hourHeight,
                              }}
                            />
                          ))}
                      </div>
                    </>
                  )}

                  {options.buffersAndReminders &&
                    energy?.localDay === day &&
                    energy.focusShields.map((window, index) => {
                      const start =
                        localDate(window.startAt, timezone) === day
                          ? Math.max(
                              startHour * 60,
                              Number(localTime(window.startAt, timezone).slice(0, 2)) * 60 +
                                Number(localTime(window.startAt, timezone).slice(3)),
                            )
                          : startHour * 60;
                      const end =
                        localDate(window.endAt, timezone) === day
                          ? Math.min(
                              endHour * 60,
                              Number(localTime(window.endAt, timezone).slice(0, 2)) * 60 +
                                Number(localTime(window.endAt, timezone).slice(3)),
                            )
                          : endHour * 60;
                      return end > start ? (
                        <div
                          key={index}
                          className="map-focus-window"
                          title={`深度保护窗口 ${localTime(window.startAt, timezone)}–${localTime(window.endAt, timezone)} · 均值 ${window.avgScore} 分`}
                          aria-label={`深度保护窗口 ${localTime(window.startAt, timezone)}至${localTime(window.endAt, timezone)}`}
                          style={{
                            top: (start / 60 - startHour) * hourHeight,
                            height: ((end - start) / 60) * hourHeight,
                          }}
                        >
                          <span>
                            <ShieldCheck size={11} aria-hidden="true" />
                            专注保护窗 · 均值 {window.avgScore}
                          </span>
                        </div>
                      ) : null;
                    })}

                  <button
                    type="button"
                    className="map-day-create"
                    ref={button => {
                      if (button) dayButtons.current.set(day, button);
                      else dayButtons.current.delete(day);
                    }}
                    aria-describedby={help}
                    aria-label={`${day} 新增日程`}
                    aria-description={`已选 ${minuteLabel(slot?.day === day ? slot.minute : initialMinute)}`}
                    onKeyDown={event => moveSlot(event, day)}
                    onFocus={event => {
                      if(!event.currentTarget.matches(':focus-visible'))return;
                      setSlot(previous =>
                        previous?.day === day
                          ? previous
                          : { day, minute: initialMinute, kind: "keyboard" },
                      );
                    }}
                    onBlur={()=>{setSlot(previous=>previous?.day===day?null:previous);setHoveredHour(null);}}
                    onPointerDown={event => handleCreatePointerDown(event, day)}
                    onPointerMove={event => handleCreatePointerMove(event, day)}
                    onPointerUp={event => handleCreatePointerUp(event, day)}
                    onPointerCancel={() => { dragCreateRef.current = null; setDragCreate(null);setSlot(previous=>previous?.day===day?null:previous);setHoveredHour(null); }}
                    onPointerLeave={() => { setSlot(previous => (previous?.kind === "pointer"&&previous.day===day ? null : previous)); setHoveredHour(null); }}
                    onClick={event => {
                      if (suppressNextClick.current) {
                        suppressNextClick.current = false;
                        return;
                      }
                      onCreate(
                        day,
                        minuteLabel(
                          event.detail === 0
                            ? slot?.day === day
                              ? slot.minute
                              : initialMinute
                            : pointerMinute(event.currentTarget, event.clientY),
                        ),
                      );
                    }}
                  />

                  {!options.timeRuler&&pointerHint?.day===day&&<time data-pointer-time-hint className="map-pointer-time is-in-grid" aria-hidden="true" style={{top:pointerHintTop}}>{minuteLabel(pointerHint.minute)}</time>}

                  {dragCreate && dragCreate.moved && dragCreate.day === day && (
                    <div
                      className="map-drag-create-preview"
                      aria-hidden="true"
                      style={{
                        top: (Math.min(dragCreate.anchorMinute, dragCreate.currentMinute) / 60 - startHour) * hourHeight,
                        height: Math.max(
                          20,
                          (Math.abs(dragCreate.currentMinute - dragCreate.anchorMinute) / 60) * hourHeight,
                        ),
                      }}
                    >
                      <span>
                        + {minuteLabel(Math.min(dragCreate.anchorMinute, dragCreate.currentMinute))}–
                        {minuteLabel(
                          Math.max(
                            Math.min(dragCreate.anchorMinute, dragCreate.currentMinute) + 15,
                            Math.max(dragCreate.anchorMinute, dragCreate.currentMinute),
                          ),
                        )}
                      </span>
                    </div>
                  )}

                  {!dragCreate?.moved && slot?.kind==='keyboard' && slot.day === day && slot.minute >= startHour * 60 && slot.minute < endHour * 60 && (
                    <div
                      data-slot-preview
                      className="map-slot-preview"
                      aria-hidden="true"
                      style={{
                        top: (slot.minute / 60 - startHour) * hourHeight,
                        height: Math.max(20, hourHeight / 4),
                      }}
                    >
                      + {minuteLabel(slot.minute)}
                    </div>
                  )}

                  {grouped && groups.map(({start, end, entries, dense}) => {
                    const first = entries[0].item;
                    const highlighted = entries.find(event => event.item.id === highlightedItemId)?.item;
                    const height = Math.max(44, (end - start) * hourHeight / 60 - 3);
                    return <button type="button" key={"group:" + first.id}
                      className={"week-overlap" + (highlighted ? " assistant-item-highlight" : "")}
                      aria-haspopup="dialog" aria-label={`${day} ${minuteLabel(start)} 至 ${minuteLabel(end)}，${entries.length} 项${dense ? "时段安排" : "重叠日程"}`}
                      style={{ top: (start / 60 - startHour) * hourHeight, height }}
                      onClick={() => setPicker({ day, id:first.id })}>
                      <strong>{entries.length} 项{dense ? "安排" : "重叠"} <ChevronDown size={14} aria-hidden="true"/></strong>
                      <span>{minuteLabel(start)}–{minuteLabel(end)}</span>
                      {height >= 66 && <span>{(highlighted ?? first).title}</span>}
                    </button>;
                  })}
                  {dayEvents.map(event => {
                    if (hidden.has(event)) return null;
                    const isDraggedOut = dragMove?.moved && dragMove.item.id === event.item.id;
                    const isRescueReplaced = movedOrDeferredIds.has(event.item.id);
                    const notes=readScheduleNotes(event.item.notes).notes;
                    return (
                      <div
                        key={event.item.id}
                        className={`map-event-wrap ${isDraggedOut ? "is-dragging-source" : ""} ${
                          isRescueReplaced ? "is-rescue-hidden" : ""
                        }`}
                        style={{
                          top: (event.startMinute / 60 - startHour) * hourHeight,
                          height: Math.max(27, ((event.endMinute - event.startMinute) / 60) * hourHeight - 3),
                          left: `calc(${(event.column / event.columns) * 100}% + 7px)`,
                          width: `calc(${100 / event.columns}% - 12px)`,
                        }}
                      >
                        <button
                          type="button"
                          data-item-id={event.item.id}
                          data-attribute={event.item.presentation?.attributeTag}
                          title={`${event.item.title} (${localTime(event.item.startAt, timezone)}–${localTime(event.item.endAt, timezone)})${event.item.notes ? `\n${event.item.notes}` : ""}${event.item.meetingProposalId ? "\n团队会议请在团队页调整" : ""}`}
                          className={`map-event event-${event.item.category} ${
                            options.completionStatus && event.item.status === "completed" ? "is-complete" : ""
                          } ${!event.item.meetingProposalId && onMoveOrResize && !rescuePreview ? "is-draggable" : ""} ${highlightedItemId === event.item.id ? "assistant-item-highlight" : ""}`}
                          style={scheduleStyle(event.item)}
                          onPointerDown={e =>
                            handleEventPointerDown(
                              e,
                              event.item,
                              day,
                              event.startMinute,
                              event.endMinute,
                              "move",
                            )
                          }
                          onPointerMove={handleEventPointerMove}
                          onPointerUp={handleEventPointerUp}
                          onPointerCancel={cancelDrag}
                          onLostPointerCapture={cancelDrag}
                          onKeyDown={keyEvent => {
                            if (rescuePreview || (keyEvent.key !== "Delete" && keyEvent.key !== "Backspace")) return;
                            keyEvent.preventDefault();
                            keyEvent.stopPropagation();
                            onRequestDelete?.(event.item);
                          }}
                          onClick={() => {
                            if (suppressNextClick.current) {
                              suppressNextClick.current = false;
                              return;
                            }
                            onEdit(event.item);
                          }}
                          aria-label={`${event.item.title} ${localTime(event.item.startAt, timezone)}至${localTime(event.item.endAt, timezone)}`}
                        >
                          <span className="event-heading">
                            <span className="event-title">
                              {event.item.flexibility === "hard_locked" ? (
                                <LockKeyhole size={10} />
                              ) : event.item.flexibility === "focus_shield" ? (
                                <ShieldCheck size={10} />
                              ) : null}
                              <span className="event-title-text">{event.item.title}</span>
                            </span>
                            <span className="event-time">
                              {localTime(event.item.startAt, timezone)}–{localTime(event.item.endAt, timezone)}
                            </span>
                          </span>
                          <ScheduleLocation item={event.item}/>
                          <ScheduleMeta item={event.item} options={options} />
                          {notes && <span className="event-detail">{notes}</span>}
                        </button>
                        {!event.item.meetingProposalId && onMoveOrResize && !rescuePreview && (event.endMinute < 1440 || localTime(event.item.endAt, timezone) === "00:00") && (
                          <div
                            role="presentation"
                            data-resize-handle
                            className="map-event-resize-handle"
                            title="拖拽底边调整时长"
                            onPointerDown={e =>
                              handleEventPointerDown(
                                e,
                                event.item,
                                day,
                                event.startMinute,
                                event.endMinute,
                                "resize",
                              )
                            }
                            onPointerMove={handleEventPointerMove}
                            onPointerUp={handleEventPointerUp}
                            onPointerCancel={cancelDrag}
                            onLostPointerCapture={cancelDrag}
                          />
                        )}
                      </div>
                    );
                  })}

                  {dragMove?.moved && preview && (
                    <div
                      className="map-drag-move-preview"
                      aria-hidden="true"
                      style={{
                        top: (preview.startMinute / 60 - startHour) * hourHeight,
                        height: Math.max(
                          24,
                          ((preview.endMinute - preview.startMinute) / 60) * hourHeight - 3,
                        ),
                      }}
                    >
                      <strong>{dragMove.item.title}</strong>
                      <span>
                        {minuteLabel(preview.startMinute)}–{minuteLabel(preview.endMinute)}
                      </span>
                    </div>
                  )}

                  {/* Ghost-Timeline Rescue Layer */}
                  {dayDiffs?.ghosts.map((diff, idx) => {
                    const bStart = minuteOfDay(diff.beforeStartAt!, timezone);
                    const bEnd = Math.max(bStart + 15, minuteOfDay(diff.beforeEndAt!, timezone));
                    return (
                      <div
                        key={`ghost-${diff.itemId ?? diff.title}-${idx}`}
                        className="map-rescue-ghost"
                        style={{
                          top: (bStart / 60 - startHour) * hourHeight,
                          height: Math.max(26, ((bEnd - bStart) / 60) * hourHeight - 3),
                        }}
                      >
                        <span className="rescue-pill-tag">原时段</span>
                        <strong>{diff.title}</strong>
                        <small>
                          {localTime(diff.beforeStartAt!, timezone)}–{localTime(diff.beforeEndAt!, timezone)}
                        </small>
                      </div>
                    );
                  })}

                  {dayDiffs?.targets.map((diff, idx) => {
                    const aStart = minuteOfDay(diff.afterStartAt, timezone);
                    const aEnd = Math.max(aStart + 15, minuteOfDay(diff.afterEndAt, timezone));
                    return (
                      <div
                        key={`target-${diff.itemId ?? diff.title}-${idx}`}
                        className={`map-rescue-target op-${diff.op}`}
                        style={{
                          top: (aStart / 60 - startHour) * hourHeight,
                          height: Math.max(30, ((aEnd - aStart) / 60) * hourHeight - 3),
                        }}
                      >
                        <span className="rescue-pill-tag">
                          {diff.op === "create" ? "新增" : diff.op === "defer" ? "顺延" : "调整后"}
                        </span>
                        <strong>{diff.title}</strong>
                        <small>
                          {diff.beforeStartAt && (
                            <>
                              {localTime(diff.beforeStartAt, timezone)} <ArrowRight size={10} className="inline" />{" "}
                            </>
                          )}
                          {localTime(diff.afterStartAt, timezone)}–{localTime(diff.afterEndAt, timezone)}
                        </small>
                        <em>{diff.reasonLabel}</em>
                      </div>
                    );
                  })}

                  {day === today && options.nowLine && (
                    <div
                      className="map-now-line"
                      style={{ top: (nowMinutes / 60 - startHour) * hourHeight }}
                      aria-label={`当前时间 ${minuteLabel(nowMinutes)}`}
                    >
                      <span>现在 {minuteLabel(nowMinutes)}</span>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </div>
        </div>
        {offscreen.belowCount > 0 && (
          <button
            type="button"
            className="map-offscreen-pill is-bottom"
            onClick={() => scrollToOffset(offscreen.belowTop)}
          >
            <ChevronDown size={14} aria-hidden="true" />
            下方还有 {offscreen.belowCount} 项安排
          </button>
        )}
      </div>

      <p id={help} className="sr-only">
        上下方向键选择 15 分钟时间点，左右方向键切换日期，Home 和 End 到达首尾，按回车打开新增日程；桌面端可拖拽新建、移动或调整日程时长；聚焦日程按 Delete 可发起删除确认。
      </p>

      <footer className="map-legend">
        {options.attributeTags && <AttributeLegend items={items} />}
        <span>
          <i className="event-deep_work" />
          深度工作
        </span>
        <span>
          <i className="event-meeting" />
          协同会议
        </span>
        <span>
          <i className="event-recovery" />
          恢复缓冲
        </span>
        <span>
          <LockKeyhole size={11} />
          固定安排
        </span>
        <span className="ml-auto">{timezone}</span>
      </footer>
    </div>
  );
}
