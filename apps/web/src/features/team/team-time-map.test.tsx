import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { TeamTimeMap } from "./team-time-map";

const DAY = "2026-06-15";
const TZ = "Asia/Shanghai";

function makeMembers(): ApiComponents["MemberAvailabilityView"][] {
  return [
    {
      userId: "u1",
      displayName: "林悦",
      timezone: TZ,
      privacyLevel: "busy_only",
      workStartMinute: 540,
      workEndMinute: 1080,
      slots: [
        { startAt: "2026-06-15T01:00:00.000Z", endAt: "2026-06-15T02:30:00.000Z", kind: "busy" },
      ],
    },
    {
      userId: "u2",
      displayName: "周然",
      timezone: TZ,
      privacyLevel: "busy_only",
      workStartMinute: 540,
      workEndMinute: 1080,
      slots: [
        { startAt: "2026-06-15T01:00:00.000Z", endAt: "2026-06-15T02:30:00.000Z", kind: "focus_shield" },
      ],
    },
    {
      userId: "u3",
      displayName: "陈默",
      timezone: TZ,
      privacyLevel: "busy_only",
      workStartMinute: 540,
      workEndMinute: 1080,
      slots: [
        { startAt: "2026-06-15T01:00:00.000Z", endAt: "2026-06-15T01:30:00.000Z", kind: "soft_busy" },
      ],
    },
  ];
}

describe("TeamTimeMap", () => {
  it("defaults to timeline view and switches to availability headcount view", async () => {
    const user = userEvent.setup();
    render(<TeamTimeMap members={makeMembers()} day={DAY} timezone={TZ} />);

    expect(screen.getByRole("button", { name: "时间轴" }).getAttribute("aria-pressed")).toBe("true");
    expect(screen.getByRole("table", { name: "成员共享日程时间轴" })).toBeTruthy();

    await user.click(screen.getByRole("button", { name: "空闲人数" }));

    expect(screen.getByRole("button", { name: "空闲人数" }).getAttribute("aria-pressed")).toBe("true");
    expect(screen.queryByRole("table", { name: "成员共享日程时间轴" })).toBeNull();
    expect(screen.getByRole("group", { name: "每半小时空闲人数" })).toBeTruthy();

    // Default visible range is 08:00-22:00 (28 half-hour slots)
    const bars = screen.getAllByRole("button", { name: /人无占用/ });
    expect(bars).toHaveLength(28);

    // 09:00-09:30 has busy + focus_shield + soft_busy => 0/3 free
    expect(screen.getByRole("button", { name: /09:00–09:30，0\/3 人无占用/ })).toBeTruthy();
    // 09:30-10:00 has busy + focus_shield,陈默 is free => 1/3 free
    expect(screen.getByRole("button", { name: /09:30–10:00，1\/3 人无占用/ })).toBeTruthy();
    // 10:30-11:00 has everyone free => 3/3 free
    expect(screen.getByRole("button", { name: /10:30–11:00，3\/3 人无占用/ })).toBeTruthy();
  });

  it("updates member breakdown when clicking a slot and calls onQuickPlan with exact start ISO", async () => {
    const user = userEvent.setup();
    const onQuickPlan = vi.fn();
    render(<TeamTimeMap members={makeMembers()} day={DAY} timezone={TZ} onQuickPlan={onQuickPlan} />);

    await user.click(screen.getByRole("button", { name: "空闲人数" }));
    await user.click(screen.getByRole("button", { name: /09:00–09:30，0\/3 人无占用/ }));

    const detail = screen.getByRole("region", { name: "选中时段成员状态详情" });
    expect(detail.textContent).toContain("09:00–09:30");
    expect(detail.textContent).toContain("全员占用");
    expect(detail.textContent).toContain("可协商安排（1）");
    expect(detail.textContent).toContain("深度专注保护（1）");
    expect(detail.textContent).toContain("忙碌（1）");
    expect(detail.textContent).not.toContain("无占用（");

    await user.click(screen.getByRole("button", { name: "从此时间安排会议" }));
    expect(onQuickPlan).toHaveBeenCalledTimes(1);
    expect(onQuickPlan).toHaveBeenCalledWith("2026-06-15T01:00:00.000Z");

    await user.click(screen.getByRole("button", { name: /10:30–11:00，3\/3 人无占用/ }));
    expect(detail.textContent).toContain("10:30–11:00");
    expect(detail.textContent).toContain("全员无占用");
    expect(detail.textContent).toContain("无占用（3）");

    await user.click(screen.getByRole("button", { name: "从此时间安排会议" }));
    expect(onQuickPlan).toHaveBeenLastCalledWith("2026-06-15T02:30:00.000Z");
  });

  it("supports toggling between working window and full 24h range", async () => {
    const user = userEvent.setup();
    render(<TeamTimeMap members={makeMembers()} day={DAY} timezone={TZ} />);

    await user.click(screen.getByRole("button", { name: "空闲人数" }));
    expect(screen.getAllByRole("button", { name: /人无占用/ })).toHaveLength(28);

    await user.click(screen.getByRole("button", { name: "全天 24 小时" }));
    expect(screen.getAllByRole("button", { name: /人无占用/ })).toHaveLength(48);
  });
});
