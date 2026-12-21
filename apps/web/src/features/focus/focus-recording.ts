import { create } from "zustand";
import type { QueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";
import { ApiError } from "@/api/errors";
import { createLocalId } from "@/features/legacy/local-id";
import type { FocusSegment } from "./focus-session";

export type FocusRecord = Readonly<{ key: string; runKey: string; part: number; parts: number; ownerId: string; epoch: number; body: Readonly<ApiComponents["RecordFocusSessionRequest"]>; status: "pending" | "saving" | "failed" | "saved"; error?: unknown; supersededBy?: string }>;
export const useFocusRecords = create<{ records: FocusRecord[] }>(() => ({ records: [] }));
const inFlight = new Map<string, Promise<void>>();
function isCurrent(identity: { ownerId: string; epoch: number }) {
  const auth = useAuthStore.getState();
  return auth.status === "authenticated" && auth.user?.id === identity.ownerId && auth.sessionEpoch === identity.epoch;
}
function update(record: FocusRecord, status: FocusRecord["status"], error?: unknown) {
  if (!isCurrent(record)) return;
  useFocusRecords.setState(state => ({ records: state.records.map(item => item.key === record.key ? { ...item, status, error } : item) }));
}
export function queueFocusRecord(segment: FocusSegment | null, completedTask: boolean): FocusRecord | null {
  if (!segment || !isCurrent(segment)) return null;
  const previous = useFocusRecords.getState().records.find(item => item.key === segment.key);
  if (previous) return previous;
  const duration = Math.min(Math.floor(segment.seconds), Math.floor((segment.endedAt - segment.startedAt) / 1000));
  if (!Number.isFinite(duration) || duration < (completedTask ? 1 : 60)) return null;
  // A browser can remain open beyond one day. Split only when the user ends a
  // run, preserving all measured seconds and stable keys without a record loop.
  const durations: number[] = [];
  let remaining = duration;
  while (remaining > 86_400) {
    const chunk = Math.min(86_400, remaining - (completedTask ? 1 : 60));
    durations.push(chunk); remaining -= chunk;
  }
  durations.push(remaining);
  let offset = 0;
  const records = durations.map((durationSeconds, part): FocusRecord => {
    const startedAt = segment.startedAt + offset * 1000;
    offset += durationSeconds;
    const last = part === durations.length - 1;
    const body: Readonly<ApiComponents["RecordFocusSessionRequest"]> = Object.freeze({
      title: segment.title, mode: segment.mode, scheduleItemId: segment.scheduleItemId ?? null, goalId: segment.goalId ?? null,
      startedAt: new Date(startedAt).toISOString(), endedAt: new Date(last ? segment.endedAt : segment.startedAt + offset * 1000).toISOString(), durationSeconds, completedTask: last && completedTask,
    });
    return Object.freeze({ key: part === 0 ? segment.key : `${segment.key}:part:${part + 1}`, runKey: segment.key, part, parts: durations.length, ownerId: segment.ownerId, epoch: segment.epoch, body, status: "pending" });
  });
  useFocusRecords.setState(state => ({ records: [...state.records, ...records] }));
  return records[0];
}
export function sendFocusRecord(key: string, cache: QueryClient): Promise<void> {
  const existing = inFlight.get(key);
  if (existing) return existing;
  const record = useFocusRecords.getState().records.find(item => item.key === key);
  if (!record || !isCurrent(record) || record.status === "saved" || record.supersededBy) return Promise.resolve();
  update(record, "saving");
  let promise!: Promise<void>;
  promise = (async () => {
    try {
      // Bind every retry to the original account, epoch, key and immutable payload.
      if (!isCurrent(record)) return;
      const result = unwrap(await apiClient.POST("/api/v1/focus/sessions", { headers: { "Idempotency-Key": record.key }, body: record.body }));
      if (!isCurrent(record)) return;
      if (result.userId !== record.ownerId) throw new Error("专注记录响应不属于当前账户，请重试。");
      update(record, "saved");
      await Promise.all([cache.invalidateQueries({ queryKey: ["focus", record.ownerId, record.epoch] }), cache.invalidateQueries({ queryKey: ["review"] }), cache.invalidateQueries({ queryKey: queryKeys.energy.todayRoot })]);
    } catch (error) { update(record, "failed", error); }
    finally { if (inFlight.get(key) === promise) inFlight.delete(key); }
  })();
  inFlight.set(key, promise);
  return promise;
}
export function recordFocusSegment(segment: FocusSegment | null, completedTask: boolean, cache: QueryClient) {
  const record = queueFocusRecord(segment, completedTask);
  if (record) for (const part of useFocusRecords.getState().records.filter(item => item.runKey === record.runKey)) void sendFocusRecord(part.key, cache);
  return record;
}
export function canDetachRejectedFocusRecord(record: FocusRecord) {
  return !record.supersededBy && record.status === "failed" && record.error instanceof ApiError && record.error.status === 422
    && record.error.code === "VALIDATION_FAILED" && record.error.detail === "scheduleItemId and goalId must belong to the current user"
    && Boolean(record.body.scheduleItemId || record.body.goalId);
}
export function saveFocusRecordWithoutLinks(key: string, cache: QueryClient) {
  const original = useFocusRecords.getState().records.find(record => record.key === key);
  if (!original || !isCurrent(original) || !canDetachRejectedFocusRecord(original)) return;
  const nextKey = createLocalId();
  const copy: FocusRecord = Object.freeze({ ...original, key: nextKey, runKey: nextKey, part: 0, parts: 1,
    body: Object.freeze({ ...original.body, scheduleItemId: null, goalId: null }), status: "pending", error: undefined, supersededBy: undefined });
  // Preserve the rejected payload and retire its key. Only this explicit action,
  // after a definitive validation rejection, may create a different payload.
  useFocusRecords.setState(state => ({ records: [...state.records.map(record => record.key === key ? { ...record, supersededBy: nextKey } : record), copy] }));
  void sendFocusRecord(nextKey, cache);
}
useAuthStore.subscribe((auth, previous) => {
  if (auth.sessionEpoch !== previous.sessionEpoch || auth.user?.id !== previous.user?.id) {
    useFocusRecords.setState({ records: [] }); inFlight.clear();
  }
});
