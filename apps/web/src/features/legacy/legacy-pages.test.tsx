import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useAuthStore } from "@/stores/auth-store";
import { BluetoothPage, DiagnosticsPage, GoalsPage, IntegrationsPage, MicrotasksPage, ReviewPage } from "./legacy-pages";
import { emptyReviewSummary } from "@/features/review/__fixtures__/summary";
import { exportLocalData, localWorkspaceKey, makeLocalTask } from "./local-data";
import { planningServer } from "@/features/planning/test-server";

const clients: QueryClient[] = [];
let planning: ReturnType<typeof planningServer>;
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
function mount(page: React.ReactNode, path = "/microtasks") {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }); clients.push(client);
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>{page}</MemoryRouter></QueryClientProvider>);
}
beforeEach(() => {
  localStorage.clear();
  planning = planningServer();
  useAuthStore.getState().setSession("access", { id: "local-user", displayName: "测试用户", email: "local@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-01T00:00:00Z", updatedAt: "2026-11-01T00:00:00Z" });
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname;
    if (/\/api\/v1\/(microtasks|goals)(\/|$)/.test(path)) return planning.fetch(request);
    if (path.endsWith("/review/summary")) return json(emptyReviewSummary());
    if (path.endsWith("/health")) return json({ ok: true, dbStatus: "up", serverTime: "2026-11-19T06:00:00Z", version: "2.4-real" });
    if (path.endsWith("/energy/today")) return json({ score: 37, tier: "strained", dataFreshness: "baseline_only", localDay: "2026-11-19", timezone: "Asia/Shanghai", computedAt: "2026-11-19T06:00:00Z", diagnostics: { baselineReadyDays: 0 }, drivers: { summary: "节律基线" }, hourlyCurve: [], focusShields: [] });
    if (path.endsWith("/rescue/history")) return json({ snapshots: [] });
    return json({ items: [], baselineVersion: "real-version", baselineLocalDay: "2026-11-19" });
  }));
});
afterEach(() => { cleanup(); clients.splice(0).forEach(client => client.clear()); vi.unstubAllGlobals(); vi.restoreAllMocks(); useAuthStore.getState().clearSession(); });

describe("local records on ordinary HTTP origins", () => {
  it("creates a task with random bytes when randomUUID is unavailable", () => {
    const getRandomValues = vi.fn((bytes: Uint8Array) => bytes.fill(0x31));
    vi.stubGlobal("crypto", { getRandomValues });
    const task = makeLocalTask({ title: "HTTP 本机任务", duration: 15, priority: "P1", load: "medium" });
    expect(task.id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    expect(getRandomValues).toHaveBeenCalledTimes(1);
  });
  it("creates cloud goal and milestone IDs without randomUUID", async () => {
    let nextByte = 0;
    vi.stubGlobal("crypto", { getRandomValues: (bytes: Uint8Array) => bytes.fill(++nextByte) });
    mount(<GoalsPage />); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "新建目标" }));
    const drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("目标名称"), "HTTP 本机目标");
    await user.type(within(drawer).getByLabelText("执行步骤（每行一项）"), "手动里程碑");
    await user.click(within(drawer).getByRole("button", { name: "保存目标" }));
    const saved = planning;
    expect(saved.goals[0].id).toBeTruthy(); expect(saved.goals[0].steps[0].id).toBeTruthy();
    expect(saved.goals[0].id).not.toBe(saved.goals[0].steps[0].id);
  });
  it("renders quick capture and sends its preview as a cloud batch without randomUUID", async () => {
    vi.stubGlobal("crypto", {});
    mount(<MicrotasksPage />, "/microtasks?panel=capture");
    const user = userEvent.setup(), drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("多行快速捕捉"), "HTTP 捕捉一\nHTTP 捕捉二");
    await user.click(within(drawer).getByRole("button", { name: "预览清单" }));
    await user.click(within(drawer).getByRole("button", { name: "确认保存" }));
    const tasks = planning.tasks;
    expect(tasks).toHaveLength(2); expect(new Set(tasks.map((task: { id: string }) => task.id)).size).toBe(2);
  });
});

