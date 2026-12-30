import { act, cleanup, configure, render, screen, waitFor, within } from "@testing-library/react";
import { onlineManager } from "@tanstack/react-query";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { App } from "./App";
import { useAuthStore } from "@/stores/auth-store";

const connect = vi.hoisted(() => vi.fn());
const download = vi.hoisted(() => vi.fn());
vi.mock("@/features/legacy/local-data", async importOriginal => ({ ...await importOriginal<typeof import("@/features/legacy/local-data")>(), downloadText: download }));
// Lazy-route transforms can exceed the DOM library's 1s default in the full suite.
configure({ asyncUtilTimeout: 5_000 });
vi.setConfig({ testTimeout: 15_000 });
vi.mock("@/api/ws", () => ({ ShixuWsClient: class { connect = connect; disconnect() {} } }));
let fetcher: ReturnType<typeof vi.fn>;
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date("2026-11-30T01:30:00Z"));
  useAuthStore.getState().clearSession(); sessionStorage.clear(); connect.mockClear(); download.mockClear();
  window.history.replaceState({}, "", "/login"); vi.stubGlobal("scrollTo", vi.fn());
  fetcher = vi.fn().mockRejectedValue(new Error("Unexpected real network request")); vi.stubGlobal("fetch", fetcher);
});
afterEach(() => { cleanup(); useAuthStore.getState().clearSession(); vi.useRealTimers(); vi.unstubAllGlobals(); });
async function enter(path = "/login") {
  window.history.replaceState({}, "", path); render(<App />); const user = userEvent.setup();
  await user.click(await screen.findByRole("button", { name: "以游客身份预览" }));
  await waitFor(() => expect(useAuthStore.getState().status).toBe("guest"));
  await screen.findByText("示例日程和精力数据只读，随手记仅存本机。", {}, { timeout: 5_000 });
  return user;
}

it("exports local profile samples and audits the guest session without fetch or WebSocket", async () => {
  const user = await enter("/profile");
  expect(await screen.findByRole("img", { name: "近 7 天精力" })).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "导出周报" }));
  await waitFor(() => expect(download).toHaveBeenCalledTimes(1));
  expect(JSON.parse(download.mock.calls[0][1])).toMatchObject({ format: "shixu-weekly-review", demo: true });
  await user.click(screen.getByRole("button", { name: "导出账户数据" }));
  await waitFor(() => expect(download).toHaveBeenCalledTimes(2));
  expect(JSON.parse(download.mock.calls[1][1])).toMatchObject({ format: "shixu-account-data", demo: true, scope: { moodEntries: "all_pages" } });
  await user.click(screen.getByRole("button", { name: "登录设备" }));
  const dialog = await screen.findByRole("dialog", { name: "登录设备" });
  expect((await within(dialog).findAllByText("当前演示会话")).length).toBeGreaterThan(0);
  expect(within(dialog).queryByRole("button", { name: /^停止此设备续期/ })).toBeNull();
  expect(fetcher).not.toHaveBeenCalled(); expect(connect).not.toHaveBeenCalled();
});

it("enters focus from the glass login card with no fetch or WebSocket and keeps all navigation", async () => {
  await enter(); expect(window.location.pathname).toBe("/focus");
  expect(await screen.findByText("示例日程和精力数据只读，随手记仅存本机。")).toBeTruthy(); expect(await screen.findByRole("heading", { name: "演示 · 深度专注" })).toBeTruthy();
  expect(screen.getByText("游客")).toBeTruthy();
  expect(screen.getByRole("button", { name: "登录或注册" })).toBeTruthy(); expect(screen.getByRole("button", { name: "退出预览" })).toBeTruthy();
  expect(screen.getByRole("navigation", { name: "主导航" }).querySelectorAll("a")).toHaveLength(9);
  expect(screen.getByRole("navigation", { name: "移动端导航" }).querySelectorAll("a")).toHaveLength(5);
  expect(screen.getAllByText("回放测试源").length).toBeGreaterThan(0); expect(screen.queryByText("穿戴实时")).toBeNull();
  expect(fetcher).not.toHaveBeenCalled(); expect(connect).not.toHaveBeenCalled();
});

it("can enter and browse local samples when the browser is offline", async () => {
  const online = vi.spyOn(navigator, "onLine", "get").mockReturnValue(false); onlineManager.setOnline(false);
  try {
    await enter(); expect(await screen.findByRole("heading", { name: "演示 · 深度专注" })).toBeTruthy();
    expect(screen.getByText("游客")).toBeTruthy(); expect(fetcher).not.toHaveBeenCalled();
  } finally { online.mockRestore(); onlineManager.setOnline(true); }
});

