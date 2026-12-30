import { afterEach, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { ApiComponents } from "@/api/client";
import { ScheduleEditor, nextStart } from "./schedule-editor";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function editor(props: Partial<Parameters<typeof ScheduleEditor>[0]> = {}) {
  const onClose = vi.fn();
  render(<QueryClientProvider client={new QueryClient()}><ScheduleEditor open day="2026-11-20" onClose={onClose} {...props}/></QueryClientProvider>);
  return { onClose, user: userEvent.setup() };
}

it("closes pristine and restored drafts without a confirmation", async () => {
  const { onClose, user } = editor({ initialTitle: "预填专注" });
  await user.type(screen.getByLabelText("日程标题"), "修改");
  await user.clear(screen.getByLabelText("日程标题")); await user.type(screen.getByLabelText("日程标题"), "预填专注");
  await user.click(screen.getByRole("button", { name: "取消" }));
  expect(onClose).toHaveBeenCalledTimes(1); expect(screen.queryByRole("dialog", { name: "放弃未保存的修改？" })).toBeNull();
});
it("protects dirty drafts on Escape, can continue editing, and discards only explicitly", async () => {
  const { onClose, user } = editor();
  await user.type(screen.getByLabelText("日程标题"), "尚未保存"); await user.keyboard("{Escape}");
  expect(screen.getByRole("dialog", { name: "放弃未保存的修改？" })).toBeTruthy(); expect(onClose).not.toHaveBeenCalled();
  await user.click(screen.getByRole("button", { name: "继续编辑" }));
  expect((screen.getByLabelText("日程标题") as HTMLTextAreaElement).value).toBe("尚未保存");
  await user.click(screen.getByRole("button", { name: "取消" }));
  await user.click(screen.getByRole("button", { name: "放弃修改" })); expect(onClose).toHaveBeenCalledTimes(1);
});
it("hands off a dirty draft to import without asking to discard it", async () => {
  const onImport = vi.fn(); const { onClose, user } = editor({ onImport });
  await user.type(screen.getByLabelText("日程标题"), "导入前的草稿");
  await user.click(screen.getByRole("button", { name: /导入课表或已有日程/ }));
  expect(onImport).toHaveBeenCalledTimes(1); expect(onClose).not.toHaveBeenCalled();
  expect(screen.queryByRole("dialog", { name: "放弃未保存的修改？" })).toBeNull();
});
it("marks the invalid field for native required and custom time-range validation", async () => {
  const { user } = editor();
  await user.click(screen.getByRole("button", { name: "保存日程" }));
  expect(screen.getByLabelText("日程标题").getAttribute("aria-invalid")).toBe("true");
  await user.type(screen.getByLabelText("日程标题"), "有效标题");
  expect(screen.getByLabelText("日程标题").getAttribute("aria-invalid")).not.toBe("true");
  fireEvent.change(screen.getByLabelText("结束时间", { exact: true }), { target: { value: "2026-11-20T08:00" } });
  fireEvent.submit((screen.getByRole("button", { name: "保存日程" }) as HTMLButtonElement).form!);
  expect(screen.getByLabelText("结束时间", { exact: true }).getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByLabelText("开始时间", { exact: true }).getAttribute("aria-invalid")).not.toBe("true");
  expect(document.querySelector("label label")).toBeNull();
});

it("makes each original attribute selectable without keeping disabled placeholder load buttons", () => {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ScheduleEditor open onClose={() => {}} day="2026-11-20" />
    </QueryClientProvider>,
  );
  for (const name of [
    "方案评审",
    "跨部门协同",
    "架构编码",
    "随笔调研",
    "日常规程",
    "上课学习",
    "作业自习",
    "考试复习",
    "工作会议",
    "项目推进",
    "运动休息",
  ]) {
    expect((screen.getByRole("button", { name }) as HTMLButtonElement).disabled).toBe(false);
  }
  expect(screen.queryByRole("button", { name: "未评估" })).toBeNull();
  expect(screen.queryByRole("button", { name: "每天" })).toBeNull();
});

it("warns gently when scheduling a high-load task in a low-energy window and offers 1-click peak adoption", async () => {
  const energy: ApiComponents["EnergyTodayResponse"] = {
    localDay: "2026-11-20",
    timezone: "Asia/Shanghai",
    computedAt: "2026-11-20T00:00:00Z",
    score: 68,
    tier: "steady",
    dataFreshness: "baseline_only",
    drivers: {
      sleepRecoveryScore: 30,
      autonomicDeltaScore: 0,
      circadianScore: 20,
      cognitiveLoadDrainScore: 0,
      recoveryBufferBonusScore: 0,
      summary: "上午精力高峰，下午偏低",
    },
    hourlyCurve: [
      { hourStartAt: "2026-11-20T01:00:00Z", score: 42, tier: "strained" },
      { hourStartAt: "2026-11-20T03:00:00Z", score: 88, tier: "peak" },
    ],
    focusShields: [
      {
        startAt: "2026-11-20T03:00:00Z",
        endAt: "2026-11-20T05:00:00Z",
        avgScore: 88,
        source: "preferred_window",
      },
    ],
    diagnostics: { baselineReadyDays: 0 },
  };
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ScheduleEditor open onClose={() => {}} day="2026-11-20" initialTime="09:00" energy={energy} />
    </QueryClientProvider>,
  );
  const user = userEvent.setup();
  await user.click(screen.getByRole("button", { name: "高认知负荷" }));
  expect(await screen.findByText(/精力低谷提醒/)).toBeTruthy();
  await user.click(screen.getByRole("button", { name: /采用建议时段/ }));
  expect((screen.getByLabelText("开始时间") as HTMLInputElement).value).toBe("2026-11-20T11:00");
});

