import { QueryClient } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useAuthStore, type UserProfile } from "@/stores/auth-store";
import { queueFocusRecord, recordFocusSegment, sendFocusRecord, useFocusRecords } from "./focus-recording";
import type { FocusSegment } from "./focus-session";

const user: UserProfile = { id: "focus-owner", displayName: "Focus", email: "focus@example.com", timezone: "America/New_York", themeMode: "light", createdAt: "2026-12-05T00:00:00Z", updatedAt: "2026-12-05T00:00:00Z" };
let cache: QueryClient;
const segment = (seconds = 61): FocusSegment => Object.freeze({ key: crypto.randomUUID(), countdownCycleId: crypto.randomUUID(), ownerId: user.id, epoch: useAuthStore.getState().sessionEpoch, title: "真实专注", scheduleItemId: "schedule-1", goalId: "goal-1", mode: "flow", startedAt: Date.parse("2026-12-05T10:00:00Z"), endedAt: Date.parse("2026-12-05T10:00:00Z") + seconds * 1000 + 900, seconds });
beforeEach(() => { useAuthStore.getState().setSession("token", user); cache = new QueryClient(); });
afterEach(() => { useAuthStore.getState().clearSession(); cache.clear(); vi.unstubAllGlobals(); });

describe("focus segment recording", () => {
  it("preserves a run beyond 24 hours in immutable legal chunks instead of truncating it", () => {
    const original = segment(172_801);
    queueFocusRecord(original, false);
    const records = useFocusRecords.getState().records;
    expect(records.map(record => record.body.durationSeconds)).toEqual([86_400, 86_341, 60]);
    expect(records.reduce((sum, record) => sum + record.body.durationSeconds, 0)).toBe(original.seconds);
    expect(records.every(record => !record.body.completedTask && Object.isFrozen(record.body))).toBe(true);
    expect(new Set(records.map(record => record.key)).size).toBe(3);
    expect(records[0].key).toBe(original.key);
    expect(records[0].body.endedAt).toBe(records[1].body.startedAt);
    expect(records[1].body.endedAt).toBe(records[2].body.startedAt);
    expect(records[2].body.endedAt).toBe(new Date(original.endedAt).toISOString());
    queueFocusRecord(original, false);
    expect(useFocusRecords.getState().records).toHaveLength(3);
  });

  it("sends all chunks once for an explicit completion and flags only the final chunk completed", async () => {
    const original = segment(86_401), sent: Request[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { sent.push(request.clone()); return Response.json({ id: request.headers.get("Idempotency-Key"), userId: user.id, ...await request.json() }, { status: 201 }); }));
    recordFocusSegment(original, true, cache);
    await vi.waitFor(() => expect(useFocusRecords.getState().records.every(record => record.status === "saved")).toBe(true));
    expect(sent).toHaveLength(2);
    const bodies = await Promise.all(sent.map(request => request.json()));
    expect(bodies.map(body => body.durationSeconds)).toEqual([86_400, 1]);
    expect(bodies.map(body => body.completedTask)).toEqual([false, true]);
  });

  it("accepts pause only at 60 seconds and a completed task at any positive measured second", () => {
    expect(queueFocusRecord(segment(59), false)).toBeNull();
    expect(queueFocusRecord(segment(60), false)?.body.durationSeconds).toBe(60);
    expect(queueFocusRecord(segment(0), true)).toBeNull();
    expect(queueFocusRecord(segment(1), true)?.body.completedTask).toBe(true);
  });

  it("preserves the exact frozen payload and key through an unknown response and explicit retry", async () => {
    const original = segment(), record = queueFocusRecord(original, false)!;
    const attempts: Request[] = [];
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => {
      attempts.push(request.clone());
      if (attempts.length === 1) throw new Error("响应未知");
      return Response.json({ id: "stored-focus", userId: user.id, createdAt: "2026-12-05T10:01:02Z", ...await request.json() }, { status: 201 });
    }));
    await sendFocusRecord(record.key, cache);
    expect(useFocusRecords.getState().records[0].status).toBe("failed");
    expect(Object.isFrozen(record.body)).toBe(true);
    expect(queueFocusRecord(original, true)?.body).toBe(record.body);
    await sendFocusRecord(record.key, cache);
    expect(attempts).toHaveLength(2);
    expect(attempts.map(request => request.headers.get("Idempotency-Key"))).toEqual([original.key, original.key]);
    expect(await attempts[0].json()).toEqual(await attempts[1].json());
    expect(useFocusRecords.getState().records[0].status).toBe("saved");
    await sendFocusRecord(record.key, cache);
    expect(attempts).toHaveLength(2);
  });

  it("coalesces duplicate saves while a record is in flight", async () => {
    let finish!: () => void;
    const fetcher = vi.fn(async (request: Request) => { await new Promise<void>(resolve => { finish = resolve; }); return Response.json({ id: "stored", userId: user.id, ...await request.json() }, { status: 201 }); });
    vi.stubGlobal("fetch", fetcher);
    const record = queueFocusRecord(segment(), false)!;
    const first = sendFocusRecord(record.key, cache), second = sendFocusRecord(record.key, cache);
    await vi.waitFor(() => expect(finish).toBeTypeOf("function"));
    expect(fetcher).toHaveBeenCalledTimes(1);
    finish(); await Promise.all([first, second]);
    expect(useFocusRecords.getState().records[0].status).toBe("saved");
  });

  it("drops old account work and ignores a late successful response without invalidating the next account", async () => {
    let finish!: () => void;
    vi.stubGlobal("fetch", vi.fn(async (request: Request) => { await new Promise<void>(resolve => { finish = resolve; }); return Response.json({ id: "old", userId: user.id, ...await request.json() }, { status: 201 }); }));
    const invalidate = vi.spyOn(cache, "invalidateQueries");
    const record = queueFocusRecord(segment(), false)!, saving = sendFocusRecord(record.key, cache);
    await vi.waitFor(() => expect(finish).toBeTypeOf("function"));
    useAuthStore.getState().setSession("other-token", { ...user, id: "other-user" });
    finish(); await saving;
    expect(useFocusRecords.getState().records).toEqual([]);
    expect(invalidate).not.toHaveBeenCalled();
    await sendFocusRecord(record.key, cache);
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it("never sends queued data under a new login epoch or guest preview", async () => {
    const fetcher = vi.fn(); vi.stubGlobal("fetch", fetcher);
    const original = segment(), record = queueFocusRecord(original, false)!;
    useAuthStore.getState().setSession("another-login", user);
    await sendFocusRecord(record.key, cache);
    expect(queueFocusRecord(original, false)).toBeNull();
    useAuthStore.getState().enterGuestPreview();
    expect(queueFocusRecord({ ...segment(), ownerId: "guest-preview" }, false)).toBeNull();
    expect(fetcher).not.toHaveBeenCalled();
  });
});