describe("restored microtask workspace", () => {
  it("starts empty and persists a user task, detail edit and completion to the cloud", async () => {
    mount(<MicrotasksPage />); const user = userEvent.setup();
    expect(await screen.findByText("还没有微任务")).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "新建微任务" }));
    const drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("任务标题"), "核对真实接口");
    fireEvent.change(within(drawer).getByLabelText("预估时长（分钟）"), { target: { value: "10" } });
    await user.click(within(drawer).getByRole("button", { name: "保存" }));
    await user.click(await screen.findByRole("button", { name: "查看微任务：核对真实接口" }));
    expect(within(screen.getByRole("dialog")).getByText("10 分钟")).toBeTruthy();
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "编辑" }));
    await user.type(within(screen.getByRole("dialog")).getByLabelText("备注（选填）"), "确认错误状态");
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "保存修改" }));
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "标记完成" }));
    await waitFor(() => expect(planning.tasks[0]).toMatchObject({ title: "核对真实接口", description: "确认错误状态", durationMinutes: 10, completed: true }));
    expect(planning.writes.length).toBeGreaterThan(0);
  });

  it("opens the breakdown entry from a route and saves only manually entered steps", async () => {
    vi.stubGlobal("crypto", {});
    mount(<MicrotasksPage />, "/microtask-entry"); const user = userEvent.setup(), drawer = screen.getByRole("dialog");
    const save = within(drawer).getByRole("button", { name: "保存微任务" }) as HTMLButtonElement;
    expect(save.closest(".dialog-footer")).toBeTruthy();
    expect(save.form).toBe(within(drawer).getByLabelText("步骤 1 标题").closest("form"));
    expect(within(drawer).getByLabelText(/导入多行清单/)).toBeTruthy();
    await user.type(within(drawer).getByLabelText("原始任务或清单"), "完成接口核验");
    await user.type(within(drawer).getByLabelText("步骤 1 标题"), "核验失败返回");
    await user.click(within(drawer).getByRole("button", { name: "添加步骤" }));
    await user.type(within(drawer).getByLabelText("步骤 2 标题"), "核验成功返回");
    await user.click(within(drawer).getByRole("button", { name: "保存微任务" }));
    expect(planning.tasks.map(task => task.title)).toEqual(["核验失败返回", "核验成功返回"]);
    expect(planning.writes[0].path).toBe("/api/v1/microtasks/batch");
  });
  it("opens the multiline quick capture drawer and previews each line before storing user records", async () => {
    mount(<MicrotasksPage />, "/microtasks?panel=capture"); const user = userEvent.setup(), drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("多行快速捕捉"), "确认接口\n完成回归");
    expect(localStorage.getItem(localWorkspaceKey("local-user"))).toBeNull();
    await user.click(within(drawer).getByRole("button", { name: "预览清单" }));
    expect(within(drawer).getByDisplayValue("确认接口")).toBeTruthy();
    await user.click(within(drawer).getByRole("button", { name: "确认保存" }));
    expect(planning.tasks).toHaveLength(2);
  });
  it("does not show save success when cloud persistence fails", async () => {
    mount(<MicrotasksPage />); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "新建微任务" }));
    await user.type(within(screen.getByRole("dialog")).getByLabelText("任务标题"), "不应假保存");
    vi.stubGlobal("fetch", vi.fn(async () => json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", code: "SERVICE_UNAVAILABLE", status: 503, detail: "云端暂时不可用" }, 503)));
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "保存" }));
    expect((await within(screen.getByRole("dialog")).findByRole("alert")).textContent).toContain("云端暂时不可用");
    expect(screen.queryByText("微任务已保存 · 云端")).toBeNull();
  });
});

