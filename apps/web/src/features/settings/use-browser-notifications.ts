import { useEffect, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { dayRange, localDate } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { useFocusSession } from "@/features/focus/focus-session";
import { isCurrentPreferencesIdentity, useUserPreferences, type PreferencesIdentity, type UserPreferences } from "./user-preferences";

type NotificationStatus = NotificationPermission | "unsupported";
const MAX_TIMER_DELAY = 2_147_483_647;
const PERMISSION_CHANGED = "shixu:notification-permission-changed";
const DELIVERY_ERROR = "当前浏览器无法显示桌面提醒，请使用支持此功能的桌面浏览器并检查系统通知设置。";
type ReminderContext = PreferencesIdentity & { enabled: boolean; isEnabled: () => boolean; onFailure: (message: string) => void };
let activeContext: ReminderContext | null = null;
const delivered = new Set<string>();

export function getBrowserNotificationStatus(): NotificationStatus {
  if (typeof window === "undefined" || window.isSecureContext !== true || typeof Notification !== "function" || typeof Notification.requestPermission !== "function") return "unsupported";
  return Notification.permission;
}

export function broadcastBrowserNotificationPermission() {
  if (typeof window !== "undefined") window.dispatchEvent(new Event(PERMISSION_CHANGED));
}

function notificationKey(identity: PreferencesIdentity, kind: "focus" | "schedule", occurrence: string) {
  // Only occurrence identifiers are persisted; never account credentials or task content.
  return `shixu:notification:${encodeURIComponent(identity.ownerId)}:${identity.sessionEpoch}:${kind}:${encodeURIComponent(occurrence)}`;
}
function wasDelivered(key: string) {
  if (delivered.has(key)) return true;
  try { return sessionStorage.getItem(key) === "1"; } catch { return false; }
}
function canNotify(context: ReminderContext | null): context is ReminderContext {
  return Boolean(context?.enabled && context.isEnabled() && isCurrentPreferencesIdentity(context) && useAuthStore.getState().status === "authenticated" && getBrowserNotificationStatus() === "granted");
}
function deliver(context: ReminderContext, key: string, title: string, body: string) {
  if (!canNotify(context) || wasDelivered(key)) return false;
  try {
    new Notification(title, { body, tag: key });
    context.onFailure("");
    delivered.add(key);
    try { sessionStorage.setItem(key, "1"); } catch { /* In-memory deduplication still applies when storage is disabled. */ }
    return true;
  } catch {
    context.onFailure(DELIVERY_ERROR);
    return false;
  }
}

export function notifyFocusCompletion(event: PreferencesIdentity & { segmentId: string; title: string }): boolean {
  const context = activeContext;
  if (!context || context.ownerId !== event.ownerId || context.sessionEpoch !== event.sessionEpoch || !event.segmentId) return false;
  return deliver(context, notificationKey(event, "focus", event.segmentId), "专注倒计时已结束", `「${event.title}」已到达本轮专注时长。`);
}

export function notifySchedulePreStart(event: PreferencesIdentity & { item: ApiComponents["ScheduleItemDTO"] }) {
 const context = activeContext;
 if (!context || context.ownerId !== event.ownerId || context.sessionEpoch !== event.sessionEpoch) return false;
 return deliver(context, notificationKey(event, "schedule", event.item.id + ":" + event.item.startAt), "日程即将开始", "《" + event.item.title + "》即将开始，可在应用内立即开始或跳过本次自动开始。");
}

/** Mounted once in the shell, so reminders survive navigation while this page stays open. */
export function useBrowserNotifications(previewLocked = false) {
  const cache = useQueryClient();
  const { ownerId, sessionEpoch, preferences } = useUserPreferences({ enabled: !previewLocked });
  const authenticated = useAuthStore(state => state.status === "authenticated");
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai");
  const [error, setError] = useState("");
  const [now, setNow] = useState(Date.now);
  const [permission, setPermission] = useState(getBrowserNotificationStatus);
  const enabled = !previewLocked && authenticated && preferences.browserNotificationsEnabled;
  useEffect(() => { setPermission(getBrowserNotificationStatus()); }, [enabled, ownerId, sessionEpoch]);
  const run = useFocusSession(state => state.run), savedSeconds = useFocusSession(state => state.savedSeconds);
  const day = localDate(now, timezone), range = dayRange(day, timezone, 2);
  const identity = { ownerId, sessionEpoch };
  const scheduleKey = [...queryKeys.schedule.items(range.from, range.to), "notifications", ownerId, sessionEpoch];
  const schedules = useQuery({
    queryKey: scheduleKey,
    enabled: enabled && permission === "granted", staleTime: 15_000, retry: false,
    refetchInterval: enabled && permission === "granted" ? 60_000 : false,
    queryFn: async ({ signal }) => {
      if (!isCurrentPreferencesIdentity(identity)) throw new Error("账户已切换。");
      const result = unwrap(await apiClient.GET("/api/v1/schedule/items", { params: { query: range }, signal }));
      if (!isCurrentPreferencesIdentity(identity)) throw new Error("账户已切换。");
      return result;
    },
  });

  useEffect(() => {
    const context: ReminderContext = { ownerId, sessionEpoch, enabled, isEnabled: () => cache.getQueryData<UserPreferences>(queryKeys.preferences.all(ownerId, sessionEpoch))?.browserNotificationsEnabled === true, onFailure: setError };
    activeContext = context;
    setError("");
    return () => { if (activeContext === context) activeContext = null; };
  }, [ownerId, sessionEpoch, enabled, cache]);

  useEffect(() => {
    const refreshPermission = () => { setPermission(getBrowserNotificationStatus()); setNow(Date.now()); };
    document.addEventListener("visibilitychange", refreshPermission);
    window.addEventListener("focus", refreshPermission);
    window.addEventListener(PERMISSION_CHANGED, refreshPermission);
    const timer = window.setTimeout(refreshPermission, Math.min(MAX_TIMER_DELAY, Math.max(1, Date.parse(dayRange(day, timezone).to) - Date.now())));
    return () => { window.clearTimeout(timer); document.removeEventListener("visibilitychange", refreshPermission); window.removeEventListener("focus", refreshPermission); window.removeEventListener(PERMISSION_CHANGED, refreshPermission); };
  }, [day, timezone]);

  useEffect(() => {
    if (!enabled || permission !== "granted") return;
    let disposed = false, timer: ReturnType<typeof setTimeout> | undefined;
    const context: ReminderContext = { ownerId, sessionEpoch, enabled, isEnabled: () => cache.getQueryData<UserPreferences>(queryKeys.preferences.all(ownerId, sessionEpoch))?.browserNotificationsEnabled === true, onFailure: setError };
    function schedule() {
      clearTimeout(timer);
      if (disposed || !canNotify(context)) return;
      const timestamp = Date.now();
      let next = Infinity;
      for (const item of cache.getQueryData<ApiComponents["ScheduleItemListResponse"]>(scheduleKey)?.items ?? []) {
        if (item.userId !== ownerId || (item.category === "recovery" && item.reminderMinutes <= 0) || item.status === "completed" || item.status === "cancelled") continue;
        const lead = item.reminderMinutes > 0 ? item.reminderMinutes : preferences.focusLeadNoticeMinutes;
        const start = Date.parse(item.startAt), reminderAt = start - lead * 60_000;
        if (!Number.isFinite(reminderAt) || timestamp > start) continue;
        const key = notificationKey(context, "schedule", `${item.id}:${item.startAt}`);
        if (wasDelivered(key)) continue;
        if (timestamp >= reminderAt) {
          deliver(context, key, "日程即将开始", `「${item.title}」将在 ${lead} 分钟内开始。`);
        } else next = Math.min(next, reminderAt);
      }
      if (Number.isFinite(next)) timer = setTimeout(schedule, Math.min(MAX_TIMER_DELAY, Math.max(1, next - Date.now())));
    }
    async function resume() {
      if (!canNotify(context) || disposed) return;
      // Reconcile server status before considering reminders after background suspension.
      const refreshed = await schedules.refetch();
      if (disposed || !canNotify(context) || refreshed.isError) return;
      schedule();
    }
    schedule();
    const onVisible = () => { if (document.visibilityState !== "hidden") void resume(); };
    document.addEventListener("visibilitychange", onVisible);
    window.addEventListener("focus", onVisible);
    return () => { disposed = true; clearTimeout(timer); document.removeEventListener("visibilitychange", onVisible); window.removeEventListener("focus", onVisible); };
  }, [ownerId, sessionEpoch, enabled, permission, schedules.data, schedules.refetch, preferences.focusLeadNoticeMinutes, range.from, range.to, cache]);

  useEffect(() => {
    if (!enabled || permission !== "granted" || !run || run.mode !== "countdown" || run.ownerId !== ownerId || run.epoch !== sessionEpoch || !run.totalSeconds || !Number.isFinite(run.totalSeconds)) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let disposed = false;
    const deadline = run.startedAt + Math.max(0, run.totalSeconds - savedSeconds) * 1_000;
    function checkDeadline() {
      clearTimeout(timer);
      if (disposed || useFocusSession.getState().run?.key !== run!.key || !isCurrentPreferencesIdentity({ ownerId, sessionEpoch })) return;
      const remaining = deadline - Date.now();
      if (remaining > 0) timer = setTimeout(checkDeadline, Math.min(MAX_TIMER_DELAY, remaining));
      else notifyFocusCompletion({ ownerId, sessionEpoch, segmentId: run!.countdownCycleId, title: run!.title });
    }
    checkDeadline();
    document.addEventListener("visibilitychange", checkDeadline);
    return () => { disposed = true; clearTimeout(timer); document.removeEventListener("visibilitychange", checkDeadline); };
  }, [ownerId, sessionEpoch, enabled, permission, run, savedSeconds]);

  return { error, permission };
}