it("renders energy, calendar and all three team privacy projections through the same local boundary", async () => {
  const user = await enter(); const nav = screen.getByRole("navigation", { name: "主导航" });
  await user.click(within(nav).getByRole("link", { name: "精力与心情" }));
  expect(await screen.findByRole("heading", { name: "精力与心情" }, { timeout: 5_000 })).toBeTruthy(); expect(await screen.findByText(/游客预览演示样本，登录后/)).toBeTruthy();
  await user.click(within(nav).getByRole("link", { name: "智能日历" })); expect(await screen.findByRole("button", { name: "日视图" })).toBeTruthy();
  expect(await screen.findAllByText("演示 · 深度专注")).not.toHaveLength(0);
  for (const name of ["周视图", "月视图", "甘特视图", "日视图"]) await user.click(screen.getByRole("button", { name }));
  await user.click(within(nav).getByRole("link", { name: "团队" })); expect(await screen.findByRole("heading", { name: /演示工作区/ })).toBeTruthy();
  for (const label of ["仅忙闲", "忙闲与精力等级", "共享日程标题"]) expect((await screen.findAllByText(label)).length).toBeGreaterThan(0);
  expect(fetcher).not.toHaveBeenCalled(); expect(connect).not.toHaveBeenCalled();
});

it("browses review periods and replay trends through the local guest boundary without fetch or WebSocket", async () => {
  const user = await enter("/review");
  expect(await screen.findByRole("heading", { name: "智能复盘" })).toBeTruthy();
  expect(await screen.findByText("平均精力")).toBeTruthy();
  expect(await screen.findByRole("heading", { name: "周期精力走势" })).toBeTruthy();
  expect((await screen.findAllByText(/回放测试/)).length).toBeGreaterThan(0);
  expect(screen.queryByText("穿戴实时")).toBeNull();
  await user.click(screen.getByRole("button", { name: "月复盘" }));
  expect(await screen.findByRole("button", { name: "当前月" })).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "上个周期" }));
  await user.click(screen.getByRole("button", { name: "下个周期" }));
  await user.click(screen.getByRole("button", { name: "周复盘" }));
  expect(await screen.findByRole("button", { name: "当前周" })).toBeTruthy();
  expect(fetcher).not.toHaveBeenCalled(); expect(connect).not.toHaveBeenCalled();
});

it("previews planning and mood samples and rejects their writes without fetch or WebSocket", async () => {
  const user = await enter("/microtasks");
  expect(await screen.findByRole("button", { name: "查看微任务：演示 · 整理阅读清单" })).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "完成微任务：演示 · 整理阅读清单" }));
  expect((await screen.findAllByText(/游客预览模式为只读体验，登录正式账号后可保存/)).length).toBeGreaterThan(0);
  expect(screen.getByRole("button", { name: "完成微任务：演示 · 整理阅读清单" })).toBeTruthy();
  act(() => { window.history.pushState({}, "", "/goals"); window.dispatchEvent(new PopStateEvent("popstate")); });
  expect(await screen.findByText("演示 · 准备周末阅读")).toBeTruthy();
  expect(screen.queryByText(/发现.*旧本机/)).toBeNull();
  act(() => { window.history.pushState({}, "", "/energy"); window.dispatchEvent(new PopStateEvent("popstate")); });
  expect(await screen.findByText(/游客预览演示样本：准备投入一段安静的阅读/)).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "记录打卡" }));
  expect((await screen.findAllByText(/游客预览模式为只读体验，登录正式账号后可保存/)).length).toBeGreaterThan(0);
  expect(screen.queryByText(/已云端同步 · 仅本人可见/)).toBeNull();
  expect(fetcher).not.toHaveBeenCalled(); expect(connect).not.toHaveBeenCalled();
});

it("keeps guest focus local and blocks preference writes while previewing dark appearance", async () => {
  const user = await enter(); await user.click(await screen.findByRole("button", { name: "开始专注" }));
  expect(await screen.findByText(/本次预览仅作本地计时，不会更改日程或云端记录。/)).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "暂停专注" }));
  expect(fetcher).not.toHaveBeenCalled();
  await user.click(screen.getByRole("button", { name: "设置" }));
  await user.click(await screen.findByRole("button", { name: "深色模式" }));
  expect(document.documentElement.classList.contains("dark")).toBe(true);
  expect(screen.getByText("登录后即可保存更改，并在其他设备继续使用。")).toBeTruthy();
  await user.click(screen.getByRole("button", { name: "保存设置" }));
  expect((await screen.findAllByText(/游客预览模式为只读体验，登录正式账号后可保存/)).length).toBeGreaterThan(0);
  await user.keyboard("{Escape}"); await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  expect(useAuthStore.getState().themeMode).toBe("dark"); expect(document.documentElement.classList.contains("dark")).toBe(true);
  expect(fetcher).not.toHaveBeenCalled();
});

