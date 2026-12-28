import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { useAuthStore } from "@/stores/auth-store";
import type { Proposal } from "./queries";
import { ProposalCard } from "./proposal-card";
import { MemoryRouter } from "react-router-dom";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { ProposalGroup } from "./proposal-group";

const profile = { id: "owner", displayName: "用户", email: "ai@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
const createDraft = { title: "准备报告", notes: "", category: "routine" as const, cognitiveLoad: "medium" as const, flexibility: "flexible" as const, startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:00:00Z", reminderMinutes: 10, allowOverlap: false, missingFields: [], conflicts: [], suggestedAction: "create_direct" as const };
const item = { ...createDraft, id: "item-1", userId: profile.id, createdAt: profile.createdAt, updatedAt: profile.updatedAt, status: "planned" as const, durationMinutes: 60 };
let cache: QueryClient, calls: { path: string; method: string; key?: string | null; expected?: string | null; strict?: string | null }[], markFails: boolean;
function mount(proposal: Proposal) { cache = new QueryClient({ defaultOptions: { queries: { retry: false } } }); render(<MemoryRouter><QueryClientProvider client={cache}><ProposalCard proposal={proposal} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>); }
beforeEach(() => {
  calls = []; markFails = false; sessionStorage.clear(); useAuthStore.getState().setSession("token", profile);
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname; calls.push({ path, method: request.method, key: request.headers.get("Idempotency-Key"), expected: request.headers.get("X-Expected-Updated-At"), strict: request.headers.get("X-Require-Conflict-Free") });
    if (path.includes("/proposals/")) return markFails ? Response.json({ status: 500 }, { status: 500 }) : Response.json({ id: "p", status: "applied" });
    if (request.method === "GET" && path.endsWith("/items")) return Response.json({ items: [item] });
    if (request.method === "DELETE") return new Response(null, { status: 204 });
    if (path.endsWith("/apply")) return Response.json({ snapshotId: "snapshot" });
    if (path.endsWith("/confirm")) return Response.json({ proposal: { id: "meeting" } });
    if (path.endsWith("/parse")) return Response.json({ transcript: "", drafts: [createDraft], warnings: [] });
    return Response.json({ item: { id: "saved" } });
  }));
});

it.each([
  [{ kind: "update_schedule", item, update: { startAt: "2026-12-07T02:00:00Z", endAt: "2026-12-07T03:00:00Z" } }, "/api/v1/schedule/items/item-1", "PATCH"],
  [{ kind: "cancel_schedule", item }, "/api/v1/schedule/items/item-1", "DELETE"],
  [{ kind: "apply_rescue", rescueRequest: { day: "2026-12-07", triggerReason: "wearable_fatigue" }, rescueOptions: { day: "2026-12-07", baselineVersion: "real-baseline", options: [{ strategy: "protect_recovery", feasible: true, movedCount: 1, deferredCount: 0, recoveryMinutes: 30, overdueRiskCount: 0, summary: "保留恢复", optionHash: "server-hash", diffItems: [] }] } }, "/api/v1/schedule/rescue/apply", "POST"],
  [{ kind: "confirm_meeting", workspaceId: "team", meeting: { title: "团队评审", cognitiveLoad: "medium", startAt: createDraft.startAt, endAt: createDraft.endAt, participantIds: [profile.id] } }, "/api/v1/workspaces/team/meetings/confirm", "POST"],
] as const)("confirms %s through the existing business endpoint", async (payload, path, method) => {
  mount({ id: "p", status: "pending", summary: "服务端提案", conflicts: [], ...structuredClone(payload) } as Proposal);
  expect(calls).toHaveLength(0);
  await userEvent.click(screen.getByRole("button", { name: "确认执行" }));
  await screen.findByText("已执行");
  expect(calls.some(call => call.path === path && call.method === method)).toBe(true);
  const mutation = calls.find(call => call.path === path && call.method === method)!;
  expect(mutation.strict).toBe(method==="PATCH"?"true":null);
  if (method === "POST") expect(mutation.key).toBe("p");
  else expect(mutation.expected).toBe(item.updatedAt);
});
afterEach(() => { cleanup(); cache?.clear(); useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); });

