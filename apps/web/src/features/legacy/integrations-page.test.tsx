import "@testing-library/jest-dom/vitest";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter, useLocation } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { IntegrationsPage } from "./integrations-page";
import { localWorkspaceKey } from "./local-data";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const event = (title: string, start = "20261205T010000Z", end = "20261205T020000Z", extra = "") => `BEGIN:VEVENT\nSUMMARY:${title}\nDTSTART:${start}\nDTEND:${end}\n${extra}\nEND:VEVENT`;
const ics = (...events: string[]) => `BEGIN:VCALENDAR\n${events.join("\n")}\nEND:VCALENDAR`;
type Item = ApiComponents["ScheduleItemDTO"];
const existing: Item = { id: "existing", userId: "user-a", title: "已有安排", notes: "", startAt: "2026-12-05T01:15:00Z", endAt: "2026-12-05T01:45:00Z", category: "routine", cognitiveLoad: "medium", flexibility: "hard_locked", status: "planned", durationMinutes: 30, reminderMinutes: 10, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
let cache: QueryClient;
let writes: ApiComponents["CreateScheduleItemRequest"][];
let calendar: Item[];
let onPost: ((request: Request) => Promise<Response>) | undefined;
let onGet: ((request: Request) => Promise<Response>) | undefined;

function Location() { return <output aria-label="当前位置">{useLocation().pathname}</output>; }
function mount() {
  cache = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(<QueryClientProvider client={cache}><MemoryRouter initialEntries={["/integrations"]}><IntegrationsPage /><Location /></MemoryRouter></QueryClientProvider>);
}
async function preview(text: string) {
  await userEvent.setup().click(screen.getByRole("button", { name: /ICS 日历/ }));
  fireEvent.change(screen.getByLabelText("导入日历或协同消息"), { target: { value: text } });
  await userEvent.setup().click(screen.getByRole("button", { name: "解析 ICS 文本" }));
}
function deferred<T>() { let resolve!: (value: T) => void; const promise = new Promise<T>(done => { resolve = done; }); return { promise, resolve }; }

beforeEach(() => {
  localStorage.clear(); calendar = []; writes = []; onPost = undefined; onGet = undefined;
  useAuthStore.getState().setSession("access-a", { id: "user-a", displayName: "测试用户", email: "test@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" });
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.includes("/schedule/items")) {
      if (request.method === "POST") {
        const body = await request.clone().json(); writes.push(body);
        return onPost ? onPost(request) : json({ item: { ...existing, ...body, id: `saved-${writes.length}` } });
      }
      return onGet ? onGet(request) : json({ items: calendar });
    }
    return json({ ok: true, dbStatus: "up", version: "test" });
  }));
});
afterEach(() => { cleanup(); cache?.clear(); vi.unstubAllGlobals(); vi.restoreAllMocks(); useAuthStore.getState().clearSession(); });

