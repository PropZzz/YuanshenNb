import type { ApiComponents } from "@/api/client";

export type AssistantStreamEvent = ApiComponents["AssistantStreamEvent"];
const eventTypes = new Set<AssistantStreamEvent["type"]>(["transcript", "tool_start", "tool_done", "delta", "done", "error"]);
const protocolError = () => new Error("流式回复格式异常，请刷新历史核对后继续");
const isObject = (value: unknown): value is Record<string, unknown> => typeof value === "object" && value !== null && !Array.isArray(value);

function isMessage(value: unknown, role: "user" | "assistant") {
  return isObject(value) && typeof value.id === "string" && typeof value.sessionId === "string" && value.role === role && typeof value.content === "string" && typeof value.createdAt === "string" && !Number.isNaN(Date.parse(value.createdAt)) && Array.isArray(value.attachmentsMeta) && Array.isArray(value.toolTraces) && Array.isArray(value.actionProposals);
}

function decodeEvent(data: string, eventName: string): AssistantStreamEvent | undefined {
  if (eventName && eventName !== "message" && !eventTypes.has(eventName as AssistantStreamEvent["type"])) return;
  let value: unknown;
  try { value = JSON.parse(data); } catch { throw protocolError(); }
  if (!isObject(value) || typeof value.type !== "string") throw protocolError();
  if (!eventTypes.has(value.type as AssistantStreamEvent["type"])) return;
  if (eventName && eventName !== "message" && eventName !== value.type || !isObject(value.payload)) throw protocolError();
  const payload = value.payload;
  switch (value.type) {
    case "transcript": if (typeof payload.text !== "string") throw protocolError(); break;
    case "tool_start": if (typeof payload.name !== "string" || typeof payload.label !== "string") throw protocolError(); break;
    case "tool_done": {
      const trace = payload.trace;
      if (!isObject(trace) || typeof trace.name !== "string" || typeof trace.summary !== "string" || typeof trace.ok !== "boolean" || typeof trace.durationMs !== "number" || !Number.isFinite(trace.durationMs)) throw protocolError();
      break;
    }
    case "delta": if (typeof payload.content !== "string") throw protocolError(); break;
    case "done": {
      const result = payload.response;
      if (!isObject(result) || !isMessage(result.userMessage, "user") || !isMessage(result.assistantMessage, "assistant") || !Array.isArray(result.toolTraces) || !Array.isArray(result.actionProposals)) throw protocolError();
      break;
    }
    case "error": if (typeof payload.code !== "string" || typeof payload.message !== "string") throw protocolError(); break;
  }
  return value as AssistantStreamEvent;
}

/** Only a complete, framed done event can commit this turn to the query cache. */
export async function consumeAssistantStream(stream: ReadableStream<Uint8Array>, signal: AbortSignal, onEvent: (event: AssistantStreamEvent) => void, device?: (data:string)=>Promise<void>): Promise<ApiComponents["AssistantSendMessageResponse"]> {
  signal.throwIfAborted();
  const reader = stream.getReader(), decoder = new TextDecoder("utf-8", { fatal: true });
  let line = "", eventName = "", data: string[] = [], frameSize = 0, skipLF = false;
  let result: ApiComponents["AssistantSendMessageResponse"] | undefined;
  const cancel = () => { void reader.cancel(signal.reason).catch(() => {}); };
  signal.addEventListener("abort", cancel, { once: true });
  let pending:Promise<void>|undefined;
  function receiveLine() {
    if (line === "") {
      if(eventName==="device_request"){
        if(!device||pending)throw protocolError();
        pending=device(data.join("\n"));
        data=[];eventName="";frameSize=0;return;
      }
      const event = data.length ? decodeEvent(data.join("\n"), eventName) : undefined;
      data = []; eventName = ""; frameSize = 0;
      if (event) {
        signal.throwIfAborted();
        onEvent(event);
        if (event.type === "error") throw Object.assign(new Error(event.payload.message), { code: event.payload.code });
        if (event.type === "done") result = event.payload.response;
      }
    } else if (!line.startsWith(":")) {
      const colon = line.indexOf(":"), field = colon < 0 ? line : line.slice(0, colon);
      const value = colon < 0 ? "" : line.slice(colon + 1).replace(/^ /, "");
      if (field === "event") eventName = value;
      if (field === "data") data.push(value);
    }
    line = "";
  }
  function receiveText(text: string) {
    for (const character of text) {
      if (skipLF) { skipLF = false; if (character === "\n") continue; }
      if (character === "\r" || character === "\n") { receiveLine(); skipLF = character === "\r"; if (result) return; }
      else { line += character; if (++frameSize > (device?10:2) * 1024 * 1024) throw protocolError(); }
    }
  }
  try {
    while (!result) {
      const chunk = await reader.read();
      signal.throwIfAborted();
      if (chunk.done) { receiveText(decoder.decode()); break; }
      try { receiveText(decoder.decode(chunk.value, { stream: true })); }
      catch (cause) { if (cause instanceof TypeError) throw protocolError(); throw cause; }
      if(pending){await pending;pending=undefined;}
    }
    signal.throwIfAborted();
    if (!result) throw new Error("流式连接已中断，未收到完整结果，请刷新历史核对后继续");
    return result;
  } finally {
    signal.removeEventListener("abort", cancel);
    void reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
