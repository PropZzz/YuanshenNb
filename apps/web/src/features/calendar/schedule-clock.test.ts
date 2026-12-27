import { describe, expect, it } from "vitest";
import { clockOptions } from "./schedule-clock";

describe("编辑日程的本地时间解析", () => {
  it("同一钟点可选两个偏移，保留原始秒和微秒", () => {
    const original = "2026-11-01T01:15:45.123456-05:00";
    const options = clockOptions("2026-11-01T01:15", "America/New_York", original);
    expect(options.map(option => option.value)).toEqual(["2026-11-01T05:15:00.000Z",original]);
    expect(options.map(option => option.offset)).toEqual([-240,-300]);
  });
  it("半小时回拨也能区分，跳过的时间不可保存", () => {
    const options = clockOptions("2026-04-05T01:45","Australia/Lord_Howe");
    expect(options.map(option => option.offset)).toEqual([660,630]);
    expect(clockOptions("2026-03-08T02:30","America/New_York")).toEqual([]);
  });
  it("不在回拨时段时只显示唯一解释，原始 UTC 瞬间不变", () => {
    const stamp = "2026-11-01T06:15:00.123456Z";
    expect(clockOptions("2026-11-01T14:15","Asia/Shanghai",stamp)).toEqual([{value:stamp,offset:480,label:"UTC+08:00"}]);
  });
});