it("writes only after explicit confirmation then persists proposal state", async () => {
  mount({ id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft });
  expect(calls).toHaveLength(0);
  await userEvent.click(screen.getByRole("button", { name: "确认执行" })); await screen.findByText("已执行");
  expect(calls.map(c => c.path)).toEqual(["/api/v1/schedule/items", "/api/v1/assistant/sessions/session/messages/message/proposals/p"]);
  expect(calls[0].strict).toBe("true");
});
it("rechecks a quick time shift before allowing explicit execution", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let shifted: typeof createDraft | undefined;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.endsWith("/parse")) {
      const body = await request.json();
      expect(body.text ?? "").toBe("");
      shifted = body.previousDrafts[0];
      return Response.json({ transcript: "", drafts: [shifted], warnings: [] });
    }
    return original(request);
  }));
  mount({ id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "推后 30 分钟" }));
  await waitFor(() => expect(shifted?.startAt).toBe("2026-12-07T01:30:00.000Z"));
  expect(shifted?.endAt).toBe("2026-12-07T02:30:00.000Z");
  expect(calls.some(call => call.path.endsWith("/schedule/items"))).toBe(false);
  await waitFor(() => expect((screen.getByRole("button", { name: "确认执行" }) as HTMLButtonElement).disabled).toBe(false));
});
it("locates an applied schedule using the bridge", async () => {
  mount({ id: "p", kind: "create_schedule", status: "applied", appliedResourceId: "saved", summary: "安排报告", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "在日历中查看" }));
  expect(useAssistantBridgeStore.getState().calendarFocus).toMatchObject({ day: "2026-12-07", highlightItemId: "saved" });
  expect(calls).toHaveLength(0);
});
it("uses the authoritative applied draft after a remote device executes an already mounted card", async () => {
  const proposal: Proposal = { id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft };
  const actualDraft = { ...createDraft, startAt: "2026-12-08T01:00:00Z", endAt: "2026-12-08T02:00:00Z" };
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const element = (value: Proposal) => <MemoryRouter><QueryClientProvider client={cache}><ProposalCard proposal={value} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>;
  const view = render(element(proposal));
  await userEvent.type(screen.getByLabelText("标题"), "本机草稿");
  view.rerender(element({ ...proposal, createDraft: { ...createDraft, title: "另一端待确认草稿" } }));
  expect((screen.getByLabelText("标题") as HTMLInputElement).value).toBe("准备报告本机草稿");
  view.rerender(element({ ...proposal, status: "applied", appliedResourceId: "remote-saved", createDraft: actualDraft }));
  expect(screen.getByText("2026-12-08 09:00–10:00")).toBeDefined();
  expect((screen.getByLabelText("标题") as HTMLInputElement).value).toBe("准备报告");
  await userEvent.click(screen.getByRole("button", { name: "在日历中查看" }));
  expect(useAssistantBridgeStore.getState().calendarFocus).toMatchObject({ day: "2026-12-08", highlightItemId: "remote-saved" });
});
it("reconciles a lost undo response using the actual cross-day draft range", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let shifted = { ...createDraft }, deleted = false;
  const reads: string[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    const path = new URL(request.url).pathname;
    if (path.endsWith("/parse")) { shifted = (await request.json()).previousDrafts[0]; return Response.json({ transcript: "", drafts: [shifted], warnings: [] }); }
    if (path.endsWith("/schedule/items") && request.method === "POST") return Response.json({ item: { ...item, ...shifted, id: "saved" } });
    if (path.endsWith("/schedule/items") && request.method === "GET") {
      const from = new URL(request.url).searchParams.get("from")!; reads.push(from);
      return Response.json({ items: from === shifted.startAt ? [{ ...item, ...shifted, id: "saved", status: deleted ? "cancelled" : "planned" }] : [] });
    }
    if (request.method === "DELETE") { deleted = true; throw new TypeError("response lost after deleting"); }
    return original(request);
  }));
  mount({ id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "挪到明天此时" }));
  await waitFor(() => expect((screen.getByRole("button", { name: "确认执行" }) as HTMLButtonElement).disabled).toBe(false));
  await userEvent.click(screen.getByRole("button", { name: "确认执行" }));
  await screen.findByText("已执行");
  await userEvent.click(screen.getByRole("button", { name: "撤销本次执行" }));
  await userEvent.click(screen.getByRole("button", { name: "确认撤销" }));
  await screen.findByRole("button", { name: "核对撤销结果" });
  await userEvent.click(screen.getByRole("button", { name: "核对撤销结果" }));
  await screen.findByText("已撤销");
  expect(reads).toEqual([shifted.startAt, shifted.startAt]);
  expect(shifted.startAt).toBe("2026-12-08T01:00:00.000Z");
  expect(JSON.parse(sessionStorage.getItem("shixu.assistant.receipt:owner:p")!).state).toBe("reverted");
});
it("locates historical rescue by its day without guessing a schedule from an unrecorded strategy", async () => {
  mount({ id: "p", kind: "apply_rescue", status: "applied", appliedResourceId: "snapshot", summary: "救援已执行", conflicts: [], rescueRequest: { day: "2026-12-07", triggerReason: "wearable_fatigue" }, rescueOptions: { day: "2026-12-07", baselineVersion: "saved", options: [{ strategy: "protect_recovery", feasible: true, movedCount: 1, deferredCount: 0, recoveryMinutes: 30, overdueRiskCount: 0, energyMatchScore: 80, fatigueRiskLevel: "low", recommended: false, explanationTags: [], summary: "候选策略", optionHash: "hash", diffItems: [{ itemId: "unverified-choice", title: "候选日程", category: "routine", cognitiveLoad: "medium", flexibility: "flexible", op: "move", reasonCode: "recovery", reasonLabel: "恢复", afterStartAt: "2026-12-08T01:00:00Z", afterEndAt: "2026-12-08T02:00:00Z" }] }] } });
  await userEvent.click(screen.getByRole("button", { name: "在日历中查看" }));
  expect(useAssistantBridgeStore.getState().calendarFocus).toMatchObject({ day: "2026-12-07" });
  expect(useAssistantBridgeStore.getState().calendarFocus?.highlightItemId).toBeUndefined();
});
it("previews on hover or explicit navigation without saving and clears after execution", async () => {
  mount({ id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft });
  const card=screen.getByRole("article",{name:"新建日程"});
  fireEvent.mouseEnter(card); expect(useAssistantBridgeStore.getState().ghostPreview?.proposalId).toBe("p");
  fireEvent.mouseLeave(card); expect(useAssistantBridgeStore.getState().ghostPreview).toBeNull();
  await userEvent.click(screen.getByRole("button",{name:"在日历预览"}));
  fireEvent.mouseLeave(card); expect(useAssistantBridgeStore.getState().ghostPreview?.items[0].startAt).toBe(createDraft.startAt);
  expect(calls).toHaveLength(0);
  await userEvent.click(screen.getByRole("button",{name:"确认执行"}));
  await screen.findByText("已执行");
  await waitFor(()=>expect(useAssistantBridgeStore.getState().ghostPreview).toBeNull());
});
it("keeps a pinned ghost aligned with the currently edited draft", async () => {
  mount({id:"p",kind:"create_schedule",status:"pending",summary:"安排报告",conflicts:[],createDraft});
  await userEvent.click(screen.getByRole("button",{name:"在日历预览"}));
  await userEvent.click(screen.getByText("微调日程"));
  await userEvent.type(screen.getByLabelText("标题"),"与复盘");
  expect(useAssistantBridgeStore.getState().ghostPreview?.items[0].title).toBe("准备报告与复盘");
  expect(calls).toHaveLength(0);
});
it("updates a pinned rescue preview when selecting another server strategy", async () => {
  const option = (strategy: "protect_recovery" | "minimize_changes", startAt: string, endAt: string) => ({ strategy, feasible:true, movedCount:1,deferredCount:0,recoveryMinutes:30,overdueRiskCount:0,energyMatchScore:80,fatigueRiskLevel:"low" as const,recommended:false,explanationTags:[],summary:strategy,optionHash:strategy,diffItems:[{itemId:item.id,title:item.title,category:item.category,cognitiveLoad:item.cognitiveLoad,flexibility:item.flexibility,op:"move" as const,reasonCode:"recovery",beforeStartAt:item.startAt,beforeEndAt:item.endAt,afterStartAt:startAt,afterEndAt:endAt,reasonLabel:"保留恢复"}] });
  mount({id:"p",kind:"apply_rescue",status:"pending",summary:"重排",conflicts:[],rescueRequest:{day:"2026-12-07",triggerReason:"wearable_fatigue"},rescueOptions:{day:"2026-12-07",baselineVersion:"real",options:[option("protect_recovery","2026-12-07T03:00:00Z","2026-12-07T04:00:00Z"),option("minimize_changes","2026-12-07T06:00:00Z","2026-12-07T07:00:00Z")]}});
  await userEvent.click(screen.getByRole("button",{name:"在日历预览"}));
  await userEvent.click(screen.getAllByRole("radio")[1]);
  expect(useAssistantBridgeStore.getState().ghostPreview?.items.find(row=>row.variant==="move_to")?.startAt).toBe("2026-12-07T06:00:00Z");
  expect(calls).toHaveLength(0);
});
it("retries state marking without repeating a successful calendar creation", async () => {
  markFails = true; mount({ id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "确认执行" })); await screen.findByRole("button", { name: "同步执行状态" });
  markFails = false; await userEvent.click(screen.getByRole("button", { name: "同步执行状态" })); await screen.findByText("已执行");
  expect(calls.filter(c => c.path === "/api/v1/schedule/items")).toHaveLength(1);
});
it("requires a fresh server review after inline edits and does not silently save", async () => {
  mount({ id: "p", kind: "create_schedule", status: "pending", summary: "安排报告", conflicts: [], createDraft });
  await userEvent.click(screen.getByText("微调日程"));
  await userEvent.type(screen.getByLabelText("标题"), "和讨论");
  expect((screen.getByRole("button", { name: "确认执行" }) as HTMLButtonElement).disabled).toBe(true);
  await userEvent.click(screen.getByRole("button", { name: "核对冲突并更新" }));
  await waitFor(() => expect(calls.some(c => c.path.endsWith("/parse"))).toBe(true));
  expect(calls.filter(c => c.path === "/api/v1/schedule/items")).toHaveLength(0);
});

