import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { AssistantModal } from "./assistant-modal";
import { startRecording } from "@/features/capture/media-utils";

vi.mock("@/features/capture/media-utils", async original => ({ ...await original<typeof import("@/features/capture/media-utils")>(), startRecording: vi.fn(), blobBase64: vi.fn(async () => "YXVkaW8="), imageAttachment: vi.fn(async () => ({ kind: "image", mimeType: "image/jpeg", dataBase64: "anBlZw==" })) }));

const profile = { id: "owner", displayName: "用户", email: "ai@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
let cache: QueryClient, enabled: boolean, writes: string[];
const message = (id: string, role: "user" | "assistant", content: string) => ({ id, sessionId: "session-1", role, content, transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: new Date().toISOString() });
beforeEach(() => {
  enabled = true; writes = []; useAuthStore.getState().setSession("token", profile);
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname;
    if (request.method !== "GET") writes.push(path);
    if (path.endsWith("capabilities")) return Response.json({ enabled, provider: enabled ? "gemini" : "disabled", supportsText: enabled, supportsImage: true, supportsAudio: false, supportedAudioMimeTypes: [], configSource: enabled ? "system_default" : "none" });
    if (path.endsWith("/preferences")) return Response.json({ schedulingHabits: [], voiceAutoSend: false, updatedAt: "0001-01-01T00:00:00Z" });
    if (path.endsWith("/sessions")) return Response.json({ items: [{ id: "session-1", title: "原有对话", createdAt: profile.createdAt, updatedAt: profile.updatedAt }] });
    if (path.endsWith("/messages/stream") && request.method === "POST") return new Response(`event: done\ndata: ${JSON.stringify({ type: "done", payload: { response: { userMessage: message("u", "user", "今天做什么"), assistantMessage: message("a", "assistant", "先查看已保存的精力信息。"), toolTraces: [], actionProposals: [] } } })}\n\n`, { headers: { "Content-Type": "text/event-stream" } });
    if (path.endsWith("/messages")) return Response.json({ items: [message("history", "assistant", "这是跨端保存的历史")] });
    return Response.json({ items: [], configSource: "none", systemDefaultAvailable: false });
  }));
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });
function mount() { cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); return render(<QueryClientProvider client={cache}><MemoryRouter><AssistantModal open onOpenChange={() => {}} /></MemoryRouter></QueryClientProvider>); }
it("keeps the selected conversation and unsent draft when remote activity reorders sessions", async () => {
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.type(screen.getByLabelText("给调度助手的消息"), "这段草稿尚未发送");
  act(() => cache.setQueryData(["assistant", profile.id, useAuthStore.getState().sessionEpoch, "sessions"], {items:[{id:"remote-session",title:"另一端的新对话"},{id:"session-1",title:"原有对话"}]}));
  await userEvent.click(screen.getByRole("button", { name: "选择对话" }));
  await screen.findByRole("menuitemradio", { name: /另一端的新对话/ });
  expect(screen.getByRole("menuitemradio", { name: /原有对话/ }).getAttribute("aria-checked")).toBe("true");
  expect((screen.getByLabelText("给调度助手的消息") as HTMLTextAreaElement).value).toBe("这段草稿尚未发送");
});
it("loads history and sends a conversational turn without creating a schedule", async () => {
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.type(screen.getByLabelText("给调度助手的消息"), "今天做什么");
  await userEvent.click(screen.getByRole("button", { name: "发送" }));
  await screen.findByText("先查看已保存的精力信息。");
  expect(writes).toEqual(["/api/v1/assistant/sessions/session-1/messages/stream"]);
});
it("guides unconfigured users to API settings and keeps manual scheduling available", async () => {
  enabled = false; mount(); await screen.findByRole("heading", { name: "两步，开始聊安排" });
  await userEvent.click(screen.getByText("高级选项"));
  expect(screen.getByRole("button", { name: "配置 AI API" })).toBeDefined();
  await userEvent.click(screen.getByRole("button", { name: "添加内容" }));
  expect(screen.getByRole("menuitem", { name: "手动新建日程" })).toBeDefined();
  expect((screen.getByRole("button", { name: "发送" }) as HTMLButtonElement).disabled).toBe(true);
});
it("switches a saved model directly from the lightweight menu", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/providers") && request.method === "GET" ? Response.json({ items: [{ id: "model-1", name: "个人 Gemini", supportsVision: true, supportsAudio: true, isActive: false }], configSource: "system_default", systemDefaultAvailable: true }) : original(request)));
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.click(screen.getByRole("button", { name: "AI API 设置" }));
  expect(screen.queryByRole("dialog", { name: "AI 助手设置" })).toBeNull();
  await userEvent.click(await screen.findByRole("menuitemradio", { name: /个人 Gemini/ }));
  await waitFor(() => expect(writes).toContain("/api/v1/assistant/providers/model-1/activate"));
});
it("returns focus to the model pill after closing settings opened from its menu", async () => {
  mount(); await screen.findByText("这是跨端保存的历史");
  const trigger = screen.getByRole("button", { name: "AI API 设置" });
  await userEvent.click(trigger);
  await userEvent.click(screen.getByRole("menuitem", { name: "管理全部 API 与习惯设置…" }));
  const dialog = await screen.findByRole("dialog", { name: "AI 助手设置" });
  const close = dialog.querySelector<HTMLButtonElement>('[aria-label="关闭"]')!;
  await userEvent.click(close);
  await waitFor(() => expect(document.activeElement).toBe(trigger));
});
it("renames a conversation inline and sends only the title", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let renameBody: unknown;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "PATCH" && request.url.endsWith("/sessions/session-1")) { renameBody = await request.json(); return Response.json({ id: "session-1", title: "新的安排", createdAt: profile.createdAt, updatedAt: profile.updatedAt }); }
    if (renameBody && request.method === "GET" && request.url.endsWith("/sessions")) return Response.json({ items: [{ id: "session-1", title: "新的安排", createdAt: profile.createdAt, updatedAt: profile.updatedAt }] });
    return original(request);
  }));
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.click(screen.getByRole("button", { name: "选择对话" }));
  await userEvent.click(screen.getByRole("button", { name: "重命名 原有对话" }));
  const input = screen.getByLabelText("对话标题");
  await userEvent.clear(input); await userEvent.type(input, "新的安排");
  await userEvent.click(screen.getByRole("button", { name: "保存标题" }));
  await waitFor(() => expect(renameBody).toEqual({ title: "新的安排" }));
  const renamed = await screen.findByRole("menuitemradio", { name: /新的安排/ });
  await waitFor(() => expect(document.activeElement).toBe(renamed));
  expect(screen.getByRole("button", { name: "选择对话" }).getAttribute("aria-expanded")).toBe("true");
  fireEvent.blur(renamed, { relatedTarget: null });
  expect(screen.getByRole("menuitemradio", { name: /新的安排/ })).toBeDefined();
});
it.each([true, false])("sends a completed recording automatically only when voiceAutoSend is %s", async autoSend => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/preferences")) return Response.json({ schedulingHabits: [], voiceAutoSend: autoSend, updatedAt: profile.updatedAt });
    if (request.url.endsWith("/capabilities")) return Response.json({ enabled: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav"], configSource: "system_default" });
    return original(request);
  }));
  let finish!: (value: Blob) => void;
  vi.mocked(startRecording).mockResolvedValue({ result: new Promise<Blob>(resolve => { finish = resolve; }), stop: () => finish(new Blob(["audio"], { type: "audio/wav" })), cancel: vi.fn() });
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.click(screen.getByRole("button", { name: "语音" }));
  await userEvent.click(await screen.findByRole("button", { name: /停止 · 0s/ }));
  if (autoSend) { await screen.findByText("先查看已保存的精力信息。"); expect(writes).toEqual(["/api/v1/assistant/sessions/session-1/messages/stream"]); }
  else { await screen.findByRole("button", { name: "移除附件 1" }); expect(writes).toHaveLength(0); }
});
it.each(["deleted", "preference-off"])("keeps a recording unsent when its context changes: %s", async change => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/preferences")) return Response.json({ schedulingHabits: [], voiceAutoSend: true, updatedAt: profile.updatedAt });
    if (request.url.endsWith("/capabilities")) return Response.json({ enabled: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav"], configSource: "system_default" });
    return original(request);
  }));
  let finish!: (value: Blob) => void;
  vi.mocked(startRecording).mockResolvedValue({ result: new Promise<Blob>(resolve => { finish = resolve; }), stop: () => finish(new Blob(["audio"], { type: "audio/wav" })), cancel: vi.fn() });
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.click(screen.getByRole("button", { name: "语音" }));
  await screen.findByRole("button", { name: /停止 · 0s/ });
  act(() => cache.setQueryData(["assistant", profile.id, useAuthStore.getState().sessionEpoch, change === "deleted" ? "sessions" : "preferences"], change === "deleted" ? { items: [] } : { schedulingHabits: [], voiceAutoSend: false, updatedAt: "2026-12-06T09:00:00Z" }));
  await userEvent.click(screen.getByRole("button", { name: /停止 · 0s/ }));
  await screen.findByRole("button", { name: "移除附件 1" });
  await waitFor(() => expect((screen.getByRole("button", { name: "发送" }) as HTMLButtonElement).disabled).toBe(false));
  expect(writes).toHaveLength(0);
  if (change === "deleted") expect(screen.getByText(/原对话已发生变化/)).toBeDefined();
});
it.each(["off", "failed", "still-enabled"])("retains recorded audio while a remote preference refresh is pending or %s", async outcome => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let reads = 0, resolveRefresh!: (response: Response) => void;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/preferences")) {
      if (++reads === 1) return Response.json({ schedulingHabits: [], voiceAutoSend: true, updatedAt: profile.updatedAt });
      return new Promise<Response>(resolve => { resolveRefresh = resolve; });
    }
    if (request.url.endsWith("/capabilities")) return Response.json({ enabled: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav"], configSource: "system_default" });
    return original(request);
  }));
  let finish!: (value: Blob) => void;
  vi.mocked(startRecording).mockResolvedValue({ result: new Promise<Blob>(resolve => { finish = resolve; }), stop: () => finish(new Blob(["audio"], { type: "audio/wav" })), cancel: vi.fn() });
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.click(screen.getByRole("button", { name: "语音" }));
  const key = ["assistant", profile.id, useAuthStore.getState().sessionEpoch, "preferences"];
  act(() => { void cache.invalidateQueries({ queryKey: key }); });
  await waitFor(() => expect(resolveRefresh).toBeDefined());
  await userEvent.click(screen.getByRole("button", { name: /停止 · 0s/ }));
  await waitFor(() => expect(screen.queryByRole("button", { name: /停止 ·/ })).toBeNull());
  expect(writes).toHaveLength(0);
  expect(screen.getByRole("button", { name: "移除附件 1" })).toBeDefined();
  await act(async () => resolveRefresh(outcome === "failed" ? Response.json({ detail: "offline" }, { status: 503 }) : Response.json({ schedulingHabits: [], voiceAutoSend: outcome === "still-enabled", updatedAt: profile.updatedAt })));
  await waitFor(() => expect(cache.getQueryState(key)?.fetchStatus).toBe("idle"));
  expect(writes).toHaveLength(0);
  expect(screen.getByRole("button", { name: "移除附件 1" })).toBeDefined();
});
it("clears unsent private input on account switch and preserves IME composition", async () => {
  mount(); await screen.findByText("这是跨端保存的历史");
  const input = screen.getByLabelText("给调度助手的消息");
  await userEvent.type(input, "私有输入"); fireEvent.keyDown(input, { key: "Enter", isComposing: true }); expect(writes).toHaveLength(0);
  act(() => useAuthStore.getState().setSession("second", { ...profile, id: "second" }));
  expect((screen.getByLabelText("给调度助手的消息") as HTMLTextAreaElement).value).toBe("");
});

