import { describe, expect, it, vi } from "vitest";
import type { ApiComponents } from "@/api/client";
import { consumeAssistantStream } from "./assistant-stream";

type StreamEvent = ApiComponents["AssistantStreamEvent"];
const message = (id: string, role: "user" | "assistant") => ({ id, sessionId: "session", role, content: "完整回复", transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: "2026-12-06T12:00:00Z" });
const response: ApiComponents["AssistantSendMessageResponse"] = { userMessage: message("user", "user"), assistantMessage: message("assistant", "assistant"), toolTraces: [], actionProposals: [] };
const frame = (type: StreamEvent["type"], payload: StreamEvent["payload"]) => `event: ${type}\ndata: ${JSON.stringify({ type, payload })}\n\n`;
function stream(text: string, fragmentSize = 1) {
  const bytes = new TextEncoder().encode(text);
  return new ReadableStream<Uint8Array>({ start(controller) { for (let i = 0; i < bytes.length; i += fragmentSize) controller.enqueue(bytes.slice(i, i + fragmentSize)); controller.close(); } });
}

describe("assistant SSE consumption", () => {
  it("only services device turns with explicit consent and waits for the callback", async () => {
    const request = 'event: device_request\ndata: {"id":"turn"}\n\n';
    const input = request + frame("done", {response});
    const signal = new AbortController().signal;
    await expect(consumeAssistantStream(stream(input), signal, () => {})).rejects.toThrow();
    const events:string[]=[];
    await consumeAssistantStream(stream(input), signal, e=>events.push(e.type), async data=>{
      await Promise.resolve();
      events.push(JSON.parse(data).id);
    });
    expect(events).toEqual(["turn","done"]);
    await expect(consumeAssistantStream(stream(input), signal, () => {}, async()=>{throw new Error("device failure");})).rejects.toThrow("device failure");
  });
  it("decodes split UTF-8, CRLF, comments, multiline data and all six envelope fields", async () => {
    const events: StreamEvent[] = [];
    const trace = { name: "list_schedules", summary: "已查询", durationMs: 120, ok: true };
    const source = ": keepalive\r\n\r\nevent: future\r\ndata: not-json\r\n\r\n" +
      'event: transcript\r\ndata: {"type":"transcript",\r\ndata: "payload":{"text":"语音转写😀"}}\r\n\r\n' +
      frame("tool_start", { name: trace.name, label: "正在查询日程…" }) + frame("tool_done", { trace }) + frame("delta", { content: "第一段**中文**" }) + frame("done", { response });
    await expect(consumeAssistantStream(stream(source), new AbortController().signal, event => { events.push(event); })).resolves.toEqual(response);
    expect(events.map(event => event.type)).toEqual(["transcript", "tool_start", "tool_done", "delta", "done"]);
    expect(events[0].payload.text).toBe("语音转写😀");
    expect(events[3].payload.content).toBe("第一段**中文**");
  });

  it("delivers a delta before the final response arrives", async () => {
    let controller!: ReadableStreamDefaultController<Uint8Array>;
    const source = new ReadableStream<Uint8Array>({ start(value) { controller = value; } });
    const events: StreamEvent[] = [];
    const completed = consumeAssistantStream(source, new AbortController().signal, event => { events.push(event); });
    controller.enqueue(new TextEncoder().encode(frame("delta", { content: "现在可见" })));
    await vi.waitFor(() => expect(events.map(event => event.type)).toEqual(["delta"]));
    controller.enqueue(new TextEncoder().encode(frame("done", { response })));
    await expect(completed).resolves.toEqual(response);
  });

  it.each([frame("delta", { content: "不完整" }), frame("done", { response }).trimEnd(), ": keepalive\n\n"])("rejects EOF without a fully framed done event: %s", async source => {
    await expect(consumeAssistantStream(stream(source), new AbortController().signal, () => {})).rejects.toThrow(/中断|完整/);
  });

  it.each([
    'event: delta\ndata: {broken}\n\n',
    'event: delta\ndata: {"type":"transcript","payload":{"text":"wrong event"}}\n\n',
    frame("delta", {}),
    frame("done", { response: {} as typeof response }),
  ])("rejects malformed known events without reporting success: %s", async source => {
    await expect(consumeAssistantStream(stream(source), new AbortController().signal, () => {})).rejects.toThrow(/格式/);
  });

  it("surfaces a typed server error without returning a partial answer", async () => {
    await expect(consumeAssistantStream(stream(frame("delta", { content: "半段" }) + frame("error", { code: "AI_UPSTREAM_ERROR", message: "模型暂不可用" })), new AbortController().signal, () => {})).rejects.toMatchObject({ code: "AI_UPSTREAM_ERROR", message: "模型暂不可用" });
  });

  it("cancels an idle reader immediately and rejects as AbortError", async () => {
    const cancelled = vi.fn(), controller = new AbortController();
    const source = new ReadableStream<Uint8Array>({ cancel: cancelled });
    const completed = consumeAssistantStream(source, controller.signal, () => {});
    controller.abort();
    await expect(completed).rejects.toMatchObject({ name: "AbortError" });
    expect(cancelled).toHaveBeenCalledTimes(1);
  });

  it("ignores unknown event types and accepts ordinary data-only SSE frames", async () => {
    const events: StreamEvent[] = [];
    const source = 'data: {"type":"future","payload":{}}\n\n' + frame("delta", { content: "已知" }).replace("event: delta\n", "") + frame("done", { response });
    await consumeAssistantStream(stream(source, 23), new AbortController().signal, event => { events.push(event); });
    expect(events.map(event => event.type)).toEqual(["delta", "done"]);
  });
});
