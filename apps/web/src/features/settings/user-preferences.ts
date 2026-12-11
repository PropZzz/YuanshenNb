import { useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";

export type UserPreferences = ApiComponents["UserPreferencesDTO"];
export type UserPreferencesInput = ApiComponents["UpdateUserPreferencesRequest"];
export type PreferencesIdentity = { ownerId: string; sessionEpoch: number };

export const DEFAULT_USER_PREFERENCES: Readonly<UserPreferencesInput> = Object.freeze({
  defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4,
  autoStartScheduledFocus: true, focusLeadNoticeMinutes: 5, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false,
});

export function isCurrentPreferencesIdentity(identity: PreferencesIdentity) {
  const state = useAuthStore.getState();
  return state.user?.id === identity.ownerId && state.sessionEpoch === identity.sessionEpoch && (state.status === "authenticated" || state.status === "guest");
}

function assertIdentity(identity: PreferencesIdentity) {
  if (!isCurrentPreferencesIdentity(identity)) throw new Error("账户已切换，请在当前账户重新确认偏好。");
}

export function preferencesInput(value: UserPreferencesInput): UserPreferencesInput {
  return {
    autoStartScheduledFocus: value.autoStartScheduledFocus ?? true, focusLeadNoticeMinutes: value.focusLeadNoticeMinutes ?? 5,
    defaultFocusMinutes: value.defaultFocusMinutes, shortBreakMinutes: value.shortBreakMinutes,
    longBreakMinutes: value.longBreakMinutes, longBreakInterval: value.longBreakInterval,
    autoStartNextFocus: value.autoStartNextFocus, quietDuringFocus: value.quietDuringFocus,
    browserNotificationsEnabled: value.browserNotificationsEnabled,
  };
}

function validateInput(input: UserPreferencesInput) {
  const ranges = { focusLeadNoticeMinutes: [1, 30], defaultFocusMinutes: [15, 90], shortBreakMinutes: [1, 30], longBreakMinutes: [5, 60], longBreakInterval: [2, 8] } as const;
  for (const field of Object.keys(ranges) as (keyof typeof ranges)[]) {
    const value = input[field], [min, max] = ranges[field];
    if (!Number.isInteger(value) || value < min || value > max) throw new Error(`偏好数值须为范围 ${min}–${max} 内的整数。`);
  }
  for (const field of ["autoStartScheduledFocus", "autoStartNextFocus", "quietDuringFocus", "browserNotificationsEnabled"] as const) {
    if (typeof input[field] !== "boolean") throw new Error("偏好开关格式无效，请重新加载。");
  }
}

function validateResponse(value: UserPreferences, identity: PreferencesIdentity) {
  if (value.userId !== identity.ownerId) throw new Error("偏好响应不属于当前账户，请重新加载。");
  const normalized = {...value, ...preferencesInput(value)};
  validateInput(normalized);
  return normalized;
}

export function useUserPreferences({ enabled = true }: { enabled?: boolean } = {}) {
  const ownerId = useAuthStore(state => state.user?.id ?? "anonymous");
  const sessionEpoch = useAuthStore(state => state.sessionEpoch);
  const canRead = useAuthStore(state => state.status === "authenticated" || state.status === "guest");
  const identity = { ownerId, sessionEpoch };
  const query = useQuery({
    queryKey: queryKeys.preferences.all(ownerId, sessionEpoch), enabled: enabled && canRead,
    staleTime: 60_000, retry: false,
    queryFn: async ({ signal }) => {
      assertIdentity(identity);
      const value = unwrap(await apiClient.GET("/api/v1/auth/preferences", { signal }));
      assertIdentity(identity);
      return validateResponse(value, identity);
    },
  });
  return { ...query, ownerId, sessionEpoch, preferences: query.data ? preferencesInput(query.data) : DEFAULT_USER_PREFERENCES };
}

export function usePreferencesEditor(options: { enabled?: boolean } = {}) {
  const query = useUserPreferences(options), cache = useQueryClient();
  const { ownerId, sessionEpoch } = query, identity = { ownerId, sessionEpoch };
  const identityKey = `${ownerId}:${sessionEpoch}`;
  const [edit, setEdit] = useState<{ identityKey: string; value: UserPreferencesInput } | null>(null);
  const resetVersion = useRef(0), editVersion = useRef(0);
  const latestPreferences = useRef(query.preferences);
  latestPreferences.current = query.preferences;
  const draft = edit?.identityKey === identityKey ? edit.value : query.preferences;
  const mutation = useMutation({
    mutationKey: ["save-preferences", ownerId, sessionEpoch], retry: false, networkMode: "always",
    mutationFn: async ({ input, identity: requestedIdentity }: { input: UserPreferencesInput; identity: PreferencesIdentity }) => {
      assertIdentity(requestedIdentity); validateInput(input);
      if (!query.data && useAuthStore.getState().status !== "guest") throw new Error("请先成功读取云端偏好后再保存。");
      const value = unwrap(await apiClient.PUT("/api/v1/auth/preferences", { body: preferencesInput(input) }));
      assertIdentity(requestedIdentity);
      return validateResponse(value, requestedIdentity);
    },
  });
  function setDraft(next: UserPreferencesInput | ((current: UserPreferencesInput) => UserPreferencesInput)) {
    if (!isCurrentPreferencesIdentity(identity)) return;
    mutation.reset();
    editVersion.current++;
    setEdit(current => {
      const value = current?.identityKey === identityKey ? current.value : latestPreferences.current;
      return { identityKey, value: preferencesInput(typeof next === "function" ? next(value) : next) };
    });
  }
  function cancelPendingUpdates() { resetVersion.current++; }
  function restoreDefaults() { cancelPendingUpdates(); setDraft({ ...DEFAULT_USER_PREFERENCES }); }
  async function save(next: UserPreferencesInput = draft) {
    cancelPendingUpdates();
    const savedVersion = editVersion.current;
    const value = await mutation.mutateAsync({ input: preferencesInput(next), identity });
    if (!isCurrentPreferencesIdentity(identity)) return;
    cache.setQueryData(queryKeys.preferences.all(ownerId, sessionEpoch), value);
    setEdit(current => current?.identityKey === identityKey && editVersion.current === savedVersion ? null : current);
    return value;
  }
  const currentMutation = mutation.variables?.identity.ownerId === ownerId && mutation.variables.identity.sessionEpoch === sessionEpoch;
  return {
    ...query, draft, setDraft, save, dirty: edit?.identityKey === identityKey,
    isPending: mutation.isPending && currentMutation,
    error: (currentMutation ? mutation.error : null) ?? query.error,
    isLoading: query.isLoading,
    getResetVersion: () => resetVersion.current, cancelPendingUpdates, restoreDefaults,
    reset: () => { cancelPendingUpdates(); mutation.reset(); setEdit(null); },
  };
}