describe("pasted ICS import", () => {
  it("keeps natural text as a local draft and hands it to the real microtask entry", async () => {
    mount(); const user = userEvent.setup();
    fireEvent.change(screen.getByLabelText("导入日历或协同消息"), { target: { value: "明天整理材料" } });
    expect(screen.queryByRole("button", { name: /智能解析/ })).toBeNull();
    expect(screen.queryByRole("button", { name: /配置凭据/ })).toBeNull();
    expect(screen.getByText(/消息与笔记可保存为草稿/)).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "保存本机草稿" }));
    await user.click(screen.getByRole("button", { name: "手动录入为微任务" }));
    expect(JSON.parse(localStorage.getItem(localWorkspaceKey("user-a"))!).drafts).toMatchObject({ integration: "明天整理材料", microtask: "明天整理材料" });
    expect(screen.getByLabelText("当前位置").textContent).toBe("/microtask-entry");
    expect(writes).toHaveLength(0);
  });

  it("previews real counts, local times, duplicates, overlap warnings and invalid events without writing", async () => {
    calendar = [existing]; mount();
    await preview(ics(event("阅读"), event("阅读"), event("讨论", "20261205T013000Z", "20261205T023000Z"), event("每周安排", undefined, undefined, "RRULE:FREQ=WEEKLY")));
    expect(await screen.findByText("已解析 4 条日程")).toBeTruthy();
    expect(screen.getByText("可导入 2 条")).toBeTruthy();
    expect(screen.getByText("重复 1 条")).toBeTruthy();
    expect(screen.getByText("错误 1 条")).toBeTruthy();
    expect(screen.getAllByText(/2026-12-05 09:00/).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/时段重叠预警：.*已有安排/).length).toBeGreaterThan(0);
    expect(screen.getByText(/包含重复规则，请先在来源日历中展开/)).toBeTruthy();
    const duplicates = screen.getAllByRole("checkbox", { name: "选择阅读" });
    expect(duplicates[0]).toBeChecked(); expect(duplicates[1]).toBeDisabled();
    expect(screen.getByRole("checkbox", { name: "选择每周安排" })).toBeDisabled();
    expect(writes).toHaveLength(0);
  });

  it("marks an existing exact duplicate as unselectable and imports only explicitly selected rows", async () => {
    calendar = [{ ...existing, title: "已有原文", startAt: "2026-12-05T01:00:00Z", endAt: "2026-12-05T02:00:00Z" }];
    mount(); const user = userEvent.setup();
    await preview(ics(event("已有原文"), event("保留", "20261205T030000Z", "20261205T040000Z"), event("不选", "20261205T050000Z", "20261205T060000Z")));
    expect(await screen.findByRole("checkbox", { name: "选择已有原文" })).toBeDisabled();
    await user.click(screen.getByRole("checkbox", { name: "选择不选" }));
    expect(writes).toHaveLength(0);
    await user.click(screen.getByRole("button", { name: /确认导入选中日程/ }));
    expect(await screen.findByText(/已成功导入 1 条/)).toBeTruthy();
    expect(writes).toEqual([expect.objectContaining({ title: "保留", startAt: "2026-12-05T03:00:00.000Z", allowOverlap: false })]);
    expect(screen.getByRole("checkbox", { name: "选择保留" })).toBeDisabled();
  });

  it("retains known failures for retry without resubmitting successful rows", async () => {
    onPost = async () => writes.length === 2 ? json({ type: "urn:test:conflict", code: "CONFLICT_SCHEDULE_OVERLAP", title: "Conflict", status: 409, detail: "时段已被占用" }, 409) : json({ item: { ...existing, id: `saved-${writes.length}` } });
    mount(); await preview(ics(event("成功"), event("失败", "20261205T030000Z", "20261205T040000Z")));
    await userEvent.setup().click(await screen.findByRole("button", { name: /确认导入选中日程/ }));
    expect(await screen.findByText(/1 条导入失败/)).toBeTruthy();
    expect(screen.getByText("时段已被占用")).toBeTruthy();
    await userEvent.setup().click(screen.getByRole("button", { name: /重试失败条目/ }));
    expect(await screen.findByText(/已成功导入 2 条/)).toBeTruthy();
    expect(writes.map(item => item.title)).toEqual(["成功", "失败", "失败"]);
    expect(screen.getByLabelText("导入日历或协同消息")).toBeDisabled();
    expect(screen.getByRole("button", { name: "解析 ICS 文本" })).toBeDisabled();
  });

  it("stops the batch and blocks blind retry after an unknown network result", async () => {
    const keys: (string|null)[] = [];
    onPost = async request => {
      keys.push(request.headers.get("Idempotency-Key"));
      if (keys.length === 1) throw new TypeError("response lost");
      return json({item:existing});
    };
    mount(); await preview(ics(event("结果未知"), event("尚未提交", "20261205T030000Z", "20261205T040000Z")));
    await userEvent.setup().click(await screen.findByRole("button", { name: /确认导入选中日程/ }));
    expect(await screen.findByText(/结果未确认。单独重试/)).toBeTruthy();
    expect(keys[0]).toBeTruthy();
    expect(writes.map(item => item.title)).toEqual(["结果未知"]);
    expect(screen.getByRole("button", { name: /确认导入选中日程/ })).toBeDisabled();
    expect(screen.getByRole("button", { name: "解析 ICS 文本" })).toBeDisabled();
    expect(screen.getByRole("checkbox", { name: "选择结果未知" })).toBeDisabled();
    await userEvent.setup().click(screen.getByRole("button",{name:/单独重试.*结果未知/}));
    expect(await screen.findByText(/已成功导入 1 条/)).toBeTruthy();
    expect(keys).toEqual([keys[0],keys[0]]);
    expect(writes).toEqual([writes[0],writes[0]]);
    await userEvent.setup().click(screen.getByRole("button",{name:/确认导入选中日程/}));
    expect(await screen.findByText(/已成功导入 2 条/)).toBeTruthy();
    expect(keys[2]).not.toBe(keys[0]);
  });

  it("invalidates an old preview immediately when text or source changes", async () => {
    mount(); await preview(ics(event("旧预览")));
    expect(await screen.findByRole("checkbox", { name: "选择旧预览" })).toBeTruthy();
    fireEvent.change(screen.getByLabelText("导入日历或协同消息"), { target: { value: ics(event("新原文")) } });
    expect(screen.queryByRole("checkbox", { name: "选择旧预览" })).toBeNull();
    expect(screen.queryByRole("button", { name: /确认导入选中日程/ })).toBeNull();
    await userEvent.setup().click(screen.getByRole("button", { name: "解析 ICS 文本" }));
    expect(await screen.findByRole("checkbox", { name: "选择新原文" })).toBeTruthy();
    await userEvent.setup().click(screen.getByRole("button", { name: /Outlook 邀请/ }));
    expect(screen.queryByRole("checkbox", { name: "选择新原文" })).toBeNull();
    expect(writes).toHaveLength(0);
  });

  it("discards a late duplicate lookup after the source changes", async () => {
    const lookup = deferred<Response>(); onGet = async () => lookup.promise;
    mount(); await preview(ics(event("迟到预览")));
    await userEvent.setup().click(screen.getByRole("button", { name: /即时随笔/ }));
    await act(async () => { lookup.resolve(json({ items: [] })); await lookup.promise; });
    expect(screen.queryByRole("checkbox", { name: "选择迟到预览" })).toBeNull();
    expect(screen.queryByRole("button", { name: /确认导入选中日程/ })).toBeNull();
  });

  it.each(["another-user", "user-a"])("stops late writes when the session changes to %s", async nextId => {
    const saved = deferred<Response>(); onPost = async () => saved.promise;
    mount(); await preview(ics(event("上一会话一"), event("上一会话二", "20261205T030000Z", "20261205T040000Z")));
    await userEvent.setup().click(await screen.findByRole("button", { name: /确认导入选中日程/ }));
    await waitFor(() => expect(writes).toHaveLength(1));
    act(() => { const state = useAuthStore.getState(); state.setSession("new-login-token", { ...state.user!, id: nextId }); });
    await act(async () => { saved.resolve(json({ item: existing })); await saved.promise; });
    expect(writes).toHaveLength(1);
    expect(screen.queryByText(/已成功导入/)).toBeNull();
    expect(screen.queryByRole("checkbox", { name: "选择上一会话一" })).toBeNull();
    expect(screen.getByLabelText("导入日历或协同消息")).toHaveValue("");
  });

  it("shows malformed ICS errors without issuing writes or claiming success", async () => {
    mount(); await preview("BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:不完整");
    expect(await screen.findByRole("alert")).toHaveTextContent("缺少 END:VEVENT");
    expect(screen.queryByRole("button", { name: /确认导入选中日程/ })).toBeNull();
    expect(writes).toHaveLength(0);
  });

  it("requires a successful calendar lookup before confirmation and lets the user retry parsing", async () => {
    onGet = async () => json({ code: "FORBIDDEN", title: "Forbidden", status: 403 }, 403);
    mount(); await preview(ics(event("未核对")));
    expect(await screen.findByRole("alert")).toHaveTextContent("没有执行此操作的权限");
    expect(screen.queryByRole("button", { name: /确认导入选中日程/ })).toBeNull();
    onGet = undefined; await userEvent.setup().click(screen.getByRole("button", { name: "解析 ICS 文本" }));
    expect(await screen.findByRole("checkbox", { name: "选择未核对" })).toBeTruthy();
  });

  it("rejects an incomplete calendar response instead of claiming the duplicate check succeeded", async () => {
    onGet = async () => json({});
    mount(); await preview(ics(event("未取得核对数据")));
    expect(await screen.findByRole("alert")).toHaveTextContent("服务端未返回日程清单");
    expect(screen.queryByRole("button", { name: /确认导入选中日程/ })).toBeNull();
    expect(writes).toHaveLength(0);
  });

  it("uses the guest read-only response for confirmation with zero real network requests", async () => {
    useAuthStore.getState().enterGuestPreview(); mount();
    await preview(ics(event("游客原文")));
    await userEvent.setup().click(await screen.findByRole("button", { name: /确认导入选中日程/ }));
    expect(await screen.findByText(/游客预览模式为只读体验/)).toBeTruthy();
    expect(screen.queryByText(/已成功导入 1 条/)).toBeNull();
    expect(fetch).not.toHaveBeenCalled();
  });

  it("submits selected rows sequentially and ignores another confirm while the first is pending", async () => {
    const first = deferred<Response>(); onPost = async () => writes.length === 1 ? first.promise : json({ item: { ...existing, id: "second" } });
    mount(); await preview(ics(event("顺序一"), event("顺序二", "20261205T030000Z", "20261205T040000Z")));
    const confirm = await screen.findByRole("button", { name: /确认导入选中日程/ });
    fireEvent.click(confirm); fireEvent.click(confirm);
    await waitFor(() => expect(writes).toHaveLength(1));
    expect(confirm).toBeDisabled();
    await act(async () => { first.resolve(json({ item: { ...existing, id: "first" } })); await first.promise; });
    expect(await screen.findByText(/已成功导入 2 条/)).toBeTruthy();
    expect(writes.map(item => item.title)).toEqual(["顺序一", "顺序二"]);
  });

  it("treats a successful HTTP response without a saved item confirmation as unknown", async () => {
    onPost = async () => json({});
    mount(); await preview(ics(event("缺少确认"), event("尚未保存", "20261205T030000Z", "20261205T040000Z")));
    await userEvent.setup().click(await screen.findByRole("button", { name: /确认导入选中日程/ }));
    expect(await screen.findByText(/结果未确认。单独重试/)).toBeTruthy();
    expect(writes).toHaveLength(1);
    expect(screen.getByRole("button", { name: /确认导入选中日程/ })).toBeDisabled();
  });

  it("checks widely separated imported intervals within the API's 62-day query limit", async () => {
    const ranges: { from: string; to: string }[] = [];
    onGet = async request => { const url = new URL(request.url); ranges.push({ from: url.searchParams.get("from")!, to: url.searchParams.get("to")! }); return json({ items: [] }); };
    mount(); await preview(ics(event("十二月"), event("长日程", "20270101T010000Z", "20270501T020000Z"), event("六月", "20270605T010000Z", "20270605T020000Z")));
    expect(await screen.findByText("已解析 3 条日程")).toBeTruthy();
    expect(ranges.length).toBeGreaterThan(1);
    expect(ranges.every(range => Date.parse(range.to) - Date.parse(range.from) <= 62 * 86_400_000)).toBe(true);
    expect(ranges.some(range => Date.parse(range.from) <= Date.parse("2027-06-05T01:00:00Z") && Date.parse(range.to) >= Date.parse("2027-06-05T02:00:00Z"))).toBe(true);
    expect(writes).toHaveLength(0);
  });

  it("projects UTC, TZID and floating ICS times into the account timezone", async () => {
    mount(); await preview(ics(event("UTC 时间"), "BEGIN:VEVENT\nSUMMARY:巴黎时间\nDTSTART;TZID=Europe/Paris:20261205T110000\nDTEND;TZID=Europe/Paris:20261205T120000\nEND:VEVENT", event("本地时间", "20261205T130000", "20261205T140000")));
    expect(await screen.findByRole("checkbox", { name: "选择本地时间" })).toBeTruthy();
    expect(screen.getAllByText(/2026-12-05 09:00/).length).toBeGreaterThan(0);
    expect(screen.getByText(/2026-12-05 18:00/)).toBeTruthy();
    expect(screen.getByText(/2026-12-05 13:00/)).toBeTruthy();
  });
});