describe("local goals and data", () => {
  it("focuses on manual goals and calendar guidance when no goals exist for decomposition", () => {
    mount(<GoalsPage />, "/goals?panel=decompose");
    expect(screen.getByRole("button", { name: "新建目标" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "打开智能日历" }).getAttribute("href")).toBe("/calendar");
    expect(screen.getByText(/步骤确定后，前往日历选择时间/)).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });
  it("saves user-defined goals without an invented algorithm or sample milestones", async () => {
    mount(<GoalsPage />); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "新建目标" }));
    const drawer = screen.getByRole("dialog");
    await user.type(within(drawer).getByLabelText("目标名称"), "交付原版界面");
    await user.type(within(drawer).getByLabelText("执行步骤（每行一项）"), "恢复页面\n验证交互");
    await user.click(within(drawer).getByRole("button", { name: "保存目标" }));
    const saved = planning;
    expect(saved.goals[0]).toMatchObject({ title: "交付原版界面", steps: [{ title: "恢复页面", completed: false }, { title: "验证交互", completed: false }] });
    expect(await screen.findByRole("heading", { name: "交付原版界面" })).toBeTruthy();
  });
  it("retains completion of an unchanged milestone when another preceding milestone is removed", async () => {
    mount(<GoalsPage />); const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "新建目标" }));
    let drawer = screen.getByRole("dialog"); await user.type(within(drawer).getByLabelText("目标名称"), "里程碑调整");
    await user.type(within(drawer).getByLabelText("执行步骤（每行一项）"), "准备数据\n核验数据");
    await user.click(within(drawer).getByRole("button", { name: "保存目标" }));
    await waitFor(() => expect(screen.getAllByRole("checkbox")).toHaveLength(2)); await user.click(screen.getAllByRole("checkbox")[1]); await waitFor(() => expect(planning.goals[0].steps[1].completed).toBe(true)); await user.click(screen.getByRole("button", { name: "目标详情" }));
    drawer = screen.getByRole("dialog"); await user.clear(within(drawer).getByLabelText("执行步骤（每行一项）"));
    await user.type(within(drawer).getByLabelText("执行步骤（每行一项）"), "核验数据");
    await user.click(within(drawer).getByRole("button", { name: "保存目标" }));
    await waitFor(() => expect(planning.goals[0].steps[0]).toMatchObject({ title: "核验数据", completed: true }));
  });
  it("exports only current user's input data, excludes credentials, and keeps accounts isolated", () => {
    localStorage.setItem(localWorkspaceKey("other"), JSON.stringify({ version: 1, tasks: [{ id: "private", title: "他人数据" }], goals: [], drafts: {} }));
    const data = JSON.parse(exportLocalData("local-user"));
    expect(data.tasks).toEqual([]); expect(data.goals).toEqual([]);
    expect(JSON.stringify(data)).not.toContain("access"); expect(JSON.stringify(data)).not.toContain("他人数据");
  });
});