it("shows an optimistic message immediately and restores input on a failed turn", async () => {
  const fetcher = vi.mocked(fetch).getMockImplementation()!;
  let fail!: (response: Response) => void;
  vi.stubGlobal("fetch", vi.fn((request: Request) => request.method === "POST" && request.url.endsWith("/messages/stream") ? new Promise<Response>(resolve => { fail = resolve; }) : fetcher(request)));
  mount(); await screen.findByText("这是跨端保存的历史");
  const input = screen.getByLabelText("给调度助手的消息") as HTMLTextAreaElement;
  await userEvent.type(input, "查询下午安排"); await userEvent.click(screen.getByRole("button", { name: "发送" }));
  await screen.findByText("查询下午安排"); expect(input.value).toBe("");
  expect(screen.getByText("正在查阅日程与精力数据…")).toBeDefined();
  await act(async () => fail(Response.json({ detail: "模型暂不可用" }, { status: 502 })));
  await waitFor(() => expect(input.value).toBe("查询下午安排"));
  expect(screen.queryByText("正在查阅日程与精力数据…")).toBeNull();
  expect(screen.queryByText("查询下午安排", { selector: ".assistant-message-content" })).toBeNull();
  expect(screen.getByText("当前模型好像连不上或密钥失效了")).toBeDefined();
  expect(screen.getByRole("button", { name: "检查 API 配置" })).toBeDefined();
});
it("offers an explicit retry for a network failure without silently resending", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let attempts = 0;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "POST" && request.url.endsWith("/messages/stream") && ++attempts === 1) throw new TypeError("Failed to fetch");
    return original(request);
  }));
  mount(); await screen.findByText("这是跨端保存的历史");
  await userEvent.type(screen.getByLabelText("给调度助手的消息"), "帮我看看下午");
  await userEvent.click(screen.getByRole("button", { name: "发送" }));
  await screen.findByText("刚才响应有点慢，没连上");
  expect(attempts).toBe(1);
  await userEvent.click(screen.getByRole("button", { name: "重试这一句" }));
  await screen.findByText("先查看已保存的精力信息。");
  expect(attempts).toBe(2);
});

