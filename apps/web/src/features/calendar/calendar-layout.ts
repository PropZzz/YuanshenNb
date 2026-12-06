import type { ApiComponents } from "@/api/client";
import { localDate, localTime } from "@/lib/datetime";
export interface PositionedEvent { item: ApiComponents["ScheduleItemDTO"]; startMinute: number; endMinute: number; column: number; columns: number }
const minutes = (value: string, timeZone: string) => { const [h, m] = localTime(value, timeZone).split(":").map(Number); return h * 60 + m; };
export function projectDayInterval(interval: { startAt: string; endAt: string }, day: string, timeZone: string): { startMinute: number; endMinute: number } | undefined {
  if (!Number.isFinite(Date.parse(interval.startAt)) || !(Date.parse(interval.endAt) > Date.parse(interval.startAt))) return;
  const from = localDate(interval.startAt, timeZone), to = localDate(interval.endAt, timeZone);
  if (from > day || to < day) return;
  const startMinute = from < day ? 0 : minutes(interval.startAt, timeZone);
  const endMinute = to > day ? 1440 : minutes(interval.endAt, timeZone);
  if (endMinute > startMinute) return { startMinute, endMinute };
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

