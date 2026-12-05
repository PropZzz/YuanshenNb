import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useAuthStore, type UserProfile } from "@/stores/auth-store";
import { useFocusSession } from "./focus-session";

const user: UserProfile = { id: "focus-owner", displayName: "Focus", email: "focus@example.com", timezone: "America/New_York", themeMode: "light", createdAt: "2026-12-05T00:00:00Z", updatedAt: "2026-12-05T00:00:00Z" };
const meta = { title: "写真实材料", goalId: "goal-1" };

beforeEach(() => {
  vi.useFakeTimers(); vi.setSystemTime(new Date("2026-12-05T10:00:00Z"));
  useAuthStore.getState().setSession("token", user);
  useFocusSession.getState().clear();
});
afterEach(() => { useAuthStore.getState().clearSession(); vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("measured uninterrupted focus runs", () => {
  it("keeps a countdown cycle through pause/resume while work runs retain independent keys", () => {
    useFocusSession.getState().setMode("countdown");
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    const first = useFocusSession.getState().run!;
    expect(first.countdownCycleId).toEqual(expect.any(String));
    vi.advanceTimersByTime(61_000); useFocusSession.getState().pause();
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    const resumed = useFocusSession.getState().run!;
    expect(resumed.key).not.toBe(first.key);
    expect(resumed.countdownCycleId).toBe(first.countdownCycleId);
    useFocusSession.getState().pause(); useFocusSession.getState().beginRest(60, "short"); useFocusSession.getState().endRest();
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    expect(useFocusSession.getState().run?.countdownCycleId).not.toBe(first.countdownCycleId);
    useFocusSession.getState().pause(); useFocusSession.getState().choose(user.id, "schedule-2");
    useFocusSession.getState().start(user.id, "schedule-2", "2026-12-05T09:00:00Z", meta);
    expect(useFocusSession.getState().run?.countdownCycleId).not.toBe(resumed.countdownCycleId);
  });

  it("starts work, custom focus and rest on an HTTP origin without randomUUID", () => {
    const source = globalThis.crypto;
    vi.stubGlobal("crypto", { getRandomValues: source.getRandomValues.bind(source) });
    expect(() => useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta)).not.toThrow();
    expect(useFocusSession.getState().run?.key).toMatch(/^[0-9a-f-]{36}$/i);
    vi.advanceTimersByTime(61_000); useFocusSession.getState().pause();
    expect(() => useFocusSession.getState().beginRest(60, "short")).not.toThrow();
    expect(useFocusSession.getState().rest?.key).toMatch(/^[0-9a-f-]{36}$/i);
    useFocusSession.getState().endRest();
    expect(() => useFocusSession.getState().chooseCustom(user.id, { title: "HTTP自定义", totalSeconds: 1500 })).not.toThrow();
    expect(useFocusSession.getState().custom?.id).toMatch(/^custom-[0-9a-f-]{36}$/i);
  });

  it("freezes exact running seconds and a run key before the user pauses", () => {
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    const running = useFocusSession.getState().run;
    expect(running?.key).toMatch(/^[0-9a-f-]{36}$/i);
    vi.advanceTimersByTime(61_990);
    const stopped = useFocusSession.getState().pause();
    expect(stopped).toMatchObject({ key: running?.key, ownerId: user.id, epoch: useAuthStore.getState().sessionEpoch, title: meta.title, scheduleItemId: "schedule-1", goalId: meta.goalId, seconds: 61 });
    expect(stopped!.endedAt - stopped!.startedAt).toBe(61_990);
    expect(Object.isFrozen(stopped)).toBe(true);
    vi.advanceTimersByTime(90_000);
    expect(useFocusSession.getState().pause()).toBe(stopped);
    expect(useFocusSession.getState().savedSeconds).toBe(61);
  });

  it("starts a fresh segment after resume and excludes every paused second", () => {
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    vi.advanceTimersByTime(61_000); const first = useFocusSession.getState().pause();
    vi.advanceTimersByTime(120_000);
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    vi.advanceTimersByTime(12_500); const second = useFocusSession.getState().pause();
    expect(second?.key).not.toBe(first?.key);
    expect(second?.seconds).toBe(12); expect(useFocusSession.getState().savedSeconds).toBe(73);
    expect(second?.startedAt).toBe(first!.endedAt + 120_000);
  });

  it("does not restart a running segment on duplicate start clicks", () => {
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    const first = useFocusSession.getState().run;
    vi.advanceTimersByTime(2_000);
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    expect(useFocusSession.getState().run).toBe(first);
  });

  it("clears a run after a new session epoch even when the same user signs in again", () => {
    useFocusSession.getState().start(user.id, "schedule-1", "2026-12-05T09:00:00Z", meta);
    useAuthStore.getState().setSession("new-login", user);
    expect(useFocusSession.getState().run).toBeNull();
    expect(useFocusSession.getState().startedAt).toBeNull();
  });
});