it("blocks a hard create conflict even when overlap consent was already present", () => {
  const conflict = { itemId: "hard", title: "不可移动会议", startAt: createDraft.startAt, endAt: createDraft.endAt, flexibility: "hard_locked" as const, isHardConflict: true };
  mount({ id: "p", kind: "create_schedule", status: "pending", summary: "重叠建议", conflicts: [conflict], createDraft: { ...createDraft, conflicts: [conflict], suggestedAction: "confirm_overlap", allowOverlap: true } });
  expect((screen.getByRole("button", { name: "确认执行" }) as HTMLButtonElement).disabled).toBe(true);
});

it("follows cached workspace names without fetching or exposing an UUID", () => {
  cache = new QueryClient(); cache.setQueryData(["workspaces"], { workspaces: [{ id: "team", name: "研究小组" }] });
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalCard proposal={{ id: "p", kind: "confirm_meeting", status: "pending", summary: "团队会议", conflicts: [], workspaceId: "team", meeting: { title: "评审", cognitiveLoad: "medium", startAt: createDraft.startAt, endAt: createDraft.endAt, participantIds: [profile.id] } }} sessionId="s" messageId="m" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  expect(screen.getByText("研究小组")).toBeDefined();
  act(() => cache.setQueryData(["workspaces"], { workspaces: [{ id: "team", name: "更新后的研究组" }] }));
  expect(screen.getByText("更新后的研究组")).toBeDefined();
  expect(calls).toHaveLength(0);
});

