import { expect, it } from "vitest";
import { ApiError } from "@/api/errors";
import { assistantFailure, relativeSessionTime, shiftDraftTime } from "./experience";

it("keeps tomorrow at the same local time across daylight saving", () => {
  const shifted = shiftDraftTime({ startAt: "2026-03-28T08:00:00Z", endAt: "2026-03-28T09:00:00Z" }, "tomorrow", "Europe/Paris");
  expect(shifted).toEqual({ startAt: "2026-03-29T07:00:00.000Z", endAt: "2026-03-29T08:00:00.000Z" });
});
it("shifts a draft without computing conflicts on the client", () => {
  expect(shiftDraftTime({ startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:00:00Z" }, 30, "Asia/Shanghai")).toEqual({ startAt: "2026-12-07T01:30:00.000Z", endAt: "2026-12-07T02:30:00.000Z" });
});
it("uses the account timezone for session relative time", () => {
  const now = new Date("2026-12-06T08:00:00Z");
  expect(relativeSessionTime("2026-12-06T07:59:40Z", "Asia/Shanghai", now)).toBe("刚刚");
  expect(relativeSessionTime("2026-12-06T06:20:00Z", "Asia/Shanghai", now)).toBe("今天 14:20");
  expect(relativeSessionTime("2026-12-05T05:00:00Z", "Asia/Shanghai", now)).toBe("昨天");
  expect(relativeSessionTime(undefined, "Asia/Shanghai", now)).toBe("");
});
it("gives actionable model and network errors", () => {
  expect(assistantFailure(new ApiError({ type: "about:blank", title: "Unavailable", status: 502, detail: "gateway", code: "AI_UPSTREAM_FAILED" }))).toEqual({ message: "当前模型好像连不上或密钥失效了", action: "settings" });
  expect(assistantFailure(new TypeError("Failed to fetch"))).toEqual({ message: "刚才响应有点慢，没连上", action: "retry" });
  expect(assistantFailure(Object.assign(new Error("请求未完成"), { code: "AI_UPSTREAM_TIMEOUT" })).action).toBe("retry");
  expect(assistantFailure(Object.assign(new Error("请求未完成"), { code: "AI_UPSTREAM_FAILED" })).action).toBe("settings");
});
