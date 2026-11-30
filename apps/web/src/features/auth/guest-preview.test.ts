import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApiClient } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";
import { restoreSession } from "./session";
import { dayRange, localDate } from "@/lib/datetime";

const marker = "shixu:guest-preview";
const realUser = { id: "real-user", displayName: "正式账户", email: "real@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-11-30T00:00:00Z", updatedAt: "2026-11-30T00:00:00Z" };
beforeEach(() => { useAuthStore.getState().clearSession(); sessionStorage.clear(); localStorage.clear(); });
afterEach(() => { useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("guest session isolation", () => {
  it("enters a token-free tab-scoped guest session and exits cleanly", () => {
    useAuthStore.getState().enterGuestPreview?.();
    expect(useAuthStore.getState().status).toBe("guest");
    expect(useAuthStore.getState().user).toMatchObject({ id: "guest-preview", displayName: "游客预览", email: "guest@preview.local", themeMode: "light" });
    expect(useAuthStore.getState().accessToken).toBeNull();
    expect(sessionStorage.getItem(marker)).toBe("1");
    expect(localStorage.length).toBe(0);
    useAuthStore.getState().exitGuestPreview();
    expect(sessionStorage.getItem(marker)).toBeNull();
    expect(useAuthStore.getState()).toMatchObject({ status: "unauthenticated", user: null, accessToken: null });
  });
  it("restores a guest tab without a refresh request", async () => {
    sessionStorage.setItem(marker, "1");
    const fetcher = vi.fn().mockResolvedValue(new Response("{}", { status: 401 })); vi.stubGlobal("fetch", fetcher);
    await restoreSession();
    expect(fetcher).not.toHaveBeenCalled();
    expect(useAuthStore.getState().status).toBe("guest");
  });
  it("ignores a refresh response that was started before entering and exiting guest preview", async () => {
    let resolve!: (response: Response) => void;
    vi.stubGlobal("fetch", vi.fn(() => new Promise<Response>(done => { resolve = done; })));
    const recovery = restoreSession();
    await vi.waitFor(() => expect(resolve).toBeTypeOf("function"));
    useAuthStore.getState().enterGuestPreview(); useAuthStore.getState().exitGuestPreview();
    resolve(new Response(JSON.stringify({ accessToken: "stale-token", user: realUser }), { headers: { "Content-Type": "application/json" } }));
    await recovery;
    expect(useAuthStore.getState()).toMatchObject({ status: "unauthenticated", user: null, accessToken: null });
  });
  it.each(["setSession", "clearSession", "markUnauthenticated"] as const)("%s removes the guest marker", action => {
    sessionStorage.setItem(marker, "1");
    if (action === "setSession") useAuthStore.getState().setSession("real-token", realUser);
    else useAuthStore.getState()[action]();
    expect(sessionStorage.getItem(marker)).toBeNull();
  });
});

describe("guest API boundary", () => {
  function setup(timezone = "Asia/Shanghai") {
    vi.useFakeTimers({ toFake: ["Date"] }); vi.setSystemTime(new Date("2026-11-30T01:30:00Z"));
    useAuthStore.setState({ status: "guest", accessToken: null, user: { ...realUser, id: "guest-preview", timezone } });
    const fetcher = vi.fn().mockImplementation(async () => new Response("{}", { status: 418 }));
    return { fetcher, client: createApiClient({ baseUrl: "http://localhost", fetch: fetcher }) };
  }
  it("serves complete, explicitly labelled energy, schedule, profile and health samples without network", async () => {
    const { client, fetcher } = setup();
    const energy = unwrap(await client.GET("/api/v1/energy/today", { params: { query: { day: "2026-11-30" } } }));
    expect(energy.dataFreshness).toBe("replay_demo");
    expect(energy.diagnostics.primarySource).toBe("replay_demo");
    expect(energy.drivers.summary).toContain("游客预览演示样本");
    expect(energy.hourlyCurve).toHaveLength(24); expect(energy.focusShields.length).toBeGreaterThanOrEqual(1);
    const range = dayRange(energy.localDay, energy.timezone);
    const schedules = unwrap(await client.GET("/api/v1/schedule/items", { params: { query: range } }));
    expect(schedules.items.length).toBeGreaterThanOrEqual(3);
    expect(schedules.items.map(item => item.category)).toEqual(expect.arrayContaining(["deep_work", "meeting", "recovery"]));
    for (const item of schedules.items) { expect(localDate(item.startAt, energy.timezone)).toBe(energy.localDay); expect(item.notes).toContain("游客预览演示样本"); }
    expect(unwrap(await client.GET("/api/v1/energy/profile"))).toMatchObject({ workStartMinute: 540, workEndMinute: 1080, chronotype: "balanced", minRecoveryBufferMin: 15 });
    expect(unwrap(await client.GET("/api/v1/health"))).toMatchObject({ ok: true });
    expect(unwrap(await client.GET("/api/v1/schedule/rescue/history")).snapshots).toEqual([]);
    expect(fetcher).not.toHaveBeenCalled();
  });
  it("anchors samples to the guest timezone across UTC midnight and respects queried intervals", async () => {
    const { client, fetcher } = setup("America/Los_Angeles");
    const energy = unwrap(await client.GET("/api/v1/energy/today")); expect(energy.localDay).toBe("2026-11-29");
    const nextDay = dayRange("2026-11-30", energy.timezone);
    expect(unwrap(await client.GET("/api/v1/schedule/items", { params: { query: nextDay } })).items).toEqual([]);
    expect(fetcher).not.toHaveBeenCalled();
  });
  it("returns the current local theme from auth/me", async () => {
    const { client, fetcher } = setup(); useAuthStore.getState().setThemeMode("dark");
    expect(unwrap(await client.GET("/api/v1/auth/me"))).toMatchObject({ id: "guest-preview", themeMode: "dark" });
    expect(fetcher).not.toHaveBeenCalled();
  });
  it("projects all three privacy levels without leaking physiology or restricted titles", async () => {
    const { client, fetcher } = setup(); const { workspaces } = unwrap(await client.GET("/api/v1/workspaces"));
    expect(workspaces).toHaveLength(1); expect(workspaces[0].name).toContain("演示"); const id = workspaces[0].id;
    const members = unwrap(await client.GET("/api/v1/workspaces/{id}/members", { params: { path: { id } } })); expect(members.members).toHaveLength(3);
    const availability = unwrap(await client.GET("/api/v1/workspaces/{id}/availability", { params: { path: { id }, query: dayRange("2026-11-30", "Asia/Shanghai") } }));
    expect(availability.members.map(member => member.privacyLevel)).toEqual(["busy_only", "energy_tier", "full_title"]);
    for (const member of availability.members) {
      expect(member).not.toHaveProperty("score"); expect(member).not.toHaveProperty("hrv"); expect(member).not.toHaveProperty("heartRate");
      if (member.privacyLevel !== "full_title") expect(member.slots.every(slot => !slot.title)).toBe(true);
      if (member.privacyLevel === "busy_only") {
        expect(member.energyBuckets).toBeUndefined();
        expect(member.slots.every(slot => slot.kind === "busy")).toBe(true);
      }
    }
    expect(JSON.stringify(availability)).not.toMatch(/hrv|heartRate|sleepDuration/i);
    expect(unwrap(await client.GET("/api/v1/workspaces/{id}/meetings", { params: { path: { id } } })).meetings).toHaveLength(1);
    expect(fetcher).not.toHaveBeenCalled();
  });
  it("offers clearly labelled static rescue and meeting comparisons without changing schedules", async () => {
    const { client, fetcher } = setup(); const range = dayRange("2026-11-30", "Asia/Shanghai");
    const before = unwrap(await client.GET("/api/v1/schedule/items", { params: { query: range } }));
    const rescue = unwrap(await client.POST("/api/v1/schedule/rescue/options", { body: { day: "2026-11-30", triggerReason: "wearable_fatigue" } }));
    expect(rescue.options).toHaveLength(3); for (const option of rescue.options) expect(option.summary).toContain("游客演示方案 · 非服务端实时求解");
    const result = unwrap(await client.POST("/api/v1/workspaces/{id}/meetings/recommend", { params: { path: { id: "guest-workspace" } }, body: { title: "测试主题", cognitiveLoad: "medium", durationMinutes: 60, maxResults: 3, participantIds: ["guest-preview"], respectFocusShields: true, searchFrom: range.from, searchTo: range.to } }));
    expect(result.recommendations).toHaveLength(3); for (const option of result.recommendations) expect(option.summary).toContain("游客演示方案 · 非服务端实时求解");
    expect(unwrap(await client.GET("/api/v1/schedule/items", { params: { query: range } }))).toEqual(before);
    expect(fetcher).not.toHaveBeenCalled();
  });
  it.each([
    ["POST", "/api/v1/schedule/items"], ["PATCH", "/api/v1/schedule/items/guest-item-1"], ["DELETE", "/api/v1/schedule/items/guest-item-1"],
    ["POST", "/api/v1/schedule/rescue/apply"], ["POST", "/api/v1/schedule/rescue/undo"], ["POST", "/api/v1/workspaces/guest-workspace/meetings/confirm"],
    ["POST", "/api/v1/workspaces/guest-workspace/meetings/guest-meeting/respond"], ["POST", "/api/v1/workspaces/guest-workspace/meetings/guest-meeting/cancel"],
    ["POST", "/api/v1/workspaces"], ["POST", "/api/v1/workspaces/join"], ["POST", "/api/v1/biometrics/replay-seed"], ["PATCH", "/api/v1/auth/me"], ["PUT", "/api/v1/energy/profile"],
    ["PATCH", "/api/v1/workspaces/guest-workspace/me"], ["POST", "/api/v1/auth/ws-ticket"],
  ])("blocks %s %s locally with the specific read-only ProblemDetail", async (method, path) => {
    const { client, fetcher } = setup();
    // Exercise the same typed client's fetch boundary even for URL-expanded paths.
    const response = await client.request(method.toLowerCase() as "post", path as "/api/v1/auth/logout", { body: {} });
    expect(response.response.status).toBe(403); expect(response.response.headers.get("Content-Type")).toContain("application/problem+json");
    expect(response.error).toMatchObject({ code: "GUEST_PREVIEW_READONLY", detail: "游客预览模式为只读体验，登录正式账号后可保存更改并同步至云端。" });
    expect(fetcher).not.toHaveBeenCalled();
  });
  it("does not fall through to network for unknown read endpoints", async () => {
    const { client, fetcher } = setup(); const response = await client.GET("/api/v1/workspaces/{id}/members", { params: { path: { id: "not-a-demo-workspace" } } });
    expect(response.response.status).toBe(404); expect(fetcher).not.toHaveBeenCalled();
  });
  it("does not start an automatic refresh when a prior account's delayed 401 finishes in guest mode", async () => {
    useAuthStore.getState().setSession("expired", realUser);
    let release!: (problem: unknown) => void;
    const response = new Response("{}", { status: 401, headers: { "Content-Type": "application/problem+json" } });
    vi.spyOn(response, "clone").mockImplementation(() => ({ json: () => new Promise(resolve => { release = resolve; }) } as Response));
    const fetcher = vi.fn().mockResolvedValueOnce(response).mockImplementation(async () => new Response("{}", { status: 401 }));
    const client = createApiClient({ baseUrl: "http://localhost", fetch: fetcher });
    const pending = client.GET("/api/v1/auth/me");
    await vi.waitFor(() => expect(release).toBeTypeOf("function"));
    useAuthStore.getState().enterGuestPreview();
    release({ type: "about:blank", status: 401, title: "Expired", detail: "Expired", code: "UNAUTHORIZED" });
    await pending; expect(fetcher).toHaveBeenCalledTimes(1); expect(useAuthStore.getState().status).toBe("guest");
  });
  it("serves preview reads and gives the same write guidance while offline", async () => {
    const { client, fetcher } = setup(); const online = vi.spyOn(navigator, "onLine", "get").mockReturnValue(false);
    try {
      expect(unwrap(await client.GET("/api/v1/energy/today")).dataFreshness).toBe("replay_demo");
      expect((await client.PATCH("/api/v1/auth/me", { body: { themeMode: "dark" } })).error).toMatchObject({ code: "GUEST_PREVIEW_READONLY" });
      expect(fetcher).not.toHaveBeenCalled();
    } finally { online.mockRestore(); }
  });
  it.each(["different-user", "same-user"])("does not replay a previous session's write after %s login during delayed 401 parsing", async kind => {
    useAuthStore.getState().setSession("original-token", realUser);
    let release!: (problem: unknown) => void;
    const denied = new Response("{}", { status: 401 });
    vi.spyOn(denied, "clone").mockImplementation(() => ({ json: () => new Promise(resolve => { release = resolve; }) } as Response));
    const nextUser = { ...realUser, id: kind === "same-user" ? realUser.id : "different-user" };
    const fetcher = vi.fn().mockResolvedValueOnce(denied).mockImplementation(async () => new Response(JSON.stringify({ accessToken: "refreshed-next-token", user: nextUser }), { headers: { "Content-Type": "application/json" } }));
    const client = createApiClient({ baseUrl: "http://localhost", fetch: fetcher });
    const pending = client.PATCH("/api/v1/auth/me", { body: { displayName: "旧会话编辑" } });
    await vi.waitFor(() => expect(release).toBeTypeOf("function"));
    useAuthStore.getState().setSession("next-login-token", nextUser);
    release({ type: "about:blank", status: 401, title: "Expired", detail: "Expired", code: "UNAUTHORIZED" });
    await pending;
    expect(fetcher).toHaveBeenCalledTimes(1); expect(useAuthStore.getState().accessToken).toBe("next-login-token");
    expect(useAuthStore.getState().user?.id).toBe(nextUser.id);
  });
  it("retries a delayed same-session 401 with the already-refreshed token without a second refresh", async () => {
    useAuthStore.getState().setSession("expired-token", realUser);
    let release!: (problem: unknown) => void, expired = 0, refreshes = 0;
    const problem = { type: "about:blank", status: 401, title: "Expired", detail: "Expired", code: "UNAUTHORIZED" };
    const fetcher = vi.fn(async (input: RequestInfo | URL) => {
      const request = input instanceof Request ? input : new Request(input);
      if (new URL(request.url).pathname.endsWith("/auth/refresh")) { refreshes++; return new Response(JSON.stringify({ accessToken: "fresh-token", user: realUser }), { headers: { "Content-Type": "application/json" } }); }
      if (request.headers.get("Authorization") === "Bearer expired-token") {
        const response = new Response(JSON.stringify(problem), { status: 401, headers: { "Content-Type": "application/problem+json" } });
        if (++expired === 2) vi.spyOn(response, "clone").mockImplementation(() => ({ json: () => new Promise(resolve => { release = resolve; }) } as Response));
        return response;
      }
      return new Response(JSON.stringify(realUser), { headers: { "Content-Type": "application/json" } });
    });
    const client = createApiClient({ baseUrl: "http://localhost", fetch: fetcher });
    const first = client.PATCH("/api/v1/auth/me", { body: { displayName: "同一会话的编辑一" } });
    const second = client.PATCH("/api/v1/auth/me", { body: { displayName: "同一会话的编辑二" } });
    await vi.waitFor(() => expect(release).toBeTypeOf("function"));
    expect((await first).response.status).toBe(200);
    release(problem); expect((await second).response.status).toBe(200);
    expect(refreshes).toBe(1); expect(fetcher).toHaveBeenCalledTimes(5);
  });
  it("ends guest logout locally and permits explicit real-account login", async () => {
    const { client, fetcher } = setup();
    await client.POST("/api/v1/auth/login", { body: { email: realUser.email, password: "real-password" } }); expect(fetcher).toHaveBeenCalledTimes(1); fetcher.mockClear();
    sessionStorage.setItem(marker, "1"); const response = await client.POST("/api/v1/auth/logout", { body: {} });
    expect(response.response.status).toBe(204); expect(useAuthStore.getState().status).toBe("unauthenticated"); expect(sessionStorage.getItem(marker)).toBeNull(); expect(fetcher).not.toHaveBeenCalled();
  });
});