it("saves a selected attribute and one mutually exclusive scheduling constraint", async () => {
  const bodies: unknown[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (request: Request) => {
      bodies.push(await request.json());
      return new Response(JSON.stringify({ item: { id: "saved" } }), {
        status: 201,
        headers: { "Content-Type": "application/json" },
      });
    }),
  );
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ScheduleEditor open onClose={() => {}} day="2026-11-20" />
    </QueryClientProvider>,
  );
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("日程标题"), "复习课程");
  await user.click(screen.getByRole("button", { name: "考试复习" }));
  await user.click(screen.getByRole("radio", { name: /时间固定/ }));
  expect((screen.getByRole("radio", { name: /允许调整时间/ }) as HTMLInputElement).checked).toBe(false);
  await user.click(screen.getByRole("radio", { name: /深度专注保护/ }));
  expect((screen.getByRole("radio", { name: /时间固定/ }) as HTMLInputElement).checked).toBe(false);
  await user.click(screen.getByRole("button", { name: "保存日程" }));
  await waitFor(() =>
    expect(bodies[0]).toMatchObject({
      presentation: { attributeTag: "exam" },
      category: "deep_work",
      flexibility: "focus_shield",
    }),
  );
});

it("explicitly clears a removed deadline when saving an existing schedule", async () => {
  const item: ApiComponents["ScheduleItemDTO"] = {
    id: "item",
    userId: "user",
    title: "截止期回归",
    notes: "",
    startAt: "2026-11-20T01:00:00Z",
    endAt: "2026-11-20T02:00:00Z",
    deadlineAt: "2026-11-20T10:00:00Z",
    category: "deep_work",
    cognitiveLoad: "high",
    flexibility: "flexible",
    status: "planned",
    durationMinutes: 60,
    reminderMinutes: 10,
    createdAt: "2026-11-19T00:00:00Z",
    updatedAt: "2026-11-19T00:00:00Z",
  };
  const bodies: unknown[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (request: Request) => {
      bodies.push(await request.json());
      return new Response(JSON.stringify({ item, baselineVersion: "v", baselineLocalDay: "2026-11-20" }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    }),
  );
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ScheduleEditor open onClose={() => {}} day="2026-11-20" item={item} />
    </QueryClientProvider>,
  );
  const user = userEvent.setup();
  await user.clear(screen.getByLabelText("截止时间（可选）"));
  await user.click(screen.getByRole("button", { name: "保存修改" }));
  await waitFor(() => expect(bodies[0]).toMatchObject({ clearDeadline: true }));
});

it("starts after a busy window, rounds up, and handles midnight", () => {
  const busy = [{ startAt: "2026-11-20T01:00:00Z", endAt: "2026-11-20T02:31:00Z" }] as ApiComponents["ScheduleItemDTO"][];
  expect(nextStart("2026-11-20", "Asia/Shanghai", 60, busy, Date.parse("2026-11-20T01:23Z"))).toBe("2026-11-20T10:45");
  expect(nextStart("2026-11-20", "Asia/Shanghai", 60, [], Date.parse("2026-11-20T15:56Z"))).toBe("2026-11-21T00:00");
});

it("moves a single category selection with arrow keys", async () => {
  const { user } = editor();
  const group = screen.getByRole("radiogroup", { name: "日程类型" });
  const radios = group.querySelectorAll("button");
  radios[0].focus();
  await user.keyboard("{ArrowRight}");
  expect(document.activeElement).toBe(radios[1]);
  expect(radios[1].getAttribute("aria-checked")).toBe("true");
  expect(group.querySelectorAll('[aria-checked="true"]').length).toBe(1);
});

it("同一轮连续提交只发一次，失败可重试，修改后重新分配创建键", async () => {
  const keys: (string|null)[]=[];
  vi.stubGlobal("fetch",vi.fn(async (request:Request)=>{
    keys.push(request.headers.get("Idempotency-Key"));
    return Response.json({type:"about:blank",title:"Failure",code:"SERVICE_UNAVAILABLE",detail:"暂未保存",status:503},{status:503});
  }));
  const {user}=editor();
  const title=screen.getByLabelText("日程标题");
  await user.type(title,"周五讨论");
  const save=screen.getByRole("button",{name:"保存日程"}) as HTMLButtonElement;
  fireEvent.submit(save.form!);
  fireEvent.submit(save.form!);
  await screen.findByText("暂未保存");
  expect(keys).toHaveLength(1);
  await user.click(save);
  await waitFor(()=>expect(keys).toHaveLength(2));
  expect(keys[0]).toBeTruthy();
  expect(keys[1]).toEqual(keys[0]);
  await user.type(title,"会");
  await user.click(save);
  await waitFor(()=>expect(keys).toHaveLength(3));
  expect(keys[2]).not.toEqual(keys[0]);
});
