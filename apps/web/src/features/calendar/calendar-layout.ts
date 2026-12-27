import { clockOptions, offsetAt } from "./clock-options";
import type { ApiComponents } from "@/api/client";
import { localDate, localTime, localDateTimeToISO, minuteLabel, shiftDay } from "@/lib/datetime";
export interface PositionedEvent { item: ApiComponents["ScheduleItemDTO"]; startMinute: number; endMinute: number; column: number; columns: number }
const minutes = (value: string, timeZone: string) => { const [h, m] = localTime(value, timeZone).split(":").map(Number); return h * 60 + m; };
export function projectDayInterval(interval: { startAt: string; endAt: string }, day: string, timeZone: string): { startMinute: number; endMinute: number } | undefined {
  if (!Number.isFinite(Date.parse(interval.startAt)) || !(Date.parse(interval.endAt) > Date.parse(interval.startAt))) return;
  const from = localDate(interval.startAt, timeZone), to = localDate(interval.endAt, timeZone);
  if (from > day || to < day) return;
  const startMinute = from < day ? 0 : minutes(interval.startAt, timeZone);
  const endMinute = to > day ? 1440 : minutes(interval.endAt, timeZone);
  if (endMinute > startMinute) return { startMinute, endMinute };
  // A repeated hour can have a positive elapsed duration but a non-increasing clock.
  if (from === day && to === day) {
    const elapsed = Math.ceil((Date.parse(interval.endAt) - Date.parse(interval.startAt)) / 60000);
    return { startMinute, endMinute: Math.min(1440, startMinute + elapsed) };
  }
}
// Rendering-only column packing: it never moves an event or computes a schedule.
export function layoutDayEvents(items: ApiComponents["ScheduleItemDTO"][], day: string, timeZone: string): PositionedEvent[] {
  const visible = items.flatMap(item => {
    const position = item.status !== "cancelled" ? projectDayInterval(item, day, timeZone) : undefined;
    return position ? [{ item, ...position, column: 0, columns: 1 }] : [];
  }).sort((a, b) => a.startMinute - b.startMinute || b.endMinute - a.endMinute || a.item.id.localeCompare(b.item.id));
  let group: PositionedEvent[] = [], ends: number[] = [], groupEnd = -1;
  const flush = () => { group.forEach(item => { item.columns = ends.length; }); group = []; ends = []; };
  for (const event of visible) {
    if (event.startMinute >= groupEnd) flush();
    let column = ends.findIndex(end => end <= event.startMinute);
    if (column < 0) column = ends.length;
    ends[column] = event.endMinute;
    event.column = column;
    group.push(event);
    groupEnd = Math.max(group.length === 1 ? -1 : groupEnd, event.endMinute);
  }
  flush();
  return visible;
}

// An overlap button needs 44px. If a nearby item would cover it, share the
// picker but label it as a list, not as a time conflict.
export function overlapGroups(events: PositionedEvent[], hourHeight: number) {
  const groups: { start: number; end: number; dense: boolean; entries: PositionedEvent[] }[] = [];
  for (const event of events) {
    const last = groups.at(-1);
    const overlaps = last && event.startMinute < last.end;
    const crowds = last && (event.startMinute - last.start) * hourHeight < 44 * 60;
    if (!last || (!overlaps && !crowds)) {
      groups.push({ start: event.startMinute, end: event.endMinute, dense: false, entries: [event] });
    } else {
      last.dense ||= !overlaps;
      last.end = Math.max(last.end, event.endMinute);
      last.entries.push(event);
    }
  }
  return groups.filter(group => group.entries.some(entry => entry.columns > 1));
}

export function dragInterval(item: Pick<PositionedEvent["item"], "startAt" | "endAt">,
  originDay: string, targetDay: string, minute: number, timezone: string, kind: "move" | "resize") {
  const wall = minute === 1440
    ? `${shiftDay(targetDay, 1)}T00:00` : `${targetDay}T${minuteLabel(minute)}`;
  const source = kind === "resize" ? item.endAt : item.startAt;
  const options = clockOptions(wall, timezone);
  const target = (options.length > 1 ? options.find(o => o.offset === offsetAt(source, timezone)) : options[0])
    ?.value ?? localDateTimeToISO(wall, timezone);
  if (kind === "resize") {
    if (Date.parse(target) <= Date.parse(item.startAt)) throw new Error("结束时间必须晚于开始时间，请在详情中核对时区。");
    return { startAt: item.startAt, endAt: target };
  }
  // A continuation starts at local midnight on the grid, not at the original start.
  const start = Date.parse(item.startAt);
  const anchor = localDate(start, timezone) === originDay ? start : Date.parse(localDateTimeToISO(originDay + "T00:00", timezone));
  const delta = Date.parse(target) - anchor;
  return { startAt: new Date(start + delta).toISOString(), endAt: new Date(Date.parse(item.endAt) + delta).toISOString() };
}
