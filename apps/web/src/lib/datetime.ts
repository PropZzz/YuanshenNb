let lastFormatter: { zone: string; format: Intl.DateTimeFormat } | undefined;
const dateParts = (value: string | number | Date, timeZone: string) => {
  if (lastFormatter?.zone !== timeZone) lastFormatter = { zone: timeZone, format: new Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }) };
  const parts = lastFormatter.format.formatToParts(new Date(value));
  return Object.fromEntries(parts.map(part => [part.type, part.value]));
};
export function localDate(value: string | number | Date = new Date(), timeZone = "Asia/Shanghai"): string {
  const p = dateParts(value, timeZone);
  return `${p.year}-${p.month}-${p.day}`;
}
export function localTime(value: string | number | Date, timeZone = "Asia/Shanghai"): string {
  const p = dateParts(value, timeZone);
  return `${p.hour}:${p.minute}`;
}
export function localDateTimeToISO(value: string, timeZone: string): string {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value)) throw new Error("请选择完整的日期与时间");
  const [year, month, day, hour, minute] = value.split(/[-T:]/).map(Number);
  const wall = Date.UTC(year, month - 1, day, hour, minute);
  let candidate = wall;
  for (let i = 0; i < 4; i++) {
    const p = dateParts(candidate, timeZone);
    const projected = Date.UTC(Number(p.year), Number(p.month) - 1, Number(p.day), Number(p.hour), Number(p.minute));
    if (projected === wall) break;
    candidate += wall - projected;
  }
  if (`${localDate(candidate, timeZone)}T${localTime(candidate, timeZone)}` !== value) throw new Error("所选本地时间不存在，请避开夏令时切换时段");
  return new Date(candidate).toISOString();
}
export function localInput(value: string, timeZone: string): string { return `${localDate(value, timeZone)}T${localTime(value, timeZone)}`; }
export function isValidDay(value: string | null | undefined): value is string {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value) || Number(value.slice(0,4)) < 1) return false;
  const date = new Date(value + 'T12:00:00Z');
  return !Number.isNaN(date.getTime()) && date.toISOString().slice(0,10) === value;
}
export function shiftDay(day: string, offset: number): string {
  const date = new Date(`${day}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate() + offset);
  return date.toISOString().slice(0, 10);
}
export function shiftMonth(day: string, offset: number): string {
  const [year, month, date] = day.split("-").map(Number);
  const next = new Date(Date.UTC(year, month - 1 + offset, 1, 12));
  const lastDay = new Date(Date.UTC(next.getUTCFullYear(), next.getUTCMonth() + 1, 0, 12)).getUTCDate();
  next.setUTCDate(Math.min(date, lastDay));
  return next.toISOString().slice(0, 10);
}
export function weekDays(day: string): string[] {
  const weekday = new Date(`${day}T12:00:00Z`).getUTCDay();
  return Array.from({ length: 7 }, (_, i) => shiftDay(day, i - ((weekday + 6) % 7)));
}
export function monthDays(day: string): string[] {
  const firstOfMonth = `${day.slice(0, 7)}-01`;
  const weekday = new Date(`${firstOfMonth}T12:00:00Z`).getUTCDay();
  const gridStart = shiftDay(firstOfMonth, -((weekday + 6) % 7));
  return Array.from({ length: 42 }, (_, i) => shiftDay(gridStart, i));
}
export function isoWeekNumber(day: string): number {
  const date = new Date(`${day}T12:00:00Z`);
  const thursday = new Date(date);
  thursday.setUTCDate(date.getUTCDate() + 3 - ((date.getUTCDay() + 6) % 7));
  const yearStart = new Date(Date.UTC(thursday.getUTCFullYear(), 0, 4, 12));
  return Math.round((thursday.getTime() - yearStart.getTime()) / 604_800_000) + 1;
}
// Range boundaries may move through a midnight gap. Explicit form times
// still use localDateTimeToISO and reject nonexistent clock readings.
function dayStart(day: string, timeZone: string) {
  if (!isValidDay(day)) throw new Error("请选择有效日期");
  try {
    const midnight = localDateTimeToISO(`${day}T00:00`, timeZone);
    if (localDate(Date.parse(midnight) - 1, timeZone) !== day) return midnight;
  } catch (error) {
    if (error instanceof RangeError || Number(day.slice(0,4)) < 100) throw error;
  }
  const wall = Date.parse(day + "T00:00:00Z");
  let lo = wall - 36 * 3600000, hi = wall + 36 * 3600000;
  while (hi - lo > 1) {
    const mid = lo + Math.floor((hi - lo) / 2);
    if (localDate(mid, timeZone) < day) lo = mid;
    else hi = mid;
  }
  return new Date(hi).toISOString();
}

export function dayRange(day: string, timeZone: string, count = 1) {
  return { from: dayStart(day, timeZone), to: dayStart(shiftDay(day, count), timeZone) };
}
export function displayDay(day: string, options: Intl.DateTimeFormatOptions = { month: "long", day: "numeric", weekday: "long" }): string {
  return new Intl.DateTimeFormat("zh-CN", { ...options, timeZone: "UTC" }).format(new Date(`${day}T12:00:00Z`));
}
export function minuteLabel(minute: number): string { return `${String(Math.floor(minute / 60)).padStart(2, "0")}:${String(minute % 60).padStart(2, "0")}`; }

