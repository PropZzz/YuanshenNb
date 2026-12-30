import { create } from "zustand";
import type { components } from "@/api/schema";

export type UserProfile = components["schemas"]["UserProfile"];
export type ThemeMode = components["schemas"]["ThemeMode"];
export type AuthStatus = "unknown" | "authenticated" | "guest" | "unauthenticated";

export const GUEST_PREVIEW_STORAGE_KEY = "shixu:guest-preview";
export const GUEST_PREVIEW_USER: UserProfile = {
  id: "guest-preview",
  displayName: "游客预览",
  email: "guest@preview.local",
  timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || "Asia/Shanghai",
  themeMode: "light",
  createdAt: new Date().toISOString(),
  updatedAt: new Date().toISOString(),
};

// Validate the fields consumed during bootstrap before a new session replaces
// the active workspace or receives a guest draft.
export function usableSession(tokens: components["schemas"]["AuthTokensResponse"] | null | undefined) {
  return !!tokens && typeof tokens.accessToken === "string" && !!tokens.accessToken.trim() &&
    !/[\s\x00-\x1f\x7f]/.test(tokens.accessToken) &&
    usableProfile(tokens.user) && tokens.user.id !== GUEST_PREVIEW_USER.id;
}

export function usableProfile(user: UserProfile | null | undefined): user is UserProfile {
  if (!user || typeof user.id !== "string" || !user.id.trim() ||
      typeof user.displayName !== "string" || typeof user.email !== "string" ||
      typeof user.timezone !== "string" || !user.timezone.trim() ||
      !["light","dark","system"].includes(user.themeMode)) return false;
  try { new Intl.DateTimeFormat("zh-CN",{timeZone:user.timezone}); }
  catch { return false; }
  return true;
}

function guestMarker(enabled: boolean) {
  try {
    if (enabled) sessionStorage.setItem(GUEST_PREVIEW_STORAGE_KEY, "1");
    else sessionStorage.removeItem(GUEST_PREVIEW_STORAGE_KEY);
  } catch { /* Browsers may disable storage; in-memory preview still works. */ }
}

interface AuthState {
  status: AuthStatus;
  sessionEpoch: number;
  accessToken: string | null;
  user: UserProfile | null;
  themeMode: ThemeMode;
  setSession: (accessToken: string, user: UserProfile, reason?: "refresh") => void;
  enterGuestPreview: () => void;
  exitGuestPreview: () => void;
  clearSession: () => void;
  markUnauthenticated: () => void;
  setThemeMode: (mode: ThemeMode) => void;
}

const THEME_COLOR_LIGHT = "#f6f8f9";
const THEME_COLOR_DARK = "#0a1113";

export function applyThemeToDom(mode: ThemeMode): void {
  if (typeof document === "undefined") {
    return;
  }
  const prefersDark =
    typeof window !== "undefined" &&
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-color-scheme: dark)").matches;
  const isDark = mode === "dark" || (mode === "system" && prefersDark);
  document.documentElement.classList.toggle("dark", isDark);
  document.documentElement.style.colorScheme = isDark ? "dark" : "light";
  const themeMeta = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]');
  if (themeMeta) {
    themeMeta.setAttribute("content", isDark ? THEME_COLOR_DARK : THEME_COLOR_LIGHT);
  }
}

export const useAuthStore = create<AuthState>((set) => ({
  status: "unknown",
  sessionEpoch: 0,
  accessToken: null,
  user: null,
  themeMode: "system",
  setSession: (accessToken, user, reason) => {
    guestMarker(false);
    applyThemeToDom(user.themeMode);
    set(state => ({
      status: "authenticated",
      sessionEpoch: state.status === "authenticated" && state.user?.id === user.id && (reason === "refresh" || state.accessToken === accessToken) ? state.sessionEpoch : state.sessionEpoch + 1,
      accessToken,
      user,
      themeMode: user.themeMode,
    }));
  },
  enterGuestPreview: () => {
    guestMarker(true);
    applyThemeToDom(GUEST_PREVIEW_USER.themeMode);
    set(state => ({ status: "guest", sessionEpoch: state.sessionEpoch + 1, accessToken: null, user: { ...GUEST_PREVIEW_USER }, themeMode: GUEST_PREVIEW_USER.themeMode }));
  },
  exitGuestPreview: () => {
    guestMarker(false);
    applyThemeToDom("system");
    set(state => ({ status: "unauthenticated", sessionEpoch: state.sessionEpoch + 1, accessToken: null, user: null, themeMode: "system" }));
  },
  clearSession: () => {
    guestMarker(false);
    set(state => ({
      status: "unauthenticated",
      sessionEpoch: state.sessionEpoch + 1,
      accessToken: null,
      user: null,
    }));
  },
  markUnauthenticated: () => {
    guestMarker(false);
    set(state => ({
      status: "unauthenticated",
      sessionEpoch: state.sessionEpoch + 1,
      accessToken: null,
      user: null,
    }));
  },
  setThemeMode: (themeMode) => {
    applyThemeToDom(themeMode);
    set((state) => ({
      themeMode,
      user: state.user ? { ...state.user, themeMode } : null,
    }));
  },
}));

/**
 * 同步首屏主题并监听系统深/浅色偏好变化，返回清理函数。
 */
export function initThemeListener(): () => void {
  applyThemeToDom(useAuthStore.getState().themeMode);

  if (typeof window === "undefined" || typeof window.matchMedia !== "function") {
    return () => {};
  }

  const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
  const onChange = () => {
    const mode = useAuthStore.getState().themeMode;
    if (mode === "system") {
      applyThemeToDom("system");
    }
  };

  if (typeof mediaQuery.addEventListener === "function") {
    mediaQuery.addEventListener("change", onChange);
    return () => mediaQuery.removeEventListener("change", onChange);
  }
  mediaQuery.addListener(onChange);
  return () => mediaQuery.removeListener(onChange);
}

// Run even when the calendar bundle was never opened after a reload.
export const focusLiveKey = "shixu:focus-live:v1";
export const focusPendingKey = "shixu:focus-pending:v1";
export const goalDraftKey = "shixu:goal-draft:v1";
export const calendarUndoKey = "shixu:calendar-undo:v1";
useAuthStore.subscribe((next, prev) => {
  if (next.status === "guest" || next.status === "unauthenticated" ||
      (prev.status === "authenticated" && next.sessionEpoch !== prev.sessionEpoch)) {
    for (const key of [calendarUndoKey, focusLiveKey, focusPendingKey, goalDraftKey]) {
      try { sessionStorage.removeItem(key); } catch { /* Tab storage may be unavailable. */ }
    }
  }
});