it("synchronizes a saved rescue receipt even if the original options have no feasible strategy", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "saved", resourceId: "snapshot" }));
  mount({ id: "p", kind: "apply_rescue", status: "pending", summary: "旧救援建议", conflicts: [], rescueRequest: { day: "2026-12-07", triggerReason: "wearable_fatigue" }, rescueOptions: { day: "2026-12-07", baselineVersion: "old", options: [] } });
  await userEvent.click(screen.getByRole("button", { name: "同步执行状态" }));
  await screen.findByText("已执行");
  expect(calls.filter(call => call.path.endsWith("/apply"))).toHaveLength(0);
});

it("batch confirms safe cards serially, skips soft conflicts and isolates failures", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "POST" && request.headers.get("Idempotency-Key") === "p2" ? Response.json({ type: "about:blank", title: "Conflict", code: "CONFLICT", status: 409, detail: "第二项版本冲突" }, { status: 409 }) : original(request)));
  const proposals: Proposal[] = ["p1", "p2", "p3"].map(id => ({ id, kind: "create_schedule", status: "pending", summary: id, conflicts: [], createDraft }));
  proposals.push({ ...proposals[0], id: "soft", conflicts: [{ itemId: "soft-item", title: "可移动安排", startAt: createDraft.startAt, endAt: createDraft.endAt, flexibility: "flexible", isHardConflict: false }] });
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const invalidate = vi.spyOn(cache, "invalidateQueries");
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalGroup proposals={proposals} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  await userEvent.click(await screen.findByRole("button", { name: "一键确认 3 项无冲突提案" }));
  await screen.findByText("已确认 2 项，1 项未完成");
  expect(screen.getByText("第二项版本冲突")).toBeDefined();
  expect(screen.getByText("已跳过 1 项需单独核对")).toBeDefined();
  expect(calls.filter(call => call.method === "POST").map(call => call.key)).toEqual(["p1", "p3"]);
  const invalidatedKeys = invalidate.mock.calls.map(([filters]) => filters?.queryKey?.join(":"));
  expect(invalidatedKeys.filter(key => key === "schedule:items")).toHaveLength(1);
  expect(invalidatedKeys.filter(key => key === "energy:today")).toHaveLength(1);
  expect(invalidatedKeys.filter(key => key?.startsWith("goals:"))).toHaveLength(1);
  expect(invalidatedKeys.filter(key => key?.includes(":messages:"))).toHaveLength(1);
});

