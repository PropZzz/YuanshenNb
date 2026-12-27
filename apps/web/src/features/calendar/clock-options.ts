import { localInput } from "@/lib/datetime";

export function offsetAt(iso: string, zone: string) {
  return Date.parse(localInput(iso, zone) + ":00Z") / 60000 - Math.floor(Date.parse(iso) / 60000);
}

// A local minute may map to two instants. Sample offsets on both sides of
// the transition, then round-trip each candidate (including half-hour folds).
export function clockOptions(value: string, zone: string, preferred?: string) {
  const wall = Date.parse(value + ":00Z");
  if (!Number.isFinite(wall)) return [];
  const offsets = new Set([-1, 0, 1].map(day => offsetAt(new Date(wall + day * 86400000).toISOString(), zone)));
  return [...offsets].sort((a,b) => b - a).flatMap(offset => {
    const iso = new Date(wall - offset * 60000).toISOString();
    if (localInput(iso, zone) !== value) return [];
    // Do not truncate seconds or PostgreSQL microseconds when only text changed.
    const exact = preferred && localInput(preferred, zone) === value && offsetAt(preferred, zone) === offset;
    const pad = (n: number) => String(n).padStart(2, "0");
    const label = `UTC${offset < 0 ? "−" : "+"}${pad(Math.floor(Math.abs(offset)/60))}:${pad(Math.abs(offset)%60)}`;
    return [{value: exact ? preferred : iso, offset, label}];
  });
}

export function importTimeLabel(iso: string, zone: string) {
  const wall = localInput(iso, zone);
  const choices = clockOptions(wall, zone, iso);
  const suffix = choices.length > 1 ? " " + choices.find(c => c.value === iso)?.label : "";
  const seconds = new Date(iso).getUTCSeconds();
  return wall.replace("T", " ") + (seconds ? ":" + String(seconds).padStart(2, "0") : "") + suffix;
}