it("opens a dismissible real-account modal and clears guest identity, storage and sample cache after login", async () => {
  const user = await enter(); await screen.findByRole("heading", { name: "演示 · 深度专注" });
  await user.click(screen.getByRole("button", { name: "登录或注册" }));
  let dialog = await screen.findByRole("dialog", { name: "登录正式账号" }); expect(within(dialog).queryByRole("button", { name: "以游客身份预览" })).toBeNull();
  await user.keyboard("{Escape}"); await waitFor(() => expect(screen.queryByRole("dialog", { name: "登录正式账号" })).toBeNull()); expect(window.location.pathname).toBe("/focus");
  await user.click(screen.getByRole("button", { name: "登录正式账号" })); dialog = await screen.findByRole("dialog", { name: "登录正式账号" });
  const realUser = { id: "actual-user", displayName: "正式账户", email: "real@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: "2026-11-30T00:00:00Z", updatedAt: "2026-11-30T00:00:00Z" };
  fetcher.mockImplementation(async (request: Request) => {
    const path = new URL(request.url).pathname;
    if (path.endsWith("/energy/today")) return new Response(JSON.stringify({ detail: "正式账号暂无可用精力数据" }), { status: 503, headers: { "Content-Type": "application/json" } });
    const data = path.endsWith("/auth/login") ? { accessToken: "actual-token", refreshToken: "not-stored", expiresInSeconds: 900, user: realUser } : path.endsWith("/schedule/items") ? { items: [], baselineLocalDay: "2026-11-30", baselineVersion: "actual" } : path.endsWith("/rescue/history") ? { snapshots: [] } : { ok: true };
    return new Response(JSON.stringify(data), { headers: { "Content-Type": "application/json" } });
  });
  await user.type(within(dialog).getByLabelText("邮箱地址"), realUser.email); await user.type(within(dialog).getByLabelText("密码", { exact: true }), "Valid-Password-1");
  await user.click(within(dialog).getByRole("button", { name: "登录并进入工作台" }));
  await waitFor(() => expect(useAuthStore.getState().user?.id).toBe("actual-user"));
  expect(sessionStorage.getItem("shixu:guest-preview")).toBeNull(); expect(screen.queryByText("示例日程和精力数据只读，随手记仅存本机。")).toBeNull();
  await waitFor(() => expect(screen.queryByText("演示 · 深度专注")).toBeNull());
  expect(await screen.findByRole("link", { name: /去安排第一段专注/ })).toBeTruthy();
  expect(fetcher.mock.calls.some(([request]) => (request as Request).headers.get("Authorization") === "Bearer actual-token")).toBe(true);
});

it("restores a guest reload without refresh and lets Esc dismiss direct auth routes", async () => {
  sessionStorage.setItem("shixu:guest-preview", "1"); useAuthStore.setState({ status: "unknown", user: null }); window.history.replaceState({}, "", "/focus"); render(<App />);
  expect(await screen.findByText("示例日程和精力数据只读，随手记仅存本机。")).toBeTruthy(); expect(fetcher).not.toHaveBeenCalled();
  act(() => { window.history.pushState({ usr: { from: "/calendar?view=week" } }, "", "/register"); window.dispatchEvent(new PopStateEvent("popstate")); });
  await screen.findByRole("dialog", { name: "登录正式账号" }); await userEvent.setup().keyboard("{Escape}");
  await waitFor(() => expect(window.location.pathname).toBe("/calendar")); expect(window.location.search).toBe("?view=week"); expect(useAuthStore.getState().status).toBe("guest");
});

it("discards a late successful login after the visitor cancels it and exits preview", async () => {
  const user = await enter();
  await user.click(screen.getByRole("button", { name: "登录或注册" }));
  const dialog = await screen.findByRole("dialog", { name: "登录正式账号" });
  let complete!: (response: Response) => void;
  fetcher.mockImplementation(() => new Promise<Response>(resolve => { complete = resolve; }));
  await user.type(within(dialog).getByLabelText("邮箱地址"), "late@example.com");
  await user.type(within(dialog).getByLabelText("密码", { exact: true }), "Valid-Password-1");
  await user.click(within(dialog).getByRole("button", { name: "登录并进入工作台" }));
  await waitFor(() => expect(complete).toBeTypeOf("function"));
  await user.keyboard("{Escape}"); await waitFor(() => expect(screen.queryByRole("dialog", { name: "登录正式账号" })).toBeNull());
  await user.click(screen.getByRole("button", { name: "退出预览" }));
  await act(async () => {
    complete(new Response(JSON.stringify({ accessToken: "late-token", user: { id: "late-user", email: "late@example.com", displayName: "迟到账号", timezone: "Asia/Shanghai", themeMode: "dark" } }), { headers: { "Content-Type": "application/json" } }));
  });
  expect(useAuthStore.getState()).toMatchObject({ status: "unauthenticated", accessToken: null, user: null });
  expect(window.location.pathname).toBe("/login"); expect(sessionStorage.getItem("shixu:guest-preview")).toBeNull();
  expect(fetcher).toHaveBeenCalledTimes(1); expect(connect).not.toHaveBeenCalled();
});

it("preserves a safe deep link when entering guest preview and exits to a clean login screen", async () => {
  const user = await enter("/calendar?view=week"); await waitFor(() => expect(window.location.pathname).toBe("/calendar")); expect(window.location.search).toBe("?view=week");
  await user.click(screen.getByRole("button", { name: "退出预览" }));
  expect(await screen.findByRole("button", { name: "以游客身份预览" })).toBeTruthy(); expect(window.location.pathname).toBe("/login");
  expect(useAuthStore.getState()).toMatchObject({ status: "unauthenticated", user: null, accessToken: null }); expect(sessionStorage.getItem("shixu:guest-preview")).toBeNull();
  expect(screen.queryByText("示例日程和精力数据只读，随手记仅存本机。")).toBeNull(); expect(fetcher).not.toHaveBeenCalled();
});

it("keeps a guest calendar draft through account sign-in without submitting it", async () => {
  const user = await enter("/calendar?new=1");
  const field = await screen.findByLabelText("日程标题");
  await user.type(field, "校对周报");
  await user.click(screen.getByRole("button", { name: "登录后保存" }));
  const dialog = await screen.findByRole("dialog", { name: "登录正式账号" });
  const account = { id: "draft-owner", displayName: "日程测试", email: "draft@example.com", timezone: "Asia/Shanghai", themeMode: "light" };
  fetcher.mockImplementation(async (request: Request) => {
    const path = new URL(request.url).pathname;
    const result = path.endsWith("/auth/login") ? { user: account, accessToken: "fixture" }
      : path.endsWith("/schedule/items") ? { items: [], baselineLocalDay: "2026-11-30", baselineVersion: "current" }
      : path.endsWith("/rescue/history") ? { snapshots: [] } : {};
    return new Response(JSON.stringify(result), { status: path.endsWith("/energy/today") ? 503 : 200, headers: { "Content-Type": "application/json" } });
  });
  await user.type(within(dialog).getByLabelText("邮箱地址"), account.email);
  await user.type(within(dialog).getByLabelText("密码", { exact: true }), "Valid-Password-1");
  await user.click(within(dialog).getByRole("button", { name: "登录并进入工作台" }));
  await screen.findByText(/已恢复预览时填写的草稿/);
  expect((screen.getByLabelText("日程标题") as HTMLTextAreaElement).value).toBe("校对周报");
  expect(fetcher.mock.calls.some(([request]) => request.method === "POST" && request.url.endsWith("/schedule/items"))).toBe(false);
});

it("游客新建目标取消登录不丢输入，登录后仅恢复草稿", async () => {
  const user=await enter("/goals?panel=new");
  const title=await screen.findByLabelText("目标名称");
  await user.type(title,"期末复习");
  await user.type(screen.getByLabelText("执行步骤（每行一项）"),"核对笔记");
  const login=screen.getByRole("button",{name:"登录后保存"});
  await user.click(login);
  await screen.findByRole("dialog",{name:"登录正式账号"});
  await user.keyboard("{Escape}");
  await waitFor(()=>expect(screen.queryByRole("dialog",{name:"登录正式账号"})).toBeNull());
  expect((title as HTMLInputElement).value).toBe("期末复习");
  await user.click(login);
  const dialog=await screen.findByRole("dialog",{name:"登录正式账号"});
  const account={id:"goal-owner",displayName:"测试",email:"owner@example.com",timezone:"Asia/Shanghai",themeMode:"light"};
  fetcher.mockImplementation(async (request:Request)=>{
    const path=new URL(request.url).pathname;
    if (path.endsWith("/review/summary")) return Response.json({status:503,detail:"统计暂不可用"},{status:503});
    return Response.json(path.endsWith("/auth/login")?{user:account,accessToken:"fixture"}:{items:[]});
  });
  await user.type(within(dialog).getByLabelText("邮箱地址"),account.email);
  await user.type(within(dialog).getByLabelText("密码",{exact:true}),"Valid-Password-1");
  await user.click(within(dialog).getByRole("button",{name:"登录并进入工作台"}));
  await screen.findByText(/已恢复预览时填写的目标/);
  expect((screen.getByLabelText("目标名称") as HTMLInputElement).value).toBe("期末复习");
  expect((screen.getByLabelText("执行步骤（每行一项）") as HTMLTextAreaElement).value).toBe("核对笔记");
  expect(fetcher.mock.calls.some(([r])=>r.method==="POST" && r.url.endsWith("/goals"))).toBe(false);
});
