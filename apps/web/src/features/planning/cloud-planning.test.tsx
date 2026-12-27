import { selectOption } from "@/test/select-option";
import "@testing-library/jest-dom/vitest";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { useAuthStore } from "@/stores/auth-store";
import { localWorkspaceKey, makeLocalTask } from "@/features/legacy/local-data";
import { MicrotasksPage } from "@/features/legacy/microtasks-page";
import { GoalsPage } from "@/features/legacy/goals-page";
import { json, planningServer } from "./test-server";
import { importLegacyPlanning } from "./legacy-import";
import { currentPlanningIdentity } from "./queries";

let server: ReturnType<typeof planningServer>;
const clients: QueryClient[] = [];
function mount(page: React.ReactNode, path = "/microtasks") {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); clients.push(client);
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>{page}</MemoryRouter></QueryClientProvider>);
  return client;
}
function legacy(tasks = [makeLocalTask({ title: "待迁移记录", duration: 10, priority: "P2", load: "low" })], goals: unknown[] = []) { localStorage.setItem(localWorkspaceKey("local-user"), JSON.stringify({ version: 1, tasks, goals, drafts: { integration: "保留其他草稿", microtask: "保留输入" } })); }
beforeEach(() => { localStorage.clear(); useAuthStore.getState().setSession("access", { id: "local-user", displayName: "测试用户", email: "local@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" }); server = planningServer(); vi.stubGlobal("fetch", server.fetch); });
afterEach(() => { cleanup(); clients.splice(0).forEach(client => client.clear()); vi.unstubAllGlobals(); vi.restoreAllMocks(); useAuthStore.getState().clearSession(); });