describe("service and reserved capabilities", () => {
  it("shows health returned by the real endpoint and records refresh failures truthfully", async () => {
    mount(<DiagnosticsPage />);
    await screen.findByText("2.4-real");
    expect(screen.getByText(/^\d{2}:\d{2}:\d{2}\.\d{3}$/)).toBeTruthy();
    expect(screen.queryByText("FIPS 140-2 READY")).toBeNull();
    expect((globalThis.fetch as ReturnType<typeof vi.fn>).mock.calls.some(([request]) => new URL((request as Request).url).pathname === "/api/v1/health")).toBe(true);
    vi.stubGlobal("fetch", vi.fn(async () => json({ type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", status: 503, code: "SERVICE_UNAVAILABLE", detail: "真实健康探测失败" }, 503)));
    await userEvent.setup().click(screen.getByRole("button", { name: "重新检查" }));
    await waitFor(() => expect(screen.getAllByText(/真实健康探测失败/).length).toBeGreaterThan(0));
  });
  it("keeps MCP input as a local draft and never claims parsing or import succeeded", async () => {
    mount(<IntegrationsPage />); const user = userEvent.setup();
    await user.type(screen.getByLabelText("导入日历或协同消息"), "用户粘贴的会议原文");
    await user.click(screen.getByRole("button", { name: "保存本机草稿" }));
    expect(JSON.parse(localStorage.getItem(localWorkspaceKey("local-user"))!).drafts.integration).toBe("用户粘贴的会议原文");
    expect(screen.queryByRole("button", { name: "智能解析（未接入）" })).toBeNull();
    expect(screen.getByText(/消息与笔记可保存为草稿/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "手动录入为微任务" }).hasAttribute("disabled")).toBe(false);
    expect(screen.queryByText("置信度 99.4%")).toBeNull();
  });
  it("clears unsaved private input when the active account changes", async () => {
    mount(<IntegrationsPage />); await userEvent.setup().type(screen.getByLabelText("导入日历或协同消息"), "上一账户的未保存正文");
    act(() => { const state = useAuthStore.getState(); state.setSession("new-access", { ...state.user!, id: "another-user" }); });
    expect((screen.getByLabelText("导入日历或协同消息") as HTMLTextAreaElement).value).toBe("");
  });
  it("displays unsupported Bluetooth instead of generated peripherals or measurements", () => {
    mount(<BluetoothPage />);
    expect(screen.getByText(/当前浏览器不支持 Web Bluetooth/)).toBeTruthy();
    expect(screen.queryByText("Polar H10 心率带")).toBeNull();
    expect(screen.getByRole("button", { name: "选择并连接设备" }).hasAttribute("disabled")).toBe(true);
  });
  it("describes App wearable collection without a fake hardware HRV setting", () => {
    mount(<BluetoothPage />);
    const section = screen.getByRole("heading", { name: "穿戴数据采集说明" }).closest("section")!;
    expect(section.textContent).toContain("Android App");
    expect(section.textContent).toContain("查看精力");
    expect(section.textContent).toContain("连接设备并同步");
    expect(screen.queryByRole("checkbox")).toBeNull();
    expect(screen.getByText("设备原始数据（高级）").closest("details")?.hasAttribute("open")).toBe(false);
  });
  it("requests an actual Bluetooth chooser on an explicit click and connects the selected GATT device", async () => {
    const device = Object.assign(new EventTarget(), { id: "selected-device", name: "用户授权的心率设备", gatt: { connected: false, connect: vi.fn(), disconnect: vi.fn(), getPrimaryServices: vi.fn(async () => []) } });
    device.gatt.connect.mockImplementation(async () => { device.gatt.connected = true; return device.gatt; });
    const requestDevice = vi.fn(async () => device);
    vi.stubGlobal("isSecureContext", true); vi.stubGlobal("navigator", { bluetooth: { requestDevice }, userAgent: "Test browser" });
    mount(<BluetoothPage />); expect(requestDevice).not.toHaveBeenCalled();
    await userEvent.setup().click(screen.getByRole("button", { name: "选择并连接设备" }));
    await screen.findByText("用户授权的心率设备");
    expect(requestDevice).toHaveBeenCalledWith(expect.objectContaining({ filters: [{ services: ["heart_rate"] }] }));
    expect(device.gatt.connect).toHaveBeenCalledTimes(1);
    expect(screen.queryByText("72 BPM")).toBeNull();
    await userEvent.setup().click(screen.getByRole("button", { name: "断开设备" }));
    expect(device.gatt.disconnect).toHaveBeenCalledTimes(1);
  });
  it("does not start a GATT connection if the chooser returns after leaving the page", async () => {
    const device = Object.assign(new EventTarget(), { id: "late-device", gatt: { connect: vi.fn(), disconnect: vi.fn() } });
    let choose!: (value: typeof device) => void;
    const requestDevice = vi.fn(() => new Promise<typeof device>(resolve => { choose = resolve; }));
    vi.stubGlobal("isSecureContext", true); vi.stubGlobal("navigator", { bluetooth: { requestDevice } });
    const view = mount(<BluetoothPage />);
    await userEvent.setup().click(screen.getByRole("button", { name: "选择并连接设备" }));
    view.unmount(); await act(async () => { choose(device); });
    expect(device.gatt.connect).not.toHaveBeenCalled();
  });
  it("disconnects a GATT connection that finishes after leaving the page", async () => {
    const server = { connected: false, connect: vi.fn(), disconnect: vi.fn(), getPrimaryServices: vi.fn(async () => []) };
    let finish!: (value: typeof server) => void;
    server.connect.mockImplementation(() => new Promise<typeof server>(resolve => { finish = resolve; }));
    const device = Object.assign(new EventTarget(), { id: "late-connection", gatt: server });
    vi.stubGlobal("isSecureContext", true); vi.stubGlobal("navigator", { bluetooth: { requestDevice: vi.fn(async () => device) } });
    const view = mount(<BluetoothPage />);
    await userEvent.setup().click(screen.getByRole("button", { name: "选择并连接设备" }));
    expect(server.connect).toHaveBeenCalledTimes(1);
    view.unmount(); await act(async () => { server.connected = true; finish(server); });
    expect(server.disconnect).toHaveBeenCalledTimes(1);
    expect(server.getPrimaryServices).not.toHaveBeenCalled();
  });
  it("removes a pending notification listener when leaving the Bluetooth page", async () => {
    let finish!: () => void;
    const characteristic = Object.assign(new EventTarget(), { uuid: "heart-rate", properties: { notify: true }, startNotifications: vi.fn(() => new Promise<void>(resolve => { finish = resolve; })), stopNotifications: vi.fn(async () => {}) });
    const remove = vi.spyOn(characteristic, "removeEventListener");
    const server = { connected: true, connect: vi.fn(), disconnect: vi.fn(), getPrimaryServices: vi.fn(async () => [{ uuid: "heart-service", isPrimary: true, getCharacteristics: async () => [characteristic] }]) };
    server.connect.mockResolvedValue(server);
    const device = Object.assign(new EventTarget(), { id: "pending-notification", gatt: server });
    vi.stubGlobal("isSecureContext", true); vi.stubGlobal("navigator", { bluetooth: { requestDevice: vi.fn(async () => device) } });
    const view = mount(<BluetoothPage />);
    await userEvent.setup().click(screen.getByRole("button", { name: "选择并连接设备" }));
    await userEvent.setup().click(screen.getByText("设备原始数据（高级）"));
    await userEvent.setup().click(await screen.findByRole("button", { name: "接收更新" }));
    view.unmount();
    expect(remove).toHaveBeenCalledWith("characteristicvaluechanged", expect.any(Function));
    await act(async () => { finish(); });
    expect(characteristic.stopNotifications).toHaveBeenCalled();
  });
  it("keeps the audit layout and explains unavailable measures with no sample history", async () => {
    mount(<ReviewPage />); await screen.findByRole("heading", { name: "日程调整记录" });
    expect(await screen.findByText("本周期暂无日程调整记录")).toBeTruthy();
    expect(screen.getAllByText(/当前周期没有日程/).length).toBeGreaterThan(0);
    expect(screen.queryByText("86.4%")).toBeNull();
  });
  it("supports batch delete confirmation for cloud microtasks", async () => {
    planning.tasks.push({ id: "cloud-delete", userId: "local-user", title: "待删微任务", description: "", durationMinutes: 10, cognitiveLoad: "low", priority: "P2", tags: [], completed: false, completedAt: null, archived: false, goalId: null, createdAt: "2026-12-04T00:00:00Z", updatedAt: "2026-12-04T00:00:00Z" });
    mount(<MicrotasksPage />); const user = userEvent.setup();
    await screen.findByText("待删微任务");
    expect(screen.queryByRole("checkbox", { name: "选择微任务：待删微任务" })).toBeNull();
    await user.click(await screen.findByRole("button", {name: "批量选择"}));
    expect(screen.queryByRole("button", {name: "完成微任务：待删微任务"})).toBeNull();
    await user.click(await screen.findByRole("checkbox", { name: "选择微任务：待删微任务" }));
    await user.type(screen.getByLabelText("搜索微任务"), "不匹配");
    expect(screen.getByText(/其中 1 项已被筛选隐藏/)).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "批量删除" }));
    expect(screen.getByText("将删除以下任务，删除后无法恢复")).toBeTruthy();
    expect(screen.getByText("待删微任务")).toBeTruthy(); expect(planning.writes).toHaveLength(0);
    await user.click(screen.getByRole("button", { name: "确认删除" }));
    await waitFor(() => expect(screen.queryByText("待删微任务")).toBeNull());
    expect(planning.tasks).toHaveLength(0); expect(planning.writes[0]).toMatchObject({ method: "DELETE", path: "/api/v1/microtasks/cloud-delete" });
  });});

