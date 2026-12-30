import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter, useLocation } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { components } from "@/api/schema";
import { useAuthStore } from "@/stores/auth-store";
import { AICaptureModal } from "./ai-capture-modal";

vi.mock("./media-utils", async original => ({ ...await original<typeof import("./media-utils")>(), imageAttachment: vi.fn(async () => ({ kind: "image", mimeType: "image/jpeg", dataBase64: "anBlZw==" })) }));
const profile = { id: "capture-user", displayName: "快录测试", email: "capture@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const capabilities = { enabled: true, provider: "gemini", supportsText: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav", "audio/mp4"], maxAttachments: 3, maxImageBytes: 3145728, maxAudioBytes: 3145728, maxAudioSeconds: 60 };
type Draft = components["schemas"]["CaptureDraft"];
const draft = (title: string): Draft => ({ title, notes: "", category: "routine", cognitiveLoad: "medium", flexibility: "flexible", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T01:30:00Z", reminderMinutes: 10, allowOverlap: false, missingFields: ["endAt"], conflicts: [], suggestedAction: "create_direct" });
let cache: QueryClient, enabled = true, drafts: Draft[], calls: { path: string; method: string; body: Record<string, unknown> }[], failure = false;
function Location() { const location = useLocation(); return <output data-testid="location">{location.pathname}{location.search}</output>; }
function mount() {
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(<QueryClientProvider client={cache}><MemoryRouter><AICaptureModal open onOpenChange={() => {}} /><Location /></MemoryRouter></QueryClientProvider>);
}
beforeEach(() => {
  enabled = true; failure = false; drafts = [draft("准备提纲"), draft("整理笔记")]; calls = [];
  useAuthStore.getState().setSession("capture-token", profile);
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname, body = request.method === "POST" ? await request.json() as Record<string, unknown> : {};
    calls.push({ path, method: request.method, body });
    if (path.endsWith("capabilities")) return Response.json({ ...capabilities, enabled, supportsText: enabled });
    if (path.endsWith("parse")) {
      if (failure) return Response.json({ type: "about:blank", title: "Upstream", status: 502, code: "AI_UPSTREAM_FAILED", detail: "模型暂时不可用，请稍后重试" }, { status: 502 });
      return Response.json({ transcript: "明早准备提纲", drafts, warnings: [] });
    }
    return Response.json({ item: { id: `saved-${calls.length}`, userId: profile.id }, baselineLocalDay: "2026-12-07", baselineVersion: "1" }, { status: 201 });
  }));
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

it("keeps manual entry available when AI is disabled", async () => {
  enabled = false; mount(); await screen.findByText(/AI 快录未启用/);
  expect(screen.getByRole("button", { name: "手动新建日程" })).toBeDefined();
  expect((screen.getByRole("button", { name: "解析为草稿" }) as HTMLButtonElement).disabled).toBe(true);
  expect(calls.filter(call => call.method === "POST")).toHaveLength(0);
});
it("accepts a pasted screenshot, sends the attachment, and writes nothing during parse", async () => {
  mount(); await screen.findByText(/支持文字、图片/);
  fireEvent.paste(screen.getByLabelText("录入内容"), { clipboardData: { items: [{ kind: "file", type: "image/png", getAsFile: () => new File(["png"], "clipboard.png", { type: "image/png" }) }] } });
  await screen.findByText("图片 1");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" }));
  await screen.findByDisplayValue("准备提纲");
  expect(calls.find(call => call.path.endsWith("parse"))?.body.attachments).toEqual([{ kind: "image", mimeType: "image/jpeg", dataBase64: "anBlZw==" }]);
  expect(calls.filter(call => call.path.endsWith("/items"))).toHaveLength(0);
});
it("requires explicit review and creates only selected drafts, retaining the saved result", async () => {
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "明早准备提纲，再整理笔记");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" }));
  await screen.findByDisplayValue("准备提纲");
  await userEvent.click(screen.getByLabelText("选择草稿 2"));
  await userEvent.click(screen.getByRole("button", { name: "确认录入 1 项" }));
  await screen.findByText("已录入日历");
  const writes = calls.filter(call => call.path.endsWith("/items"));
  expect(writes).toHaveLength(1); expect(writes[0].body.title).toBe("准备提纲");
  expect(screen.getByDisplayValue("整理笔记")).toBeDefined();
});
it("passes reviewed drafts back for a correction without silently saving", async () => {
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "明早工作");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" })); await screen.findByDisplayValue("准备提纲");
  await userEvent.type(screen.getByLabelText("录入内容"), "第二项改为下午");
  await userEvent.click(screen.getByRole("button", { name: "更新草稿" }));
  await waitFor(() => expect(calls.filter(call => call.path.endsWith("parse"))).toHaveLength(2));
  expect(calls.filter(call => call.path.endsWith("parse"))[1].body.previousDrafts).toHaveLength(2);
  expect(calls.filter(call => call.path.endsWith("/items"))).toHaveLength(0);
});
it("shows conflicts, honest energy source and routes urgent drafts to Rescue with prefill", async () => {
  const urgent = { ...draft("紧急修复"), category: "urgent" as const, suggestedAction: "trigger_rescue" as const, conflicts: [{ itemId: "existing", title: "评审会议", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:00:00Z", flexibility: "hard_locked" as const, isHardConflict: true }], energyAdvice: { predictedScore: 45, tier: "strained" as const, dataFreshness: "baseline_only" as const, summary: "仅节律基线估算" }, rescuePrefill: { day: "2026-12-07", triggerReason: "urgent_task" as const, urgentTask: { title: "紧急修复", durationMinutes: 30, cognitiveLoad: "medium" as const, deadlineAt: "2026-12-07T10:00:00Z" } } };
  drafts = [urgent]; mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "安排紧急修复");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" }));
  await screen.findByText(/评审会议/); expect(screen.getByText(/仅节律基线估算/)).toBeDefined();
  expect((screen.getByRole("button", { name: "确认录入 0 项" }) as HTMLButtonElement).disabled).toBe(true);
  await userEvent.click(screen.getByRole("button", { name: "进入救援重排" }));
  expect(screen.getByTestId("location").textContent).toContain("rescue=1");
  expect(screen.getByTestId("location").textContent).toContain("title=");
});
it("retains input and shows provider errors", async () => {
  failure = true; mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "明天开会");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" }));
  await screen.findByText("模型暂时不可用，请稍后重试");
  expect((screen.getByLabelText("录入内容") as HTMLTextAreaElement).value).toBe("明天开会");
});

it("requires a fresh server review after editing a draft", async () => {
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "明早准备提纲");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" }));
  const title = await screen.findByDisplayValue("准备提纲");
  await userEvent.type(title, "并讨论");
  expect((screen.getByRole("button", { name: "确认录入 2 项" }) as HTMLButtonElement).disabled).toBe(true);
  expect((screen.getByRole("button", { name: "更新草稿" }) as HTMLButtonElement).disabled).toBe(false);
  await userEvent.click(screen.getByRole("button", { name: "更新草稿" }));
  await waitFor(() => expect(calls.filter(call => call.path.endsWith("parse"))).toHaveLength(2));
  const previous = calls.filter(call => call.path.endsWith("parse"))[1].body.previousDrafts as Draft[];
  expect(previous[0].title).toBe("准备提纲并讨论");
  expect(calls.filter(call => call.path.endsWith("/items"))).toHaveLength(0);
});

