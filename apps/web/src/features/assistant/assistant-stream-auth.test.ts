import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { apiClient, type ApiComponents } from "@/api/client";
import { useAuthStore } from "@/stores/auth-store";
import { streamAssistantMessage } from "./queries";

const user = { id: "stream-auth-owner", email: "ai@example.com", displayName: "用户", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const message = (id: string, role: "user" | "assistant") => ({ id, sessionId: "session", role, content: "完成", transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: user.createdAt });
const result: ApiComponents["AssistantSendMessageResponse"] = { userMessage: message("u", "user"), assistantMessage: message("a", "assistant"), toolTraces: [], actionProposals: [] };
const success = () => new Response(`event: done\ndata: ${JSON.stringify({ type: "done", payload: { response: result } })}\n\n`, { headers: { "Content-Type": "text/event-stream" } });
const unauthorized = () => Response.json({ code: "UNAUTHORIZED", detail: "expired", status: 401 }, { status: 401 });
const requestBody = (text: string): ApiComponents["AssistantSendMessageRequest"] => ({ text, clientNow: user.createdAt, timezone: user.timezone });
beforeEach(() => { useAuthStore.getState().setSession("expired", user); });
afterEach(() => { useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });

it("shares a single refresh with ordinary API calls and preserves the streaming body", async () => {
  let refreshCount = 0;
  const seenBodies: unknown[] = [], authorizations: string[] = [];
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL) => {
    const request = input instanceof Request ? input : new Request(input), path = new URL(request.url).pathname;
    if (path.endsWith("/refresh")) { refreshCount++; await new Promise(resolve => setTimeout(resolve, 15)); return Response.json({ accessToken: "fresh", user }); }
    authorizations.push(request.headers.get("Authorization") ?? "");
    if (path.endsWith("/stream")) { seenBodies.push(await request.json()); expect(request.headers.get("Accept")).toBe("text/event-stream"); expect(request.credentials).toBe("include"); }
    if (request.headers.get("Authorization") === "Bearer expired") return unauthorized();
    return path.endsWith("/stream") ? success() : Response.json(user);
  }));
  const body = { ...requestBody("安排"), uiContext: { activeRoute: "/calendar", focusedDay: "2026-12-08" } };
  const [answer, profile] = await Promise.all([streamAssistantMessage("session", body, new AbortController().signal, () => {}), apiClient.GET("/api/v1/auth/me")]);
  expect(answer).toEqual(result); expect(profile.data?.id).toBe(user.id); expect(refreshCount).toBe(1);
  expect(seenBodies).toEqual([body, body]); expect(authorizations.filter(value => value === "Bearer fresh")).toHaveLength(2);
});

it("does not replay a cancelled stream after a delayed 401 refresh", async () => {
  let finishRefresh!: (value: Response) => void, streamingCalls = 0;
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL) => {
    const request = input instanceof Request ? input : new Request(input);
    if (request.url.endsWith("/refresh")) return new Promise<Response>(resolve => { finishRefresh = resolve; });
    streamingCalls++;
    return request.headers.get("Authorization") === "Bearer expired" ? unauthorized() : success();
  }));
  const controller = new AbortController(), pending = streamAssistantMessage("session", requestBody("不要重发"), controller.signal, () => {});
  const rejected = expect(pending).rejects.toMatchObject({ name: "AbortError" });
  await vi.waitFor(() => expect(finishRefresh).toBeDefined()); controller.abort(); finishRefresh(Response.json({ accessToken: "fresh", user }));
  await rejected; expect(streamingCalls).toBe(1);
});

it("does not replay or adopt credentials after an account switches during refresh", async () => {
  let finishRefresh!: (value: Response) => void, streamingCalls = 0;
  vi.stubGlobal("fetch", vi.fn(async (input: RequestInfo | URL) => {
    const request = input instanceof Request ? input : new Request(input);
    if (request.url.endsWith("/refresh")) return new Promise<Response>(resolve => { finishRefresh = resolve; });
    streamingCalls++; return unauthorized();
  }));
  const pending = streamAssistantMessage("session", requestBody("旧账号"), new AbortController().signal, () => {});
  const rejected = expect(pending).rejects.toThrow();
  await vi.waitFor(() => expect(finishRefresh).toBeDefined());
  useAuthStore.getState().setSession("second-token", { ...user, id: "second" }); finishRefresh(Response.json({ accessToken: "fresh", user }));
  await rejected; expect(streamingCalls).toBe(1); expect(useAuthStore.getState().accessToken).toBe("second-token");
});

it("reports an unsupported stream response without posting the legacy request", async () => {
  const fetcher = vi.fn(async () => Response.json(result)); vi.stubGlobal("fetch", fetcher);
  await expect(streamAssistantMessage("session", requestBody("安排"), new AbortController().signal, () => {})).rejects.toThrow(/未提供流式回复/);
  expect(fetcher).toHaveBeenCalledTimes(1);
});

it("rejects oversized attachments before sending any request", async () => {
  const fetcher = vi.fn(); vi.stubGlobal("fetch", fetcher);
  await expect(streamAssistantMessage("session", requestBody("x".repeat(6 * 1024 * 1024)), new AbortController().signal, () => {})).rejects.toThrow(/6 MiB/);
  expect(fetcher).not.toHaveBeenCalled();
});

it.each([
  { ...result, userMessage: { ...result.userMessage, sessionId: "other-session" } },
  { ...result, assistantMessage: { ...result.assistantMessage, sessionId: "other-session" } },
  { ...result, assistantMessage: { ...result.assistantMessage, id: result.userMessage.id } },
])("rejects a done result belonging to another conversation or duplicate message IDs", async invalid => {
  vi.stubGlobal("fetch", vi.fn(async () => new Response(`event: done\ndata: ${JSON.stringify({ type: "done", payload: { response: invalid } })}\n\n`, { headers: { "Content-Type": "text/event-stream" } })));
  await expect(streamAssistantMessage("session", requestBody("安排"), new AbortController().signal, () => {})).rejects.toThrow(/格式异常/);
});
