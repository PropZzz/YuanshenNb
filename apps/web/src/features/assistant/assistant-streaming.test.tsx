import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { AssistantModal } from "./assistant-modal";

const user = { id: "stream-owner", displayName: "用户", email: "ai@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const message = (id: string, role: "user" | "assistant", content: string): ApiComponents["AssistantMessageDTO"] => ({ id, sessionId: "stream-session", role, content, transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: new Date().toISOString() });
const result: ApiComponents["AssistantSendMessageResponse"] = { userMessage: message("user-turn", "user", "帮我安排"), assistantMessage: message("assistant-turn", "assistant", "完整安排"), toolTraces: [], actionProposals: [] };
let cache: QueryClient, streamController: ReadableStreamDefaultController<Uint8Array>, requestSignal: AbortSignal, bodies: ApiComponents["AssistantSendMessageRequest"][], writes: string[], cancel: (reason?: unknown) => void;
function emit(type: ApiComponents["AssistantStreamEvent"]["type"], payload: ApiComponents["AssistantStreamPayload"]) { streamController.enqueue(new TextEncoder().encode(`event: ${type}\ndata: ${JSON.stringify({ type, payload })}\n\n`)); }
beforeEach(() => {
  useAuthStore.getState().setSession("stream-token", user); bodies = []; writes = []; cancel = vi.fn();
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname;
    if (request.method !== "GET") writes.push(path);
    if (path.endsWith("capabilities")) return Response.json({ enabled: true, provider: "gemini", supportsText: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav"], configSource: "system_default" });
    if (path.endsWith("/sessions")) return Response.json({ items: [{ id: "stream-session", title: "现有对话", createdAt: user.createdAt, updatedAt: user.updatedAt }] });
    if (path.endsWith("/messages/stream")) { bodies.push(await request.json()); requestSignal = request.signal; return new Response(new ReadableStream<Uint8Array>({ start(controller) { streamController = controller; }, cancel: reason => { cancel(reason); } }), { headers: { "Content-Type": "text/event-stream; charset=utf-8" } }); }
    if (path.endsWith("/messages") && request.method === "POST") return Response.json(result);
    return Response.json({ items: [] });
  }));
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });
function mount() { cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); return render(<QueryClientProvider client={cache}><MemoryRouter><AssistantModal open onOpenChange={() => {}} /></MemoryRouter></QueryClientProvider>); }
async function send() { await screen.findByText("把接下来的安排，聊清楚。"); await userEvent.type(screen.getByLabelText("给调度助手的消息"), "帮我安排"); await userEvent.click(screen.getByRole("button", { name: "发送" })); await waitFor(() => expect(bodies).toHaveLength(1)); }

it("renders transcript, tools and safe growing Markdown before committing done", async () => {
  mount(); await send();
  await act(async () => { emit("transcript", { text: "转写现在可见" }); emit("tool_start", { name: "list_schedules", label: "正在查询日程…" }); emit("delta", { content: "第一段**粗体** <script>window.bad=1</script>" }); });
  expect(screen.getByText("语音转写：转写现在可见")).toBeDefined(); expect(screen.getByText("正在查询日程…")).toBeDefined();
  expect(screen.getByText("粗体").tagName).toBe("STRONG"); expect(document.querySelector(".assistant-live-message script")).toBeNull();
  const key = ["assistant", user.id, useAuthStore.getState().sessionEpoch, "messages", "stream-session"];
  expect(cache.getQueryData<ApiComponents["AssistantMessageListResponse"]>(key)?.items).toEqual([]);
  await act(async () => { emit("tool_done", { trace: { name: "list_schedules", summary: "查询完成", durationMs: 120, ok: true } }); emit("delta", { content: "第二段" }); });
  expect(screen.getByText("正在整理回复…")).toBeDefined(); expect(screen.queryByText(/120 ms/)).toBeNull(); expect(screen.getByText(/第二段/)).toBeDefined();
  await act(async () => emit("done", { response: result }));
  await screen.findByText("完整安排"); expect(screen.queryByRole("button", { name: "停止生成" })).toBeNull();
  expect(cache.getQueryData<ApiComponents["AssistantMessageListResponse"]>(key)?.items.map(item => item.id)).toEqual(["user-turn", "assistant-turn"]);
  expect(writes).toEqual(["/api/v1/assistant/sessions/stream-session/messages/stream"]);
});