it("刷新后只恢复同账号未确认的片段，重试沿用原键与计时", async () => {
  const original = queueFocusRecord(segment(),false)!;
  const raw = sessionStorage.getItem("shixu:focus-pending:v1");
  expect(raw).toBeTruthy();
  const fetch = vi.fn(async (request: Request) => new Response(JSON.stringify({userId:user.id,...await request.json()})));
  vi.stubGlobal("fetch",fetch);
  useAuthStore.getState().clearSession();
  expect(sessionStorage.getItem("shixu:focus-pending:v1")).toBeNull();
  sessionStorage.setItem("shixu:focus-pending:v1",raw!);
  useAuthStore.setState({status:"unknown"});
  useAuthStore.getState().setSession("fresh",user,"refresh");
  const restored = useFocusRecords.getState().records[0];
  expect(restored).toMatchObject({key:original.key,body:original.body,status:"failed"});
  expect(fetch).not.toHaveBeenCalled();
  await Promise.all([sendFocusRecord(original.key,cache),sendFocusRecord(original.key,cache)]);
  expect(fetch).toHaveBeenCalledTimes(1);
  expect(fetch.mock.calls[0][0].headers.get("Idempotency-Key")).toBe(original.key);
  expect(sessionStorage.getItem("shixu:focus-pending:v1")).toBeNull();
});

it("不恢复过期、异主或损坏片段", () => {
  const original=queueFocusRecord(segment(),false)!;
  useAuthStore.getState().clearSession();
  sessionStorage.setItem("shixu:focus-pending:v1",JSON.stringify([
    {...original,ownerId:"other"},{...original,queuedAt:Date.now()-86400000},
    {...original,body:{...original.body,durationSeconds:0}}
  ]));
  useAuthStore.setState({status:"unknown"});
  useAuthStore.getState().setSession("fresh",user,"refresh");
  expect(useFocusRecords.getState().records).toEqual([]);
});
it("标签页存储失败时保留内存中的计时并告警", () => {
  const blocked=vi.spyOn(Storage.prototype,"setItem").mockImplementation(()=>{throw new Error("quota")});
  try {
    queueFocusRecord(segment(),false);
    expect(useFocusRecords.getState().storageFailed).toBe(true);
    expect(useFocusRecords.getState().records).toHaveLength(1);
  } finally { blocked.mockRestore(); }
});
