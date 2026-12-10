import { selectOption } from "@/test/select-option";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, expect, it, vi } from "vitest";
import { MeetingPlanner } from "./meeting-planner";

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
function mount() {
  render(<QueryClientProvider client={new QueryClient()}><MeetingPlanner workspaceId="team" members={[{ workspaceId: "team", userId: "member", displayName: "成员", timezone: "Asia/Shanghai", role: "member", privacyLevel: "busy_only", joinedAt: "2026-11-30T00:00:00Z" }]} initialRange={{ from: "2026-12-01T09:00", to: "2026-12-01T10:00" }} onClose={vi.fn()} onRecommended={vi.fn()} onConfirmed={vi.fn()}/></QueryClientProvider>);
  return userEvent.setup();
}
it("marks a required title invalid and clears its error after editing", async () => {
  const user = mount(); await user.click(screen.getByRole("button", { name: "计算黄金窗口" }));
  expect(screen.getByLabelText("会议主题").getAttribute("aria-invalid")).toBe("true");
  await user.type(screen.getByLabelText("会议主题"), "讨论");
  expect(screen.getByLabelText("会议主题").getAttribute("aria-invalid")).not.toBe("true");
});
it("identifies member selection and reversed search-time errors without sending a request", async () => {
  const user = mount(); await user.type(screen.getByLabelText("会议主题"), "讨论");
  await selectOption(user, screen.getByLabelText("成员的参会要求"), "excluded");
  await user.click(screen.getByRole("button", { name: "计算黄金窗口" }));
  expect(screen.getByLabelText("成员的参会要求").getAttribute("aria-invalid")).toBe("true");
  await selectOption(user, screen.getByLabelText("成员的参会要求"), "required");
  fireEvent.change(screen.getByLabelText("搜索结束时间"), { target: { value: "2026-12-01T08:00" } });
  await user.click(screen.getByRole("button", { name: "计算黄金窗口" }));
  expect(screen.getByLabelText("搜索结束时间").getAttribute("aria-invalid")).toBe("true");
});

it.each([
  ["会议时长", "30", { durationMinutes: 30, cognitiveLoad: "medium" }],
  ["会议认知负荷", "high", { durationMinutes: 60, cognitiveLoad: "high" }],
] as const)("invalidates old recommendations when %s changes and submits the new FormData", async (label, value, expected) => {
  const bodies: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    bodies.push(await request.json());
    return Response.json({ recommendations: [], blockingDiagnostics: [] });
  }));
  const user = mount(); await user.type(screen.getByLabelText("会议主题"), "讨论");
  await user.click(screen.getByRole("button", { name: "计算黄金窗口" }));
  await screen.findByText("为「讨论」找到 0 个窗口");
  await selectOption(user, screen.getByRole("combobox", { name: label }), value);
  expect(screen.queryByText("为「讨论」找到 0 个窗口")).toBeNull();
  await user.click(screen.getByRole("button", { name: "计算黄金窗口" }));
  await waitFor(() => expect(bodies).toHaveLength(2));
  expect(bodies[1]).toMatchObject(expected);
});