it("requires explicit overlap consent and sends it only after confirmation", async () => {
  drafts = [{ ...draft("普通软重叠"), suggestedAction: "confirm_overlap", conflicts: [{ itemId: "soft", title: "可调整事务", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:00:00Z", flexibility: "flexible", isHardConflict: false }] }];
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "整理资料");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" })); await screen.findByDisplayValue("普通软重叠");
  expect((screen.getByRole("button", { name: "确认录入 1 项" }) as HTMLButtonElement).disabled).toBe(true);
  await userEvent.click(screen.getByLabelText(/我已核对，允许与上述日程重叠/));
  await userEvent.click(screen.getByRole("button", { name: "确认录入 1 项" })); await screen.findByText("已录入日历");
  expect(calls.find(call => call.path.endsWith("/items"))?.body.allowOverlap).toBe(true);
});

it("stops the batch after an uncertain network result and excludes it from later corrections", async () => {
  const fetcher = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (...args: Parameters<typeof fetch>) => {
    const request = args[0] as Request;
    if (new URL(request.url).pathname.endsWith("/items") && request.method === "POST") { calls.push({ path: new URL(request.url).pathname, method: request.method, body: await request.json() }); throw new TypeError("connection lost"); }
    return fetcher(...args);
  }));
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "提纲与笔记");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" })); await screen.findByDisplayValue("准备提纲");
  await userEvent.click(screen.getByRole("button", { name: "确认录入 2 项" }));
  await screen.findByText(/保存结果尚未确认/);
  expect(calls.filter(call => call.path.endsWith("/items"))).toHaveLength(1);
  await userEvent.type(screen.getByLabelText("录入内容"), "剩下的改到下午");
  await userEvent.click(screen.getByRole("button", { name: "更新草稿" }));
  await waitFor(() => expect(calls.filter(call => call.path.endsWith("parse"))).toHaveLength(2));
  expect((calls.filter(call => call.path.endsWith("parse"))[1].body.previousDrafts as Draft[]).map(item => item.title)).toEqual(["整理笔记"]);
});

