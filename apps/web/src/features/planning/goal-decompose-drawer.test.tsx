import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { GoalDecomposeDrawer } from "./goal-decompose-drawer";

const goal: ApiComponents["GoalDTO"] = {
  id: "11111111-1111-1111-1111-111111111111",
  userId: "user-1",
  title: "掌握 Go 并发编程",
  description: "学习 Goroutine 与 Channel",
  deadline: "2026-12-30",
  priority: "P1",
  steps: [],
  createdAt: "2026-11-19T00:00:00Z",
  updatedAt: "2026-11-19T00:00:00Z",
};

const previewResponse: ApiComponents["GoalDecomposePreviewResponse"] = {
  goalId: goal.id,
  goalTitle: goal.title,
  source: "llm_hybrid",
  model: "gemini-2.5-flash",
  overview: "已拆解为 2 次渐进推进任务",
  scientificPrinciples: ["高低负荷交替", "间隔分布"],
  startDay: "2026-11-19",
  endDay: "2026-11-25",
  horizonDays: 7,
  steps: [{ title: "理解 Goroutine 调度" }, { title: "完成 Channel 练习" }],
  sessions: [
    {
      index: 0,
      phaseTitle: "核心攻坚",
      stepTitle: "理解 Goroutine 调度",
      title: "阅读 GMP 调度笔记",
      notes: "重点画图",
      durationMinutes: 45,
      cognitiveLoad: "high",
      category: "deep_work",
      attributeTag: "study",
      rationale: "安排在上午高峰窗",
      scheduled: true,
      startAt: "2026-11-19T01:00:00Z",
      endAt: "2026-11-19T01:45:00Z",
      localDay: "2026-11-19",
      energyScore: 88,
      energyTier: "peak",
      matchScore: 92,
      slotReasonCode: "GOAL_SLOT_PEAK",
      slotReasonLabel: "对齐精力高峰窗",
    },
  ],
  metrics: {
    avgEnergyMatchScore: 92,
    spacingScore: 90,
    loadBalanceScore: 95,
    scheduledCount: 1,
    totalSessions: 1,
    totalMinutes: 45,
    explanationTags: [{ code: "ENERGY_ALIGNED", tone: "positive", label: "高负荷已对齐高峰" }],
  },
};

const json = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });

const caches: QueryClient[] = [];
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-19T00:30:00Z"));
  useAuthStore.getState().setSession("access", {
    id: "user-1",
    displayName: "测试",
    email: "t@example.com",
    timezone: "Asia/Shanghai",
    themeMode: "light",
    createdAt: "2026-11-19T00:00:00Z",
    updatedAt: "2026-11-19T00:00:00Z",
  });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  caches.splice(0).forEach(c => c.clear());
  vi.unstubAllGlobals();
  useAuthStore.getState().clearSession();
});

it("previews weekly decomposition without checkboxes and commits cross-feature linkage automatically", async () => {
  const previewBodies: unknown[] = [];
  const commitBodies: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (req: Request) => {
    const body = await req.json();
    if (req.url.endsWith("/decompose/preview")) {
      previewBodies.push(body);
      return json(previewResponse);
    }
    if (req.url.endsWith("/decompose/commit")) {
      commitBodies.push(body);
      return json({
        goal: { ...goal, steps: [{ id: "s1", title: "理解 Goroutine 调度", completed: false }] },
        createdMicrotasks: [{ id: "m1" }],
        createdSchedules: [{ id: "c1" }],
      }, 201);
    }
    return json({});
  }));

  const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  caches.push(cache);
  render(
    <QueryClientProvider client={cache}>
      <MemoryRouter>
        <GoalDecomposeDrawer goal={goal} open onClose={() => {}} />
      </MemoryRouter>
    </QueryClientProvider>,
  );

  const user = userEvent.setup();
  expect(screen.queryAllByRole("checkbox")).toHaveLength(0);
  await user.click(screen.getByRole("button", { name: "生成智能拆解方案" }));
  expect(await screen.findByText("为你定制的推进计划")).toBeTruthy();
  expect(screen.getByDisplayValue("阅读 GMP 调度笔记")).toBeTruthy();
  expect(screen.queryAllByRole("checkbox")).toHaveLength(0);
  expect(previewBodies[0]).toMatchObject({ cadenceMode: "weekly_n", timesPerWeek: 3, sessionDurationMinutes: 45, useAi: true });

  await user.click(screen.getByRole("button", { name: "移除任务：阅读 GMP 调度笔记" }));
  expect(screen.getByText("现在都先拿掉啦，要不要恢复出来再看看？")).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "恢复全部任务" }));
  expect(screen.getByDisplayValue("阅读 GMP 调度笔记")).toBeTruthy();

  await user.click(screen.getByRole("button", { name: "确认应用方案" }));
  await waitFor(() => expect(commitBodies).toHaveLength(1));
  expect(commitBodies[0]).toMatchObject({
    syncGoalSteps: true,
    createMicrotasks: true,
    createSchedules: true,
  });
  expect(await screen.findByText("安排好啦，已经帮你同步过去")).toBeTruthy();
});

it("supports custom session duration and custom horizon days", async () => {
  const previewBodies: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (req: Request) => {
    if (req.url.endsWith("/decompose/preview")) {
      previewBodies.push(await req.json());
      return json(previewResponse);
    }
    return json({});
  }));

  const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  caches.push(cache);
  render(
    <QueryClientProvider client={cache}>
      <MemoryRouter>
        <GoalDecomposeDrawer goal={goal} open onClose={() => {}} />
      </MemoryRouter>
    </QueryClientProvider>,
  );

  const user = userEvent.setup();
  const customButtons = screen.getAllByRole("button", { name: "自定义" });
  await user.click(customButtons[0]);
  const durInput = screen.getByLabelText("自定义单次时长（分钟）");
  await user.clear(durInput);
  await user.type(durInput, "50");

  await user.click(customButtons[1]);
  const horizonInput = screen.getByLabelText("自定义排期天数");
  await user.clear(horizonInput);
  await user.type(horizonInput, "10");

  await user.click(screen.getByRole("button", { name: "生成智能拆解方案" }));
  await waitFor(() => expect(previewBodies).toHaveLength(1));
  expect(previewBodies[0]).toMatchObject({ sessionDurationMinutes: 50, horizonDays: 10 });
});