it("目标读取失败不将截止日与总数显示为零，重试后显示真实空状态", async () => {
  const original = globalThis.fetch;
  let fail = true;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) =>
    fail && new URL(request.url).pathname.endsWith("/goals") ? json({}, 503) : original(request)));
  mount(<GoalsPage />);
  const retry = await screen.findByRole("button", { name: "重试加载目标" });
  expect(screen.queryByText("当前没有已到期的活跃目标")).toBeNull();
  expect(screen.queryByText("0 个目标")).toBeNull();
  fail = false;
  fireEvent.click(retry);
  expect(await screen.findByText("当前没有已到期的活跃目标")).toBeTruthy();
});

it("复盘首批无本周记录时按游标补读，失败可重试，重复项只显示一次", async () => {
  const original = globalThis.fetch;
  let day = "";
  let attempts = 0;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const url = new URL(request.url);
    if (url.pathname.endsWith("/review/summary")) {
      day = url.searchParams.get("from")!;
      const summary = emptyReviewSummary(day, url.searchParams.get("to")!);
      summary.rescue.totalCount = 1;
      return json(summary);
    }
    if (url.pathname.endsWith("/rescue/history")) {
      if (!url.searchParams.has("cursor")) return json({ snapshots: [{ id: "old", localDay: "2000-01-01" }], nextCursor: "page+2" });
      expect(url.searchParams.get("cursor")).toBe("page+2");
      if (++attempts === 1) return json({}, 503);
      const record = { id: "one", beforeItems:[{title:"Reading"}], localDay: day, appliedAt: day + "T06:00:00Z", status: "applied", strategy: "minimize_changes", triggerReason: "urgent_task", afterItems: [] };
      return json({ snapshots: [record, record] });
    }
    return original(request);
  }));
  mount(<ReviewPage />);
  await screen.findByText(/本周期已载入 0 \/ 1 条/);
  expect(screen.queryByText("本周期暂无日程调整记录")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "加载更早记录" }));
  fireEvent.click(await screen.findByRole("button", { name: "重试加载更早记录" }));
  expect(await screen.findAllByRole("button", { name: "查看调整" })).toHaveLength(1);
  const search = screen.getByPlaceholderText("搜索日程或方案…");
  fireEvent.change(search, {target:{value:"  READING  "}});
  expect(screen.getByRole("button",{name:"查看调整"})).toBeTruthy();
  fireEvent.change(search, {target:{value:"缺失标题"}});
  expect(screen.queryByRole("button",{name:"查看调整"})).toBeNull();
  fireEvent.keyDown(search,{key:"Escape"});
  expect(screen.getByRole("button",{name:"查看调整"})).toBeTruthy();
  expect(screen.getByText(/本周期已载入 1 \/ 1 条/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "加载更早记录" })).toBeNull();
});