it("clears private text and attachments when the account changes", async () => {
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "账号一的私有输入");
  const { act } = await import("@testing-library/react");
  act(() => useAuthStore.getState().setSession("second-token", { ...profile, id: "second-user" }));
  await waitFor(() => expect((screen.getByLabelText("录入内容") as HTMLTextAreaElement).value).toBe(""));
});

it("keeps an ineligible rescue draft visible and prevents an empty rescue handoff", async () => {
  drafts = [{ ...draft("十分钟紧急任务"), suggestedAction: "trigger_rescue" }];
  mount(); await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"), "处理十分钟紧急任务");
  await userEvent.click(screen.getByRole("button", { name: "解析为草稿" }));
  await screen.findByDisplayValue("十分钟紧急任务");
  expect((screen.getByRole("button", { name: "进入救援重排" }) as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getByText(/当前时长或截止时间不符合救援要求/)).toBeDefined();
  expect(screen.getByTestId("location").textContent).not.toContain("rescue=1");
});

it("快录响应丢失后只用原键重试当前草稿，相同内容的下一项独立保存",async()=>{
  const original=vi.mocked(fetch).getMockImplementation()!;
  drafts=[draft("准备提纲"),draft("准备提纲")];
  const posts:{key:string|null;body:unknown}[]=[];
  vi.stubGlobal("fetch",vi.fn(async (...args:Parameters<typeof fetch>)=>{
    const request=args[0] as Request;
    if(new URL(request.url).pathname.endsWith("/items") && request.method==="POST"){
      posts.push({key:request.headers.get("Idempotency-Key"),body:await request.clone().json()});
      if(posts.length===1)throw new TypeError("response lost");
    }
    return original(...args);
  }));
  mount();await screen.findByText(/支持文字、图片/);
  await userEvent.type(screen.getByLabelText("录入内容"),"两次提纲");
  await userEvent.click(screen.getByRole("button",{name:"解析为草稿"}));
  await userEvent.click(await screen.findByRole("button",{name:"确认录入 2 项"}));
  await screen.findByText(/保存结果尚未确认/);
  expect(posts[0].key).toBeTruthy();
  await userEvent.click(screen.getByRole("button",{name:"重试保存第 1 项"}));
  await screen.findByText("已录入日历");
  expect(posts).toHaveLength(2);
  expect(posts[1]).toEqual(posts[0]);
  await userEvent.click(screen.getByRole("button",{name:"确认录入 1 项"}));
  await waitFor(()=>expect(posts).toHaveLength(3));
  expect(posts[2].key).not.toBe(posts[0].key);
});
