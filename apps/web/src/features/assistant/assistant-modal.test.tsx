import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import { AssistantModal } from "./assistant-modal";

vi.mock("@/features/capture/media-utils", async original => ({ ...await original<typeof import("@/features/capture/media-utils")>(), imageAttachment: vi.fn(async () => ({ kind: "image", mimeType: "image/jpeg", dataBase64: "anBlZw==" })) }));

const profile = { id: "owner", displayName: "用户", email: "ai@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
let cache: QueryClient, enabled: boolean, writes: string[];
const message = (id: string, role: "user" | "assistant", content: string) => ({ id, sessionId: "session-1", role, content, transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: new Date().toISOString() });
beforeEach(() => {
  enabled = true; writes = []; useAuthStore.getState().setSession("token", profile);
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname;
    if (request.method !== "GET") writes.push(path);
    if (path.endsWith("capabilities")) return Response.json({ enabled, provider: enabled ? "gemini" : "disabled", supportsText: enabled, supportsImage: true, supportsAudio: false, supportedAudioMimeTypes: [], configSource: enabled ? "system_default" : "none" });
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
  await screen.findByRole("option", {name:"另一端的新对话"});
  expect((screen.getByLabelText("选择对话") as HTMLSelectElement).value).toBe("session-1");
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
  enabled = false; mount(); await screen.findByText(/尚未配置 AI/);
  expect(screen.getByRole("button", { name: "配置 AI API" })).toBeDefined();
  expect(screen.getByRole("button", { name: "手动新建日程" })).toBeDefined();
  expect((screen.getByRole("button", { name: "发送" }) as HTMLButtonElement).disabled).toBe(true);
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
