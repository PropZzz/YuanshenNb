import { expect, test, type Page, type WebSocketRoute } from "@playwright/test";
import { createServer, request as proxyRequest, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import type { components } from "../src/api/schema";

type S = components["schemas"];
const now = "2026-12-06T12:00:00Z";
const user = { id: "22222222-2222-4222-8222-222222222222", displayName: "流式验收", email: "stream@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: now, updatedAt: now };
const message = (id: string, role: "user" | "assistant", content: string): S["AssistantMessageDTO"] => ({ id, sessionId: "33333333-3333-4333-8333-333333333333", role, content, transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: now });
const response: S["AssistantSendMessageResponse"] = { userMessage: message("stream-user", "user", "帮我看看这天"), assistantMessage: message("stream-assistant", "assistant", "完整回复已保存"), toolTraces: [], actionProposals: [] };
const frame = (type: S["AssistantStreamEvent"]["type"], payload: S["AssistantStreamPayload"]) => `event: ${type}\ndata: ${JSON.stringify({ type, payload } satisfies S["AssistantStreamEvent"])}\n\n`;
const pause = (ms: number) => new Promise(resolve => setTimeout(resolve, ms));
function deferred() { let resolve!: () => void; const promise = new Promise<void>(done => { resolve = done; }); return { promise, resolve }; }

async function mountFixture(page: Page, streamURL: string, realtimeEnabled = false) {
  let socket: WebSocketRoute | undefined, remoteMessages: S["AssistantMessageDTO"][] = [], reordered = false, historyReads = 0, sessionReads = 0, providerReads = 0, capabilityReads = 0;
  await page.routeWebSocket("**/api/v1/ws?*", ws => { socket = ws; });
  const businessWrites: string[] = [], streamRequests: S["AssistantSendMessageRequest"][] = [], errors: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.route("**/api/v1/**", async route => {
    const request = route.request(), url = new URL(request.url()), name = url.pathname;
    if (name.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "stream-fixture-token", user } });
    if (name.endsWith("/auth/ws-ticket")) return realtimeEnabled ? route.fulfill({ json: { ticket: "fixture-ws-ticket", expiresAt: now } }) : route.fulfill({ status: 503, json: { detail: "流式界面验收未启用 WebSocket" } });
    if (name.endsWith("/messages/stream")) { streamRequests.push(request.postDataJSON()); return route.continue(); }
    if (request.method() !== "GET") { businessWrites.push(name); return route.fulfill({ status: 503, json: { detail: "界面验收禁止业务写入" } }); }
    let body: unknown = { items: [] };
    if (name.endsWith("/auth/me")) body = user;
    else if (name.endsWith("/health")) body = { ok: true, dbStatus: "up" };
    else if (name.endsWith("/capture/capabilities")) { capabilityReads++; body = { enabled: true, provider: "gemini", supportsText: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav"], configSource: "system_default" }; }
    else if (name.endsWith("/assistant/sessions")) { sessionReads++; const current = { id: "33333333-3333-4333-8333-333333333333", title: "流式测试", createdAt: now, updatedAt: now }; body = { items: reordered ? [{ ...current, id: "44444444-4444-4444-8444-444444444444", title: "其他设备的新会话" }, current] : [current] }; }
    else if (name.endsWith("/messages")) { historyReads++; body = {items:remoteMessages}; }
    else if (name.endsWith("/assistant/providers")) { providerReads++; body = {items:[], configSource:"system_default",systemDefaultAvailable:true}; }
    else if (name.endsWith("/assistant/preferences")) body = { schedulingHabits: [], voiceAutoSend: false, updatedAt: now } satisfies S["AssistantPreferencesDTO"];
    else if (name.endsWith("/energy/today")) body = { localDay: url.searchParams.get("day"), timezone: user.timezone, computedAt: now, score: 60, tier: "steady", dataFreshness: "baseline_only", drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 30, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "测试基线" }, diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [] };
    else if (name.endsWith("/rescue/history")) body = { snapshots: [] };
    return route.fulfill({ json: body });
  });
  await page.goto(new URL("/calendar?day=2026-12-08", streamURL).href);
  await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  const panel = page.getByRole("dialog", { name: "AI 调度助手", exact: true });
  await expect(panel.getByText("把接下来的安排，聊清楚。")).toBeVisible();
  return { panel, businessWrites, streamRequests, errors,
    get reads() { return { historyReads, sessionReads, providerReads, capabilityReads }; },
    setRemoteMessages(items: S["AssistantMessageDTO"][]) { remoteMessages = items; },
    reorderSessions() { reordered = true; },
    async update(scope: S["WsAssistantUpdatedPayload"]["scope"], userId = user.id) { await expect.poll(() => !!socket).toBe(true); socket!.send(JSON.stringify({version:1,eventId:crypto.randomUUID(),occurredAt:now,type:"assistant.updated",payload:{userId,scope,...(scope === "messages" ? {sessionId: "33333333-3333-4333-8333-333333333333"} : {})}})); },
  };
}

async function startServer(receive: (response: ServerResponse, requestIndex: number) => Promise<void>) {
  let calls = 0, closed = 0;
  const server = createServer(async (request, reply) => {
    if (!request.url?.endsWith("/messages/stream")) {
      const upstream = proxyRequest(new URL(request.url ?? "/", process.env.E2E_BASE_URL ?? "http://127.0.0.1:5173"), { method: request.method, headers: request.headers }, result => { reply.writeHead(result.statusCode ?? 502, result.headers); result.pipe(reply); });
      upstream.on("error", () => { reply.writeHead(502); reply.end(); }); request.pipe(upstream); return;
    }
    request.resume();
    expect(request.headers.authorization).toBe("Bearer stream-fixture-token");
    reply.writeHead(200, { "Content-Type": "text/event-stream; charset=utf-8", "Cache-Control": "no-cache", "Access-Control-Allow-Origin": request.headers.origin ?? "http://127.0.0.1:5173", "Access-Control-Allow-Credentials": "true" });
    reply.flushHeaders(); reply.on("close", () => { closed++; });
    try { await receive(reply, ++calls); } catch { reply.destroy(); }
  });
  await new Promise<void>(resolve => server.listen(0, "127.0.0.1", resolve));
  const url = `http://127.0.0.1:${(server.address() as AddressInfo).port}/stream`;
  return { url, get calls() { return calls; }, get closed() { return closed; }, close: async () => { server.closeAllConnections(); await new Promise<void>(resolve => server.close(() => resolve())); } };
}

test("assistant streams real HTTP chunks before done and stops without writing", async ({ page }, info) => {
  const nextChunk = deferred(), finish = deferred();
  const server = await startServer(async (reply, index) => {
    if (index === 2) { reply.write(frame("delta", { content: "这段必须在停止后消失" })); return; }
    reply.write(": keepalive\r\n\r\n" + frame("transcript", { text: "这天有什么安排" }) + frame("tool_start", { name: "list_schedules", label: "正在查询日程…" }) + frame("delta", { content: "第一段中文😀" }));
    await nextChunk.promise; await pause(120);
    reply.write(frame("tool_done", { trace: { name: "list_schedules", summary: "已读取", durationMs: 120, ok: true } }) + frame("delta", { content: "\n\n**第二段正在增长**" }));
    await finish.promise;
    reply.end(frame("done", { response }));
  });
  try {
    const { panel, businessWrites, streamRequests, errors } = await mountFixture(page, server.url);
    await expect(panel.getByText("上下文：12月8日", { exact: true })).toBeVisible();
    await panel.getByLabel("给调度助手的消息").fill("帮我看看这天"); await panel.getByRole("button", { name: "发送", exact: true }).click();
    const live = panel.locator(".assistant-live-message");
    await expect(live).toContainText("第一段中文😀"); await expect(panel.getByText("语音转写：这天有什么安排", { exact: true })).toBeVisible();
    await expect(panel.getByText("正在查询日程…", { exact: true })).toBeVisible();
    expect(await live.textContent()).not.toContain("第二段"); expect(streamRequests[0].uiContext?.focusedDay).toBe("2026-12-08");
    nextChunk.resolve(); await expect(live).toContainText("第二段正在增长"); await expect(live.locator("strong", { hasText: "第二段正在增长" })).toBeVisible();
    await expect(panel.getByRole("status", { name: "实时工具进度" })).toHaveText("正在整理回复…");
    await expect(panel.getByRole("status", { name: "实时工具进度" }).locator("p")).toHaveCount(1);
    await expect(panel.getByText("完整回复已保存", { exact: true })).toBeHidden(); expect(businessWrites).toEqual([]);
    const output = path.resolve(".impeccable/review"); await mkdir(output, { recursive: true });
    await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-stream-${info.project.name}.png`) });
    finish.resolve(); await expect(panel.getByText("完整回复已保存", { exact: true })).toBeVisible();
    await panel.getByRole("button", { name: "清除当前上下文" }).click(); await expect(panel.locator(".assistant-context-chip")).toHaveCount(0);
    await panel.getByLabel("给调度助手的消息").fill("停止这个请求"); await panel.getByRole("button", { name: "发送", exact: true }).click();
    await expect(panel.locator(".assistant-live-message")).toContainText("这段必须在停止后消失");
    await panel.getByRole("button", { name: "停止生成", exact: true }).click(); await expect(panel.getByLabel("给调度助手的消息")).toHaveValue("停止这个请求");
    await expect(panel.locator(".assistant-live-message")).toHaveCount(0); await expect(panel.getByRole("button", { name: "刷新历史核对" })).toBeVisible();
    await expect.poll(() => server.closed).toBe(2); expect(server.calls).toBe(2); expect(businessWrites).toEqual([]); expect(errors).toEqual([]);
    expect(await panel.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  } finally { nextChunk.resolve(); finish.resolve(); await server.close(); }
});

test("assistant reports error, malformed and truncated streams without duplicate sends", async ({ page }) => {
  const server = await startServer(async (reply, index) => {
    reply.write(frame("delta", { content: "未完成片段" })); await pause(80);
    if (index === 1) reply.end(frame("error", { code: "AI_UPSTREAM_ERROR", message: "模型暂不可用" }));
    else if (index === 2) reply.end('event: done\ndata: {"type":"done","payload":{}}\n\n');
    else reply.end();
  });
  try {
    const { panel, businessWrites, streamRequests, errors } = await mountFixture(page, server.url);
    for (const [index, expected] of [[1, "当前模型好像连不上或密钥失效了"], [2, "格式异常"], [3, "连接已中断"]] as const) {
      await panel.getByLabel("给调度助手的消息").fill(`失败请求${index}`); await panel.getByRole("button", { name: "发送", exact: true }).click();
      await expect(panel.getByRole("alert")).toContainText(expected); await expect(panel.getByLabel("给调度助手的消息")).toHaveValue(`失败请求${index}`);
      await expect(panel.locator(".assistant-live-message")).toHaveCount(0); expect(server.calls).toBe(index); expect(streamRequests).toHaveLength(index);
    }
    expect(businessWrites).toEqual([]); expect(errors).toEqual([]);
  } finally { await server.close(); }
});

test("assistant WS refresh preserves drafts, live SSE and provider form edits", async ({ page }) => {
  const finish = deferred();
  const server = await startServer(async reply => {
    reply.write(frame("delta", {content:"跨端刷新期间仍在生成"}));
    await finish.promise;
    reply.end(frame("done", {response}));
  });
  try {
    const fixture = await mountFixture(page, server.url, true), {panel} = fixture;
    const input = panel.getByLabel("给调度助手的消息");
    await input.fill("未发送的跨端草稿");
    fixture.setRemoteMessages([message("remote-first", "assistant", "另一端已完成的消息")]);
    await fixture.update("messages");
    await expect(panel.getByText("另一端已完成的消息", {exact:true})).toBeVisible();
    await expect(input).toHaveValue("未发送的跨端草稿");
    const beforeForeign = fixture.reads.historyReads, beforeSession = fixture.reads.sessionReads;
    await fixture.update("messages", "99999999-9999-4999-8999-999999999999");
    await fixture.update("sessions");
    await expect.poll(() => fixture.reads.sessionReads).toBeGreaterThan(beforeSession);
    expect(fixture.reads.historyReads).toBe(beforeForeign);

    await input.fill("帮我看看这天");
    await panel.getByRole("button", {name:"发送",exact:true}).click();
    await expect(panel.locator(".assistant-live-message")).toContainText("跨端刷新期间仍在生成");
    fixture.reorderSessions(); await fixture.update("sessions");
    await expect(panel.getByRole("button", {name:"选择对话", exact:true})).toHaveText(/流式测试/);
    await expect(panel.getByRole("button", {name:"选择对话", exact:true})).toBeDisabled();
    await fixture.update("messages");
    await expect(panel.getByRole("button", {name:"停止生成",exact:true})).toBeVisible();
    await expect(panel.locator(".assistant-live-message")).toContainText("跨端刷新期间仍在生成");
    expect(server.calls).toBe(1); expect(server.closed).toBe(0);
    finish.resolve();
    await expect(panel.getByText("完整回复已保存", {exact:true})).toBeVisible();
    await panel.getByRole("button", {name:"选择对话",exact:true}).click();
    await expect(page.getByRole("menuitemradio", {name:/其他设备的新会话/})).toHaveCount(1);
    await expect(page.getByRole("menuitemradio", {name:/流式测试/})).toHaveAttribute("aria-checked", "true");
    await page.getByRole("menuitemradio", {name:/流式测试/}).click();
    await input.fill("流完成后的未发送草稿");
    fixture.setRemoteMessages([response.userMessage,response.assistantMessage,message("remote-second","assistant","跨端新增回复")]);
    await fixture.update("messages");
    await expect(panel.getByText("跨端新增回复",{exact:true})).toBeVisible();
    await expect(input).toHaveValue("流完成后的未发送草稿");

    await panel.getByRole("button",{name:"AI API 设置",exact:true}).click();
    await page.getByRole("menuitem", {name:"管理全部 API 与习惯设置…",exact:true}).click();
    const settings = page.getByRole("dialog", {name:"AI 助手设置",exact:true});
    await settings.getByLabel("配置名称", {exact:true}).fill("尚未保存的配置字段");
    await settings.getByLabel("服务密钥（API Key）",{exact:true}).fill("fixture-unsaved-secret");
    const beforeProvider = fixture.reads.providerReads, beforeCapabilities = fixture.reads.capabilityReads;
    await fixture.update("providers");
    await expect.poll(() => fixture.reads.providerReads).toBeGreaterThan(beforeProvider);
    await expect.poll(() => fixture.reads.capabilityReads).toBeGreaterThan(beforeCapabilities);
    await expect(settings.getByLabel("配置名称",{exact:true})).toHaveValue("尚未保存的配置字段");
    await expect(settings.getByLabel("服务密钥（API Key）",{exact:true})).toHaveValue("fixture-unsaved-secret");
    await settings.getByRole("button",{name:"关闭",exact:true}).click();
    await expect(input).toHaveValue("流完成后的未发送草稿");
    expect(fixture.streamRequests).toHaveLength(1); expect(fixture.businessWrites).toEqual([]); expect(fixture.errors).toEqual([]);
  } finally {finish.resolve();await server.close();}
});