it("sends quick questions directly without a business write", async () => {
  const fetcher = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/messages") && request.method === "GET" ? Response.json({ items: [] }) : fetcher(request)));
  mount(); await screen.findByText("把接下来的安排，聊清楚。");
  await userEvent.click(screen.getByRole("button", { name: "看看我今天精力适合做什么" }));
  await screen.findByText("先查看已保存的精力信息。");
  expect(writes).toEqual(["/api/v1/assistant/sessions/session-1/messages/stream"]);
});

it("shows concise planning/review suggestions and friendly read-only tool labels", async () => {
  const fetcher = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/messages") && request.method === "GET" ? Response.json({ items: [] }) : fetcher(request)));
  const view = mount(); await screen.findByText("把接下来的安排，聊清楚。");
  expect(screen.getByRole("button", { name: "把高优微任务排进今天精力高峰" })).toBeDefined();
  expect(screen.getByRole("button", { name: "复盘我最近 7 天专注与排程表现" })).toBeDefined();
  expect(document.querySelectorAll(".assistant-chips button")).toHaveLength(4);
  view.unmount();
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/messages") && request.method === "GET" ? Response.json({ items: [{ ...message("tools", "assistant", "按真实记录复盘"), toolTraces: ["list_planning_backlog", "get_review_summary"].map(name => ({ name, durationMs: 2, ok: true, summary: "已读取" })) }] }) : fetcher(request)));
  mount(); await screen.findByText("读取目标与微任务 · 读取复盘统计");
  expect(writes).toHaveLength(0);
});