it("复盘撤销遇到其他设备已撤销时刷新抽屉并阻止重复操作", async () => {
  const original = globalThis.fetch;
  let reverted = false;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const url = new URL(request.url);
    if (url.pathname.endsWith("/rescue/history")) {
      const day = url.searchParams.get("from");
      return json({ snapshots: [{ id:"one", localDay:day, appliedAt:day+"T06:00:00Z", status:reverted?"reverted":"applied",
        strategy:"minimize_changes",triggerReason:"urgent_task",beforeItems:[],afterItems:[] }] });
    }
    if (url.pathname.endsWith("/rescue/undo")) {
      reverted = true;
      return json({type:"about:blank",status:409,code:"ALREADY_REVERTED",title:"Conflict",detail:"snapshot was already reverted"},409);
    }
    return original(request);
  }));
  mount(<ReviewPage />);
  fireEvent.click(await screen.findByRole("button",{name:"查看调整"}));
  const drawer = within(screen.getByRole("dialog"));
  fireEvent.click(drawer.getByRole("button",{name:"撤销本次调整"}));
  expect(await drawer.findByText(/· 已撤销/)).toBeTruthy();
  expect((drawer.getByRole("button",{name:"撤销本次调整"}) as HTMLButtonElement).disabled).toBe(true);
  expect(drawer.queryByText(/snapshot was/)).toBeNull();
});