it("stops the reader, clears partial text and restores input without a business write", async () => {
  mount(); await send(); await act(async () => emit("delta", { content: "尚未完成" }));
  await userEvent.click(screen.getByRole("button", { name: "停止生成" }));
  await waitFor(() => expect((screen.getByLabelText("给调度助手的消息") as HTMLTextAreaElement).value).toBe("帮我安排"));
  expect(requestSignal.aborted).toBe(true); expect(cancel).toHaveBeenCalledTimes(1); expect(screen.queryByText("尚未完成")).toBeNull();
  expect(screen.getByText(/已停止生成/)).toBeDefined(); expect(screen.getByRole("button", { name: "刷新历史核对" })).toBeDefined();
  expect(writes).toHaveLength(1);
});

it("surfaces a truncated stream and never automatically resends through the legacy route", async () => {
  mount(); await send(); await act(async () => { emit("delta", { content: "只有半段" }); streamController.close(); });
  await screen.findByRole("button", { name: "刷新历史核对" });
  expect((screen.getByLabelText("给调度助手的消息") as HTMLTextAreaElement).value).toBe("帮我安排");
  expect(screen.queryByText("只有半段")).toBeNull(); expect(writes).toEqual(["/api/v1/assistant/sessions/stream-session/messages/stream"]);
});

it("includes the generated UI context and clears the context chip explicitly", async () => {
  const context: ApiComponents["AssistantUIContext"] = { activeRoute: "/calendar", focusedDay: "2026-12-08", selectedItemId: "selected-item", selectedItemTitle: "算法刷题" };
  useAssistantBridgeStore.getState().syncContext(context); mount();
  await screen.findByText(/上下文：12月8日 · 算法刷题/); await send(); expect(bodies[0].uiContext).toEqual(context);
  await act(async () => emit("done", { response: result })); await screen.findByText("完整安排");
  await userEvent.click(screen.getByRole("button", { name: "清除当前上下文" }));
  expect(screen.queryByText(/上下文：/)).toBeNull(); expect(useAssistantBridgeStore.getState().uiContext).toEqual({ activeRoute: "/calendar" });
});

it("consumes a launch once and automatically sends its prompt with context", async () => {
  useAssistantBridgeStore.getState().requestLaunch({ prompt: "今天精力过载，帮我减负", autoSend: true, focusDay: "2026-12-08" }, { activeRoute: "/energy", focusedDay: "2026-12-08" });
  mount(); await waitFor(() => expect(bodies).toHaveLength(1)); expect(bodies[0].text).toBe("今天精力过载，帮我减负");
  expect(bodies[0].uiContext?.focusedDay).toBe("2026-12-08"); expect(useAssistantBridgeStore.getState().launchRequest).toBeNull();
  await act(async () => emit("done", { response: result })); await screen.findByText("完整安排"); expect(bodies).toHaveLength(1);
});

it("aborts and removes private stream state on an account switch", async () => {
  mount(); await send(); await act(async () => emit("delta", { content: "旧账户私有内容" }));
  act(() => useAuthStore.getState().setSession("second-token", { ...user, id: "second-owner" }));
  expect(requestSignal.aborted).toBe(true); expect(screen.queryByText("旧账户私有内容")).toBeNull();
  expect((screen.getByLabelText("给调度助手的消息") as HTMLTextAreaElement).value).toBe("");
});

it("aborts an in-flight stream when its panel unmounts", async () => {
  const view = mount(); await send(); view.unmount(); expect(requestSignal.aborted).toBe(true);
});