it("highlights image drag targets and restores the thumbnail after a failed send", async () => {
  const fetcher = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/messages/stream") && request.method === "POST" ? Response.json({ detail: "upstream" }, { status: 502 }) : fetcher(request)));
  mount(); await screen.findByText("这是跨端保存的历史");
  const composer = document.querySelector(".assistant-composer")!;
  fireEvent.dragEnter(composer, { dataTransfer: { types: ["Files"] } });
  expect(screen.getByText("松手添加图片到对话")).toBeDefined();
  fireEvent.drop(composer, { dataTransfer: { files: [new File(["png"], "shot.png", { type: "image/png" })] } });
  await screen.findByRole("img", { name: "待发送图片 1" });
  expect(screen.queryByText("松手添加图片到对话")).toBeNull();
  await userEvent.click(screen.getByRole("button", { name: "发送" }));
  await screen.findByRole("button", { name: "移除附件 1" });
  expect(screen.getByRole("img").getAttribute("src")).toContain("data:image/jpeg;base64,");
  expect(writes.filter(path => path.endsWith("/schedule/items"))).toHaveLength(0);
});

it("keeps the draft and attachment when the model rejects image input", async () => {
  const fetcher = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.url.endsWith("/messages/stream")
    ? Response.json({ status: 422, type: "about:blank", title: "Unprocessable Entity", code: "VALIDATION_FAILED", detail: "assistant_media_unsupported" }, { status: 422 })
    : fetcher(request)));
  mount(); await screen.findByText("这是跨端保存的历史");
  const input = screen.getByLabelText("给调度助手的消息");
  fireEvent.change(input, { target: { value: "添加图中的会议" } });
  fireEvent.drop(document.querySelector(".assistant-composer")!, { dataTransfer: { files: [new File(["png"], "shot.png", { type: "image/png" })] } });
  await screen.findByRole("img", { name: "待发送图片 1" });
  await userEvent.click(screen.getByRole("button", { name: "发送" }));
  await screen.findByText(/当前模型不支持图片输入/);
  await userEvent.click(screen.getByRole("button", { name: "知道了" }));
  expect((input as HTMLTextAreaElement).value).toBe("添加图中的会议");
  await screen.findByRole("button", { name: "移除附件 1" });
});