it.each(["create_schedule", "apply_rescue"] as const)("undoes %s only after inline confirmation and persists reverted state", async kind => {
  if (kind === "create_schedule") sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "marked", resourceId: "resource", resourceVersion: item.updatedAt }));
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "GET" && request.url.includes("/schedule/items") ? Response.json({ items: [{ ...item, id: "resource" }] }) : original(request)));
  mount({ id: "p", kind, status: "applied", appliedResourceId: "resource", summary: "已保存", conflicts: [], ...(kind === "create_schedule" ? { createDraft } : {}) });
  await userEvent.click(screen.getByRole("button", { name: "撤销本次执行" }));
  expect(calls).toHaveLength(0);
  await userEvent.click(screen.getByRole("button", { name: "确认撤销" }));
  await screen.findByText("已撤销");
  const business = calls.find(call => kind === "create_schedule" ? call.method === "DELETE" : call.path.endsWith("/rescue/undo"));
  expect(business).toBeDefined();
  if (kind === "create_schedule") expect(business?.expected).toBe(item.updatedAt);
  expect(screen.queryByRole("button", { name: "撤销本次执行" })).toBeNull();
});

it("retries only the reverted status after undo succeeds and status sync fails", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "reverted_unsynced", resourceId: "snapshot" }));
  mount({ id: "p", kind: "apply_rescue", status: "applied", appliedResourceId: "snapshot", summary: "救援", conflicts: [] });
  await userEvent.click(screen.getByRole("button", { name: "仅重试撤销状态同步" }));
  await screen.findByText("已撤销");
  expect(calls.every(call => call.path.includes("/proposals/"))).toBe(true);
});