it("切换复盘周期会取消无人使用的日程与调整明细请求", async () => {
  const original = globalThis.fetch;
  const pending = new Map<string, AbortSignal>();
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const url = new URL(request.url);
    if (/\/(rescue\/history|schedule\/items)$/.test(url.pathname) && !pending.has(url.pathname)) {
      pending.set(url.pathname, request.signal);
      return new Promise<Response>((_,reject) => request.signal.addEventListener("abort", () => reject(request.signal.reason), {once:true}));
    }
    return original(request);
  }));
  mount(<ReviewPage />);
  await waitFor(() => expect(pending.size).toBe(2));
  fireEvent.click(screen.getByRole("button",{name:"上个周期"}));
  await screen.findByText("本周期暂无日程调整记录");
  for (const [path, signal] of pending) expect(signal.aborted, path).toBe(true);
});

it("目标编辑中云端更新时保留草稿，核对前不能覆盖新步骤", async () => {
  const goal = {id:"one",userId:"local-user",title:"阅读",description:"",deadline:null,priority:"P1" as const,steps:[],
    createdAt:"2026-12-04T12:00:00Z",updatedAt:"2026-12-04T12:00:00Z"};
  planning.goals.push(goal);
  mount(<GoalsPage />, "/goals?goal=one");
  const name = await screen.findByLabelText("目标名称") as HTMLInputElement;
  fireEvent.change(name,{target:{value:"本机草稿"}});
  planning.goals[0]={...goal,updatedAt:"2026-12-04T13:00:00Z",steps:[{id:"a",title:"云端步骤",completed:true}]};
  await act(async()=>{await clients[0].invalidateQueries()});
  const reload = await screen.findByRole("button",{name:"载入云端版本"});
  expect(name.value).toBe("本机草稿");
  expect((screen.getByRole("button",{name:"保存目标"}) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(reload);
  expect(name.value).toBe("本机草稿");
  expect((screen.getByLabelText("执行步骤（每行一项）") as HTMLTextAreaElement).value).toBe("云端步骤");
});

it("新建目标关闭重开保留输入，保存后清除标签页草稿", async () => {
  mount(<GoalsPage />, "/goals?panel=new");
  const title = await screen.findByLabelText("目标名称");
  fireEvent.change(title,{target:{value:"备考计划"}});
  fireEvent.change(screen.getByLabelText("执行步骤（每行一项）"),{target:{value:"整理错题"}});
  await userEvent.keyboard("{Escape}");
  await waitFor(()=>expect(screen.queryByRole("dialog")).toBeNull());
  fireEvent.click(screen.getByRole("button",{name:"新建目标"}));
  expect((await screen.findByLabelText("目标名称") as HTMLInputElement).value).toBe("备考计划");
  expect((screen.getByLabelText("执行步骤（每行一项）") as HTMLTextAreaElement).value).toBe("整理错题");
  fireEvent.click(screen.getByRole("button",{name:"保存目标"}));
  await waitFor(()=>expect(screen.queryByRole("dialog")).toBeNull());
  expect(sessionStorage.getItem("shixu:goal-draft:v1")).toBeNull();
});