describe("cloud planning reliability", () => {
  it.each(["tasks", "goals"] as const)("keeps editor input when a %s create returns an incomplete success response", async domain => {
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" ? json({}, 201) : server.fetch(request)));
    const task = domain === "tasks";
    mount(task ? <MicrotasksPage /> : <GoalsPage />, task ? "/microtasks?panel=new" : "/goals?panel=new");
    const user = userEvent.setup(), drawer = screen.getByRole("dialog"), label = task ? "任务标题" : "目标名称";
    await user.type(within(drawer).getByLabelText(label), "响应异常时保留我的输入");
    await user.click(within(drawer).getByRole("button", { name: task ? "保存" : "保存目标" }));
    expect(await within(drawer).findByRole("alert")).toHaveTextContent("云端响应无法确认");
    expect(within(drawer).getByLabelText(label)).toHaveValue("响应异常时保留我的输入");
    expect(screen.queryByText(task ? "微任务已保存 · 云端" : "目标已保存 · 云端")).toBeNull();
  });
  it.each(["tasks", "goals"] as const)("reports a foreign-account %s list as an error without showing records or an empty state", async domain => {
    const task = domain === "tasks";
    await server.fetch(new Request(`http://localhost/api/v1/${task ? "microtasks" : "goals"}`, { method: "POST", body: JSON.stringify({ title: "其他账户的私人记录" }) }));
    const records = task ? server.tasks : server.goals; records[0].userId = "foreign-owner";
    mount(task ? <MicrotasksPage /> : <GoalsPage />);
    expect(await screen.findByRole("alert")).toHaveTextContent("云端响应无法确认");
    expect(screen.queryByText("其他账户的私人记录")).toBeNull(); expect(screen.queryByText(task ? "还没有微任务" : "还没有目标")).toBeNull();
    expect(screen.getByRole("button", { name: task ? "重试加载微任务" : "重试加载目标" })).toBeTruthy();
  });
  it("keeps failed create input and never announces success", async () => {
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" ? json({ status: 503, detail: "云端暂时无法保存" }, 503) : server.fetch(request)));
    mount(<MicrotasksPage />, "/microtasks?panel=new"); const user = userEvent.setup(), drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("任务标题"), "不可丢失的输入");
    await user.click(within(drawer).getByRole("button", { name: "保存" }));
    expect(await within(drawer).findByRole("alert")).toHaveTextContent("云端暂时无法保存");
    expect(within(drawer).getByLabelText("任务标题")).toHaveValue("不可丢失的输入");
    expect(screen.queryByText("微任务已保存 · 云端")).toBeNull();
  });
  it("rejects offline writes through the client and retains input", async () => {
    mount(<MicrotasksPage />, "/microtasks?panel=new"); const user = userEvent.setup(), drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("任务标题"), "联网后确认");
    vi.spyOn(navigator, "onLine", "get").mockReturnValue(false);
    await user.click(within(drawer).getByRole("button", { name: "保存" }));
    expect(await within(drawer).findByRole("alert")).toHaveTextContent("离线"); expect(server.writes).toHaveLength(0);
    expect(within(drawer).getByLabelText("任务标题")).toHaveValue("联网后确认");
  });
  it("does not upload legacy records until explicit confirmation, then removes only imported records", async () => {
    legacy(); mount(<MicrotasksPage />); const user = userEvent.setup();
    await screen.findByText("发现 1 项旧本机微任务"); expect(server.writes).toHaveLength(0); expect(screen.queryByRole("button", { name: "查看微任务：待迁移记录" })).toBeNull();
    await user.click(screen.getByRole("button", { name: "导入旧本机微任务" })); expect(server.writes).toHaveLength(0);
    await user.click(screen.getByRole("button", { name: "确认导入微任务到当前账户" }));
    await screen.findByRole("button", { name: "查看微任务：待迁移记录" });
    expect(server.writes[0]).toMatchObject({ path: "/api/v1/microtasks/batch", body: { items: [{ title: "待迁移记录", durationMinutes: 10, cognitiveLoad: "low" }] } });
    await waitFor(() => expect(JSON.parse(localStorage.getItem(localWorkspaceKey("local-user"))!).tasks).toEqual([]));
    expect(JSON.parse(localStorage.getItem(localWorkspaceKey("local-user"))!).drafts.integration).toBe("保留其他草稿");
  });
  it("preserves legacy records after failed import and can retry", async () => {
    legacy(); let fail = true;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => fail && request.method === "POST" ? json({ status: 503, detail: "导入失败" }, 503) : server.fetch(request)));
    mount(<MicrotasksPage />); const user = userEvent.setup(); await user.click(await screen.findByRole("button", { name: "导入旧本机微任务" })); await user.click(screen.getByRole("button", { name: "确认导入微任务到当前账户" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("导入失败"); expect(JSON.parse(localStorage.getItem(localWorkspaceKey("local-user"))!).tasks).toHaveLength(1);
    fail = false; await user.click(screen.getByRole("button", { name: "确认导入微任务到当前账户" })); await screen.findByRole("button", { name: "查看微任务：待迁移记录" }); expect(server.tasks).toHaveLength(1);
  });
  it("requires goal import before linked tasks and maps the server goal id", async () => {
    legacy([makeLocalTask({ title: "有关联的任务", duration: 10, priority: "P2", load: "low", goalId: "old-goal" })], [{ id: "old-goal", title: "原目标", description: "", deadline: "", priority: "P1", steps: [], createdAt: "2026-11-01T00:00:00Z" }]);
    const user = userEvent.setup(); const view = render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><MemoryRouter><MicrotasksPage /></MemoryRouter></QueryClientProvider>);
    await user.click(await screen.findByRole("button", { name: "导入旧本机微任务" })); await user.click(screen.getByRole("button", { name: "确认导入微任务到当前账户" })); expect(await screen.findByRole("alert")).toHaveTextContent("请先导入目标"); expect(server.writes).toHaveLength(0);
    view.unmount(); mount(<GoalsPage />); await user.click(await screen.findByRole("button", { name: "导入旧本机目标" })); await user.click(screen.getByRole("button", { name: "确认导入目标到当前账户" })); await screen.findByRole("heading", { name: "原目标" }); cleanup();
    mount(<MicrotasksPage />); await user.click(await screen.findByRole("button", { name: "导入旧本机微任务" })); await user.click(screen.getByRole("button", { name: "确认导入微任务到当前账户" })); await screen.findByRole("button", { name: "查看微任务：有关联的任务" }); expect(server.tasks[0].goalId).toBe(server.goals[0].id); expect(server.tasks[0].goalId).not.toBe("old-goal");
  });
  it("keeps late account A responses out of account B cache", async () => {
    let finish!: (response: Response) => void; const oldEpoch = useAuthStore.getState().sessionEpoch;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.headers.get("Authorization") === "Bearer access" && new URL(request.url).pathname.endsWith("/microtasks") ? new Promise<Response>(resolve => { finish = resolve; }) : server.fetch(request)));
    const client = mount(<MicrotasksPage />); await waitFor(() => expect(finish).toBeTypeOf("function"));
    act(() => { const state = useAuthStore.getState(); state.setSession("B", { ...state.user!, id: "other-user" }); });
    await act(async () => { finish(json({ items: [{ id: "private-A", title: "A的私人记录", description: "", durationMinutes: 10, cognitiveLoad: "low", priority: "P1", tags: [], completed: false, archived: false }] })); });
    expect(screen.queryByText("A的私人记录")).toBeNull(); expect(JSON.stringify(client.getQueryData(["microtasks", "other-user", oldEpoch + 1]))).not.toContain("A的私人记录");
  });
  it("shows a load error with retry instead of a false empty state", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json({ status: 503, detail: "微任务加载失败" }, 503))); mount(<MicrotasksPage />);
    expect(await screen.findByRole("alert")).toHaveTextContent("微任务加载失败"); expect(screen.queryByText("还没有微任务")).toBeNull(); expect(screen.getByRole("button", { name: "重试加载微任务" })).toBeTruthy();
  });
  it("creates, clears goal deadline, toggles a milestone, and confirms deletion", async () => {
    mount(<GoalsPage />); const user = userEvent.setup(); await user.click(screen.getByRole("button", { name: "新建目标" })); let drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("目标名称"), "云目标"); await user.type(within(drawer).getByLabelText("执行步骤（每行一项）"), "里程碑一"); fireEvent.change(within(drawer).getByLabelText("截止日期"), { target: { value: "2026-12-20" } }); await user.click(within(drawer).getByRole("button", { name: "保存目标" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull()); await screen.findByRole("heading", { name: "云目标" }); await user.click(screen.getByRole("checkbox")); await waitFor(() => expect(server.goals[0].steps[0].completed).toBe(true)); await user.click(screen.getByRole("button", { name: "目标详情" })); drawer = screen.getByRole("dialog"); fireEvent.change(within(drawer).getByLabelText("截止日期"), { target: { value: "" } }); await user.click(within(drawer).getByRole("button", { name: "保存目标" })); await waitFor(() => expect(server.goals[0].deadline).toBeNull()); await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await user.click(screen.getByRole("button", { name: "目标详情" })); drawer = screen.getByRole("dialog"); await user.click(within(drawer).getByRole("button", { name: "删除目标" })); expect(server.goals).toHaveLength(1); await user.click(within(drawer).getByRole("button", { name: "确认删除目标" })); await waitFor(() => expect(server.goals).toHaveLength(0));
    expect(await screen.findByText("目标已删除")).toBeTruthy();
  });
  it("edits goal association, restores completion, archives and restores a cloud task", async () => {
    server.goals.push({ id: "cloud-goal", userId: "local-user", title: "关联目标", description: "", deadline: null, priority: "P1", steps: [], createdAt: "2026-12-04T00:00:00Z", updatedAt: "2026-12-04T00:00:00Z" });
    mount(<MicrotasksPage />, "/microtasks?panel=new"); const user = userEvent.setup(); let drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("任务标题"), "完整生命周期"); await selectOption(user, within(drawer).getByLabelText("关联目标"), "cloud-goal"); await user.click(within(drawer).getByRole("button", { name: "保存" }));
    await user.click(await screen.findByRole("button", { name: "查看微任务：完整生命周期" })); drawer = screen.getByRole("dialog"); await user.click(within(drawer).getByRole("button", { name: "标记完成" })); await user.click(await within(drawer).findByRole("button", { name: "恢复待处理" })); await waitFor(() => expect(server.tasks[0].completed).toBe(false));
    await user.click(within(drawer).getByRole("button", { name: "编辑" })); await selectOption(user, within(drawer).getByLabelText("关联目标"), ""); await user.click(within(drawer).getByRole("button", { name: "保存修改" })); await waitFor(() => expect(server.tasks[0].goalId).toBeNull());
    await user.click(await within(drawer).findByRole("button", { name: "标记完成" })); await waitFor(() => expect(server.tasks[0].completed).toBe(true)); await user.click(within(drawer).getByRole("button", { name: "关闭" })); await user.click(await screen.findByRole("button", { name: "归档" })); await waitFor(() => expect(server.tasks[0].archived).toBe(true));
    await user.click(await screen.findByRole("button", { name: "取消归档：完整生命周期" })); await waitFor(() => expect(server.tasks[0].archived).toBe(false));
  });
  it("preserves cloud task identity and completion when editing an existing task", async () => {
    await server.fetch(new Request("http://localhost/api/v1/microtasks", { method: "POST", body: JSON.stringify({ title: "编辑已完成任务", completed: true, archived: false, durationMinutes: 5 }) }));
    mount(<MicrotasksPage />); const user = userEvent.setup(); await user.click(await screen.findByRole("button", { name: "查看微任务：编辑已完成任务" })); const drawer = screen.getByRole("dialog"); await user.click(within(drawer).getByRole("button", { name: "编辑" })); await user.type(within(drawer).getByLabelText("备注（选填）"), "已完成的真实修改"); await user.click(within(drawer).getByRole("button", { name: "保存修改" }));
    await waitFor(() => expect(server.tasks[0]).toMatchObject({ completed: true, description: "已完成的真实修改" })); expect(server.tasks).toHaveLength(1);
  });
  it("submits batch completion and preserves calendar?new handoff", async () => {
    for (const title of ["批量任务一", "批量任务二"]) await server.fetch(new Request("http://localhost/api/v1/microtasks", { method: "POST", body: JSON.stringify({ title, durationMinutes: 10 }) })); server.writes.splice(0);
    mount(<MicrotasksPage />); const user = userEvent.setup(); await screen.findByText("批量任务一"); await user.click(await screen.findByRole("button", { name: "批量选择" })); for (const title of ["批量任务一", "批量任务二"]) await user.click(await screen.findByRole("checkbox", { name: `选择微任务：${title}` })); await user.click(screen.getByRole("button", { name: "批量完成" }));
    await waitFor(() => expect(server.tasks.every(task => task.completed)).toBe(true)); expect(server.writes.map(write => write.method)).toEqual(["PATCH", "PATCH"]);
  });
  it("keeps partial goal import progress and does not create earlier goals again", async () => {
    legacy([], ["旧目标一", "旧目标二"].map((title, index) => ({ id: `old-${index}`, title, description: "", deadline: "", priority: "P1", steps: [], createdAt: "2026-11-01T00:00:00Z" })));
    let attempts = 0;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" && ++attempts === 2 ? json({ status: 503, detail: "第二项目标未保存" }, 503) : server.fetch(request)));
    const identity = currentPlanningIdentity(); await expect(importLegacyPlanning("goals", identity)).rejects.toThrow("第二项目标未保存"); expect(JSON.parse(localStorage.getItem(localWorkspaceKey(identity.ownerId))!).goals).toHaveLength(2);
    await importLegacyPlanning("goals", identity); expect(server.goals.map(goal => goal.title)).toEqual(["旧目标一", "旧目标二"]); expect(JSON.parse(localStorage.getItem(localWorkspaceKey(identity.ownerId))!).goals).toEqual([]);
  });
  it.each([
    ["empty goal", () => ({})],
    ["empty goal id", (value: Record<string, unknown>) => ({ ...value, id: " " })],
    ["foreign goal owner", (value: Record<string, unknown>) => ({ ...value, userId: "another-account" })],
    ["missing goal timestamp", (value: Record<string, unknown>) => ({ ...value, updatedAt: undefined })],
    ["numeric goal timestamp", (value: Record<string, unknown>) => ({ ...value, createdAt: "1" })],
    ["impossible goal calendar timestamp", (value: Record<string, unknown>) => ({ ...value, createdAt: "2026-02-30T00:00:00Z" })],
    ["impossible goal deadline", (value: Record<string, unknown>) => ({ ...value, deadline: "2026-02-30" })],
    ["incomplete milestone", (value: Record<string, unknown>) => ({ ...value, steps: [{ id: "step", title: "里程碑" }] })],
  ])("retains originals and pending intent for malformed import response: %s", async (_label, corrupt) => {
    legacy([], [{ id: "legacy-goal", title: "不可丢失的旧目标", description: "旧描述", deadline: "", priority: "P1", steps: [{ id: "step", title: "里程碑", completed: false }], createdAt: "2026-11-01T00:00:00Z" }]);
    const identity = currentPlanningIdentity(), original = localStorage.getItem(localWorkspaceKey(identity.ownerId));
    const fetch = vi.fn(async (request: Request) => { const response = await server.fetch(request); return json(corrupt(await response.json()), 201); });
    vi.stubGlobal("fetch", fetch);
    await expect(importLegacyPlanning("goals", identity)).rejects.toThrow("云端导入响应无法确认");
    expect(localStorage.getItem(localWorkspaceKey(identity.ownerId))).toBe(original);
    const progress = JSON.parse(localStorage.getItem(`shixu:planning-import:v1:${identity.ownerId}`)!);
    expect(progress.goals).toEqual({}); expect(progress.tasks).toEqual({}); expect(progress.pending).toEqual(["legacy-goal"]);
    await expect(importLegacyPlanning("goals", identity)).rejects.toThrow("上次导入的结果尚未确认"); expect(fetch).toHaveBeenCalledTimes(1);
  });
  it.each([
    ["empty batch item", () => ({ items: [{}] })],
    ["missing batch items", () => ({})],
    ["foreign task owner", (value: { items: Array<Record<string, unknown>> }) => ({ items: value.items.map(item => ({ ...item, userId: "another-account" })) })],
    ["empty task id", (value: { items: Array<Record<string, unknown>> }) => ({ items: value.items.map(item => ({ ...item, id: "" })) })],
    ["missing task timestamp", (value: { items: Array<Record<string, unknown>> }) => ({ items: value.items.map(item => ({ ...item, createdAt: undefined })) })],
    ["wrong task tags shape", (value: { items: Array<Record<string, unknown>> }) => ({ items: value.items.map(item => ({ ...item, tags: [false] })) })],
    ["wrong task completion shape", (value: { items: Array<Record<string, unknown>> }) => ({ items: value.items.map(item => ({ ...item, completedAt: false })) })],
    ["impossible task completion timestamp", (value: { items: Array<Record<string, unknown>> }) => ({ items: value.items.map(item => ({ ...item, completedAt: "2026-02-30T00:00:00Z" })) })],
    ["wrong batch length", () => ({ items: [] })],
  ])("retains originals and pending intent for malformed batch response: %s", async (_label, corrupt) => {
    legacy(); const identity = currentPlanningIdentity(), original = localStorage.getItem(localWorkspaceKey(identity.ownerId));
    const fetch = vi.fn(async (request: Request) => { const response = await server.fetch(request); return json(corrupt(await response.json()), 201); });
    vi.stubGlobal("fetch", fetch);
    await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow("云端导入响应无法确认");
    expect(localStorage.getItem(localWorkspaceKey(identity.ownerId))).toBe(original);
    const progress = JSON.parse(localStorage.getItem(`shixu:planning-import:v1:${identity.ownerId}`)!);
    expect(progress.tasks).toEqual({}); expect(progress.goals).toEqual({}); expect(progress.pending).toHaveLength(1);
    await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow("上次导入的结果尚未确认"); expect(fetch).toHaveBeenCalledTimes(1);
  });
  it("keeps all batch originals when the server repeats a cloud task id", async () => {
    legacy([makeLocalTask({ title: "第一项", duration: 5, priority: "P1", load: "low" }), makeLocalTask({ title: "第二项", duration: 5, priority: "P1", load: "low" })]);
    const identity = currentPlanningIdentity(), original = localStorage.getItem(localWorkspaceKey(identity.ownerId));
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { const response = await server.fetch(request), result = await response.json(); return json({ items: result.items.map((item: Record<string, unknown>) => ({ ...item, id: "same-cloud-id" })) }, 201); }));
    await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow("云端导入响应无法确认"); expect(localStorage.getItem(localWorkspaceKey(identity.ownerId))).toBe(original);
    const progress = JSON.parse(localStorage.getItem(`shixu:planning-import:v1:${identity.ownerId}`)!); expect(progress.tasks).toEqual({}); expect(progress.pending).toHaveLength(2);
  });
  it("blocks repeated imports after an unknown network result", async () => {
    legacy(); vi.stubGlobal("fetch", vi.fn(async () => { throw new TypeError("response lost"); })); const identity = currentPlanningIdentity();
    await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow(); await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow("上次导入的结果尚未确认"); expect(globalThis.fetch).toHaveBeenCalledTimes(1); expect(JSON.parse(localStorage.getItem(localWorkspaceKey(identity.ownerId))!).tasks).toHaveLength(1);
  });
  it("keeps an import intent when connectivity is lost after the request was sent", async () => {
    legacy();
    let connected = true;
    vi.spyOn(navigator, "onLine", "get").mockImplementation(() => connected);
    vi.stubGlobal("fetch", vi.fn(async () => { connected = false; throw new TypeError("response lost after server accepted request"); }));
    const identity = currentPlanningIdentity();
    await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow();
    await expect(importLegacyPlanning("tasks", identity)).rejects.toThrow("上次导入的结果尚未确认");
    expect(globalThis.fetch).toHaveBeenCalledTimes(1);
    expect(JSON.parse(localStorage.getItem(localWorkspaceKey(identity.ownerId))!).tasks).toHaveLength(1);
  });
  it("explicitly includes archived microtasks in the cloud query", async () => {
    mount(<MicrotasksPage />); await screen.findByText("还没有微任务");
    const request = server.fetch.mock.calls.map(([request]) => request).find(request => new URL(request.url).pathname === "/api/v1/microtasks");
    expect(new URL(request!.url).searchParams.get("includeArchived")).toBe("true");
  });
  it("never imports old guest records and blocks guest writes without the network", async () => {
    useAuthStore.getState().enterGuestPreview(); localStorage.setItem(localWorkspaceKey("guest-preview"), JSON.stringify({ version: 1, tasks: [makeLocalTask({ title: "游客旧记录", duration: 5, priority: "P1", load: "low" })], goals: [], drafts: {} }));
    mount(<MicrotasksPage />, "/microtasks?panel=new"); const user = userEvent.setup(), drawer = screen.getByRole("dialog"); expect(screen.queryByText(/发现.*旧本机/)).toBeNull(); await user.type(within(drawer).getByLabelText("任务标题"), "游客不可写入"); await user.click(within(drawer).getByRole("button", { name: "保存" })); expect(await within(drawer).findByRole("alert")).toHaveTextContent(/游客|只读/); expect(server.writes).toHaveLength(0);
  });
  it("discards a delayed write response after switching accounts and keeps B cache clean", async () => {
    let finish!: () => void;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" ? new Promise<Response>(resolve => { finish = () => resolve(json({ id: "private-A", title: "账号A的保存结果" }, 201)); }) : server.fetch(request)));
    const client = mount(<MicrotasksPage />, "/microtasks?panel=new"), user = userEvent.setup(), drawer = screen.getByRole("dialog"); await user.type(within(drawer).getByLabelText("任务标题"), "账号A的保存结果"); await user.click(within(drawer).getByRole("button", { name: "保存" })); await waitFor(() => expect(finish).toBeTypeOf("function"));
    act(() => { const state = useAuthStore.getState(); state.setSession("other", { ...state.user!, id: "B" }); }); await act(async () => finish()); expect(screen.queryByText("微任务已保存 · 云端")).toBeNull(); expect(screen.queryByDisplayValue("账号A的保存结果")).toBeNull(); expect(JSON.stringify(client.getQueryCache().findAll({ queryKey: ["microtasks", "B"] }).map(query => query.state.data))).not.toContain("账号A的保存结果");
  });
});