it("blocks undo when the created resource changed and does not mistake a missing range item for deletion", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "marked", resourceId: "item-1", resourceVersion: "old-version" }));
  mount({ id: "p", kind: "create_schedule", status: "applied", appliedResourceId: "item-1", summary: "创建", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "撤销本次执行" })); await userEvent.click(screen.getByRole("button", { name: "确认撤销" }));
  await screen.findByText("此日程在执行后已修改，请到日历核对后处理");
  expect(calls.some(call => call.method === "DELETE" || call.path.includes("/proposals/"))).toBe(false);
});

it("does not undo a later edited schedule without its original creation receipt", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "GET" && request.url.includes("/schedule/items") ? Response.json({ items: [{ ...item, title: "用户后来修改的日程", updatedAt: "2026-12-06T01:00:00Z" }] }) : original(request)));
  mount({ id: "p", kind: "create_schedule", status: "applied", appliedResourceId: "item-1", summary: "创建", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "撤销本次执行" })); await userEvent.click(screen.getByRole("button", { name: "确认撤销" }));
  await screen.findByText("缺少本次执行的原始日程版本，请到日历核对后处理");
  expect(calls.some(call => call.method === "DELETE" || call.path.includes("/proposals/"))).toBe(false);
  expect(sessionStorage.getItem("shixu.assistant.receipt:owner:p")).toBeNull();
});

it("synchronizes an actual delete 404 without sending a second delete", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "marked", resourceId: "item-1", resourceVersion: item.updatedAt }));
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "DELETE" ? Response.json({ type: "about:blank", title: "Missing", status: 404, code: "NOT_FOUND", detail: "removed" }, { status: 404 }) : original(request)));
  mount({ id: "p", kind: "create_schedule", status: "applied", appliedResourceId: "item-1", summary: "创建", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "撤销本次执行" })); await userEvent.click(screen.getByRole("button", { name: "确认撤销" }));
  await screen.findByText("已撤销");
  expect(screen.getByText("日程已被删除，已同步撤销状态。")).toBeDefined();
});

it("excludes dirty drafts, receipts and high-risk cards and serializes eligible updates with creates", async () => {
  const proposals: Proposal[] = ["first", "dirty", "third"].map(id => ({ id, kind: "create_schedule", status: "pending", summary: id, conflicts: [], createDraft }));
  proposals.push({ id: "update", kind: "update_schedule", status: "pending", summary: "update", conflicts: [], item, update: { title: "调整标题" } });
  proposals.push({ id: "rescue", kind: "apply_rescue", status: "pending", summary: "rescue", conflicts: [] });
  sessionStorage.setItem("shixu.assistant.receipt:owner:first", JSON.stringify({ state: "uncertain" }));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalGroup proposals={proposals} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  const dirtyCard = screen.getAllByRole("article", { name: "新建日程" })[1];
  await userEvent.type(within(dirtyCard).getByLabelText("标题"), "改动");
  await userEvent.click(await screen.findByRole("button", { name: "一键确认 2 项无冲突提案" }));
  await screen.findByText("已确认 2 项");
  expect(calls.filter(call => call.method === "POST").map(call => call.key)).toEqual(["third"]);
  expect(calls.find(call => call.method === "PATCH" && call.path.endsWith("/items/item-1"))?.expected).toBe(item.updatedAt);
  expect(calls.filter(call => call.path.endsWith("/schedule/items") && call.method === "POST" || call.path.endsWith("/items/item-1") && call.method === "PATCH").map(call => call.strict)).toEqual(["true", "true"]);
});

