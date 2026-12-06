import { afterEach, expect, it } from "vitest";
import { useAuthStore } from "./auth-store";
import { useAssistantBridgeStore as bridge } from "./assistant-bridge-store";

const user = { id: "bridge-owner", displayName: "甲", email: "a@example.com", timezone: "Asia/Shanghai", themeMode: "light" as const, createdAt: "2026-12-06T00:00:00Z", updatedAt: "2026-12-06T00:00:00Z" };
afterEach(() => useAuthStore.getState().clearSession());
it("keeps route hints in memory and clears them when identity or session changes", () => {
  useAuthStore.getState().setSession("a", user);
  bridge.getState().syncContext({ activeRoute: "/calendar", focusedDay: "2026-12-08", selectedItemId: "selected", selectedItemTitle: "研究" });
  bridge.getState().requestLaunch({ prompt: "帮我调整", autoSend: true });
  const request = bridge.getState().launchRequest!;
  bridge.getState().consumeLaunch("other"); expect(bridge.getState().launchRequest).toBe(request);
  bridge.getState().consumeLaunch(request.id); expect(bridge.getState().launchRequest).toBeNull();
  useAuthStore.getState().setSession("refresh", user, "refresh");
  expect(bridge.getState().uiContext.focusedDay).toBe("2026-12-08");
  useAuthStore.getState().setSession("b", { ...user, id: "other" });
  expect(bridge.getState().uiContext).toEqual({});
  expect(bridge.getState().ghostPreview).toBeNull();
});
it("clears stale route selection and allows explicit removal without triggering a launch", () => {
  useAuthStore.getState().setSession("a", user);
  bridge.getState().syncContext({ activeRoute: "/calendar", focusedDay: "2026-12-08", selectedItemId: "selected" });
  bridge.getState().syncContext({ activeRoute: "/team", activeWorkspaceId: "team" });
  expect(bridge.getState().uiContext).toEqual({ activeRoute: "/team", activeWorkspaceId: "team" });
  bridge.getState().clearContext(); expect(bridge.getState().uiContext).toEqual({ activeRoute: "/team" });
  expect(bridge.getState().launchRequest).toBeNull();
});
it("clears only the owning proposal preview and refuses guest launch requests", () => {
  useAuthStore.getState().setSession("a", user);
  bridge.getState().setGhostPreview({ proposalId: "p", kind: "create_schedule", items: [] });
  bridge.getState().clearGhostPreview("old"); expect(bridge.getState().ghostPreview?.proposalId).toBe("p");
  bridge.getState().clearGhostPreview("p"); expect(bridge.getState().ghostPreview).toBeNull();
  useAuthStore.getState().clearSession();
  bridge.getState().requestLaunch({ prompt: "不应发送", autoSend: true });
  expect(bridge.getState().launchRequest).toBeNull();
});

it("keeps calendar focus one-use and isolates it from other accounts and guest sessions", () => {
  useAuthStore.getState().setSession("a", user);
  bridge.getState().requestCalendarFocus({ day: "2026-12-08", highlightItemId: "saved-item" });
  const first = bridge.getState().calendarFocus!;
  expect(first).toMatchObject({ day: "2026-12-08", highlightItemId: "saved-item" });
  bridge.getState().consumeCalendarFocus("stale");
  expect(bridge.getState().calendarFocus).toBe(first);
  bridge.getState().consumeCalendarFocus(first.id);
  expect(bridge.getState().calendarFocus).toBeNull();
  bridge.getState().requestCalendarFocus({ day: "2026-12-09" });
  useAuthStore.getState().setSession("b", { ...user, id: "other" });
  expect(bridge.getState().calendarFocus).toBeNull();
  useAuthStore.getState().clearSession();
  bridge.getState().requestCalendarFocus({ day: "2026-12-08" });
  expect(bridge.getState().calendarFocus).toBeNull();
});

it("rejects malformed calendar focus dates while preserving a valid pending focus", () => {
  useAuthStore.getState().setSession("a", user);
  bridge.getState().requestCalendarFocus({ day: "2026-12-08" });
  const valid = bridge.getState().calendarFocus;
  for (const day of ["", "2026-02-31", "invalid", "2026-12-08T00:00:00Z"]) {
    bridge.getState().requestCalendarFocus({ day });
    expect(bridge.getState().calendarFocus).toBe(valid);
  }
});
