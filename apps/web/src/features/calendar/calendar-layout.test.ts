import { describe, expect, it } from "vitest";
import type { ApiComponents } from "@/api/client";
import { dragInterval, layoutDayEvents } from "./calendar-layout";
import { localDate, localDateTimeToISO, localTime, shiftDay, weekDays } from "@/lib/datetime";

function item(id: string, startAt: string, endAt: string): ApiComponents["ScheduleItemDTO"] {
  return { id, userId: "u", title: id, notes: "", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", status: "planned", startAt, endAt, durationMinutes: (Date.parse(endAt) - Date.parse(startAt)) / 60000, reminderMinutes: 10, createdAt: startAt, updatedAt: startAt };
}

describe("calendar physical-time projection", () => {
  it("converts a local input to UTC and projects it back without persisting pixels", () => {
    const iso = localDateTimeToISO("2026-11-19T09:30", "Asia/Shanghai");
    expect(iso).toBe("2026-11-19T01:30:00.000Z");
    expect(localDate(iso, "Asia/Shanghai")).toBe("2026-11-19");
    expect(localTime(iso, "Asia/Shanghai")).toBe("09:30");
  });
  it("handles winter/summer timezone offsets and rejects a nonexistent DST time", () => {
    expect(localDateTimeToISO("2026-07-01T09:00", "America/New_York")).toBe("2026-07-01T13:00:00.000Z");
    expect(localDateTimeToISO("2026-11-19T09:00", "America/New_York")).toBe("2026-11-19T14:00:00.000Z");
    expect(() => localDateTimeToISO("2026-03-08T02:30", "America/New_York")).toThrow();
  });
  it("builds a Monday-based week across year and month boundaries", () => {
    expect(weekDays("2027-01-01")).toEqual(["2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03"]);
    expect(shiftDay("2026-12-31", 1)).toBe("2027-01-01");
  });
  it("packs intersecting events into readable columns and reuses a lane at an exact boundary", () => {
    const input = [item("a", "2026-11-19T01:00:00Z", "2026-11-19T02:00:00Z"), item("b", "2026-11-19T01:30:00Z", "2026-11-19T02:30:00Z"), item("c", "2026-11-19T02:00:00Z", "2026-11-19T03:00:00Z")];
    const packed = layoutDayEvents(input, "2026-11-19", "Asia/Shanghai");
    expect(packed.map(p => [p.item.id, p.startMinute, p.column, p.columns])).toEqual([["a", 540, 0, 2], ["b", 570, 1, 2], ["c", 600, 0, 2]]);
    expect(input[0].startAt).toBe("2026-11-19T01:00:00Z");
  });
  it("clips a cross-midnight event and omits cancelled and next-day events", () => {
    const cancelled = { ...item("cancelled", "2026-11-18T17:00:00Z", "2026-11-18T18:00:00Z"), status: "cancelled" as const };
    const result = layoutDayEvents([item("overnight", "2026-11-18T15:30:00Z", "2026-11-18T16:30:00Z"), cancelled, item("next", "2026-11-19T16:00:00Z", "2026-11-19T17:00:00Z")], "2026-11-19", "Asia/Shanghai");
    expect(result).toHaveLength(1);
    expect(result[0].startMinute).toBe(0);
    expect(result[0].endMinute).toBe(30);
  });
});

describe("拖动时间边界", () => {
  const zone = "America/New_York";
  it.each([["2026-03-08","2026-03-09T04:00:00.000Z"],["2026-11-01","2026-11-02T05:00:00.000Z"]])(
    "按本地次日零点结束，适用 23/25 小时日 %s", (day, endAt) => {
      const row = item("a", day+"T13:00:00Z", day+"T14:00:00Z");
      expect(dragInterval(row,day,day,1440,zone,"resize")).toEqual({startAt:row.startAt,endAt});
    });
  it("跨夏令时空档平移保持真实时长，落在不存在的本地时间则拒绝", () => {
    const row = item("a","2026-03-08T05:00:00Z","2026-03-08T06:00:00Z");
    const move = (m:number) => dragInterval(row,"2026-03-08","2026-03-08",m,zone,"move");
    expect(move(90)).toEqual({startAt:"2026-03-08T06:30:00.000Z",endAt:"2026-03-08T07:30:00.000Z"});
    expect(()=>move(150)).toThrow(/夏令时/);
  });
  it("回拨时同一钟点的正时长安排仍能打开", () => {
    const row = item("a","2026-11-01T05:30:00Z","2026-11-01T06:30:00Z");
    expect(layoutDayEvents([row],"2026-11-01",zone)).toMatchObject([{startMinute:90,endMinute:150}]);
  });
  it("拖动续段保持原时长，调整末端保持前一天的起点", () => {
    const row = item("night","2027-01-30T15:30:00Z","2027-01-30T16:30:00Z");
    const adjust = (kind:"move"|"resize") => dragInterval(row,"2027-01-31","2027-01-31",60,"Asia/Shanghai",kind);
    expect(adjust("move")).toEqual({startAt:"2027-01-30T16:30:00.000Z",endAt:"2027-01-30T17:30:00.000Z"});
    expect(adjust("resize")).toEqual({startAt:row.startAt,endAt:"2027-01-30T17:00:00.000Z"});
  });
});

it("拖动和调整结束时沿用回拨第二个钟点的原偏移", () => {
  const row = item("fold","2026-11-01T06:10:00Z","2026-11-01T06:40:00Z");
  const target = (minute:number,kind:"move"|"resize") =>
    dragInterval(row,"2026-11-01","2026-11-01",minute,"America/New_York",kind);
  expect(target(75,"move")).toEqual({startAt:"2026-11-01T06:15:00.000Z",endAt:"2026-11-01T06:45:00.000Z"});
  expect(target(105,"resize").endAt).toBe("2026-11-01T06:45:00.000Z");
});