it("rechecks expiry immediately before every batch write and clears the ghost once the run ends", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let release!: () => void;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "POST" && request.headers.get("Idempotency-Key") === "first") await new Promise<void>(done => { release = done; });
    return original(request);
  }));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const proposals: Proposal[] = ["first", "second"].map(id => ({ id, kind: "create_schedule", status: "pending", summary: id, conflicts: [], createDraft }));
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalGroup proposals={proposals} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  await userEvent.click(await screen.findByRole("button", { name: "一键确认 2 项无冲突提案" }));
  await waitFor(() => expect(release).toBeDefined());
  const now = Date.now(); vi.spyOn(Date, "now").mockReturnValue(now + 6 * 60_000);
  await act(async () => release());
  await screen.findByText("已确认 1 项，1 项未完成");
  expect(calls.filter(call => call.method === "POST").map(call => call.key)).toEqual(["first"]);
  expect(screen.getByText("此项已过期、已变化或需要单独核对，已跳过批量确认")).toBeDefined();
  expect(useAssistantBridgeStore.getState().ghostPreview).toBeNull();
  vi.restoreAllMocks();
});

it("stops a batch when the account changes and leaves the completed business receipt unsynced", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let release!: () => void;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "POST" && request.headers.get("Idempotency-Key") === "first") await new Promise<void>(done => { release = done; });
    return original(request);
  }));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const proposals: Proposal[] = ["first", "second"].map(id => ({ id, kind: "create_schedule", status: "pending", summary: id, conflicts: [], createDraft }));
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalGroup proposals={proposals} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  await userEvent.click(await screen.findByRole("button", { name: "一键确认 2 项无冲突提案" }));
  await waitFor(() => expect(release).toBeDefined());
  act(() => useAuthStore.getState().setSession("new", { ...profile, id: "second-owner" }));
  await act(async () => release());
  await waitFor(() => expect(JSON.parse(sessionStorage.getItem("shixu.assistant.receipt:owner:first")!)).toMatchObject({ state: "saved", resourceId: "saved" }));
  expect(calls.filter(call => call.method === "POST").map(call => call.key)).toEqual(["first"]);
  expect(calls.some(call => call.path.includes("/proposals/"))).toBe(false);
});

it("reconciles an ambiguous rescue undo from persisted snapshot history without resending undo", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "revert_uncertain", resourceId: "snapshot" }));
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.url.includes("/rescue/history")) {
      const limit = Number(new URL(request.url).searchParams.get("limit"));
      if (limit > 50) return Response.json({ type: "about:blank", title: "Validation", code: "VALIDATION_FAILED", status: 422, detail: "history limit must be at most 50" }, { status: 422 });
      return Response.json({ snapshots: [{ id: "snapshot", status: "reverted" }] });
    }
    return original(request);
  }));
  mount({ id: "p", kind: "apply_rescue", status: "applied", appliedResourceId: "snapshot", summary: "救援", conflicts: [] });
  await userEvent.click(screen.getByRole("button", { name: "核对撤销结果" }));
  await screen.findByText("已撤销");
  expect(calls.some(call => call.path.endsWith("/rescue/undo"))).toBe(false);
  expect(calls.filter(call => call.path.includes("/proposals/"))).toHaveLength(1);
});

it("does not reserve an uncertain receipt when a batch update expires during its preflight read", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!;
  let release!: () => void;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "GET" && request.url.includes("/schedule/items")) await new Promise<void>(done => { release = done; });
    return original(request);
  }));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const proposals: Proposal[] = [{ id: "update", kind: "update_schedule", status: "pending", summary: "update", conflicts: [], item, update: { title: "调整标题" } }, { id: "second", kind: "create_schedule", status: "pending", summary: "second", conflicts: [], createDraft }];
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalGroup proposals={proposals} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  await userEvent.click(await screen.findByRole("button", { name: "一键确认 2 项无冲突提案" }));
  await waitFor(() => expect(release).toBeDefined());
  const now = Date.now(); vi.spyOn(Date, "now").mockReturnValue(now + 6 * 60_000);
  await act(async () => release());
  await screen.findByText("已确认 0 项，2 项未完成");
  expect(calls.filter(call => call.method !== "GET")).toHaveLength(0);
  expect(sessionStorage.getItem("shixu.assistant.receipt:owner:update")).toBeNull();
  vi.restoreAllMocks();
});

it.each([undefined, "old-version"])("syncs a matching manually canceled schedule with creation version %s without deleting", async resourceVersion => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "marked", resourceId: "item-1", resourceVersion }));
  const original = vi.mocked(fetch).getMockImplementation()!;
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => request.method === "GET" && request.url.includes("/schedule/items") ? Response.json({ items: [{ ...item, status: "cancelled", updatedAt: "2026-12-06T01:00:00Z" }] }) : original(request)));
  mount({ id: "p", kind: "create_schedule", status: "applied", appliedResourceId: "item-1", summary: "创建", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "撤销本次执行" })); await userEvent.click(screen.getByRole("button", { name: "确认撤销" }));
  await screen.findByText("已撤销");
  expect(calls.some(call => call.method === "DELETE")).toBe(false);
  expect(calls.filter(call => call.path.includes("/proposals/"))).toHaveLength(1);
});

it("never carries old overlap consent into a safe batch create request", async () => {
  const original = vi.mocked(fetch).getMockImplementation()!, overlap: boolean[] = [];
  vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
    if (request.method === "POST" && request.url.endsWith("/schedule/items")) overlap.push((await request.clone().json()).allowOverlap);
    return original(request);
  }));
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const proposals: Proposal[] = ["first", "second"].map(id => ({ id, kind: "create_schedule", status: "pending", summary: id, conflicts: [], createDraft: { ...createDraft, allowOverlap: true } }));
  render(<MemoryRouter><QueryClientProvider client={cache}><ProposalGroup proposals={proposals} sessionId="session" messageId="message" timezone="Asia/Shanghai" reviewedAt={new Date().toISOString()} onAskRefresh={() => {}} /></QueryClientProvider></MemoryRouter>);
  await userEvent.click(await screen.findByRole("button", { name: "一键确认 2 项无冲突提案" }));
  await screen.findByText("已确认 2 项");
  expect(overlap).toEqual([false, false]);
});

it("can synchronize a local unsynced undo receipt when history already reports reverted", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "reverted_unsynced", resourceId: "snapshot" }));
  mount({ id: "p", kind: "apply_rescue", status: "reverted", appliedResourceId: "snapshot", summary: "救援", conflicts: [] });
  await userEvent.click(screen.getByRole("button", { name: "仅重试撤销状态同步" }));
  await screen.findByText("已撤销");
  expect(calls.every(call => call.path.includes("/proposals/"))).toBe(true);
  expect(JSON.parse(sessionStorage.getItem("shixu.assistant.receipt:owner:p")!).state).toBe("reverted");
});

it("can synchronize a saved local apply receipt when history already reports applied", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:owner:p", JSON.stringify({ state: "saved", resourceId: "resource", resourceVersion: item.updatedAt }));
  mount({ id: "p", kind: "create_schedule", status: "applied", appliedResourceId: "resource", summary: "创建", conflicts: [], createDraft });
  await userEvent.click(screen.getByRole("button", { name: "同步执行状态" }));
  await screen.findByText("已执行");
  expect(calls.every(call => call.path.includes("/proposals/"))).toBe(true);
  expect(JSON.parse(sessionStorage.getItem("shixu.assistant.receipt:owner:p")!)).toMatchObject({ state: "marked", resourceId: "resource", resourceVersion: item.updatedAt });
});
