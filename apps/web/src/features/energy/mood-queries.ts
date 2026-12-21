import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { ApiError } from "@/api/errors";
import { queryKeys } from "@/api/query-keys";
import { assertSuccess, unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";

export type MoodEntry = ApiComponents["MoodEntryDTO"];
type CreateMoodEntry = ApiComponents["CreateMoodEntryRequest"];
type MoodFilters = { from?: string; to?: string; limit?: number };
// Only the explicit import path understands the retired browser format.
type LegacyMoodEntry = { id: string; at: string; emotion: MoodEntry["emotion"]; note: string; kind: MoodEntry["kind"] };
type ImportProgress = { version: 1; receipts: Record<string, string>; pending?: string };
const emotionValues: MoodEntry["emotion"][] = ["Serene", "Focused", "Fatigued", "Anxious", "Exhausted"];
const defaultFilters: MoodFilters = { limit: 500 };
const changedSession = () => new Error("账号会话已变化，本次操作已停止。");
const invalidResponse = () => new Error("云端心境响应格式异常，无法确认保存结果；请核对云端记录。输入与旧本机记录已保留。");

function validTimestamp(value: unknown): value is string {
  if (typeof value !== "string") return false;
  const parts = /^(\d{4})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d+)?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/.exec(value);
  if (!parts || !Number.isFinite(Date.parse(value))) return false;
  const year = Number(parts[1]), month = Number(parts[2]), day = Number(parts[3]);
  const leapYear = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
  return day <= [31, leapYear ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][month - 1];
}

function moodEntryResponse(value: unknown, ownerId: string): MoodEntry {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw invalidResponse();
  const entry = value as Partial<MoodEntry>;
  if (typeof entry.id !== "string" || !entry.id.trim() || entry.userId !== ownerId || !emotionValues.includes(entry.emotion as MoodEntry["emotion"]) || typeof entry.note !== "string" || Array.from(entry.note).length > 1000 || (entry.kind !== "checkin" && entry.kind !== "breathing") || !validTimestamp(entry.recordedAt) || !validTimestamp(entry.createdAt)) throw invalidResponse();
  return entry as MoodEntry;
}

function moodListResponse(value: unknown, ownerId: string): ApiComponents["MoodEntryListResponse"] {
  if (!value || typeof value !== "object" || !Array.isArray((value as Partial<ApiComponents["MoodEntryListResponse"]>).items)) throw invalidResponse();
  return { items: (value as ApiComponents["MoodEntryListResponse"]).items.map(entry => moodEntryResponse(entry, ownerId)) };
}

function parseLegacy(raw: string | null): LegacyMoodEntry[] {
  const value: unknown = JSON.parse(raw ?? "[]");
  if (!Array.isArray(value) || !value.every(item => {
    if (!item || typeof item !== "object") return false;
    const entry = item as Partial<LegacyMoodEntry>;
    return typeof entry.id === "string" && typeof entry.at === "string" && Number.isFinite(Date.parse(entry.at)) && emotionValues.includes(entry.emotion as MoodEntry["emotion"]) && typeof entry.note === "string" && entry.note.length <= 1000 && (entry.kind === "checkin" || entry.kind === "breathing");
  })) throw new Error("旧本机记录格式无法识别，原始数据已保留，请检查后重试。");
  return value as LegacyMoodEntry[];
}

function legacyFingerprint(entry: LegacyMoodEntry) {
  return JSON.stringify([entry.id, entry.at, entry.emotion, entry.note, entry.kind]);
}

function readImportProgress(key: string): ImportProgress {
  const raw = localStorage.getItem(key);
  if (!raw) return { version: 1, receipts: {} };
  const value = JSON.parse(raw) as Partial<ImportProgress> | null;
  if (!value || value.version !== 1 || !value.receipts || typeof value.receipts !== "object" || Array.isArray(value.receipts) || Object.values(value.receipts).some(id => typeof id !== "string") || (value.pending !== undefined && typeof value.pending !== "string")) throw new Error("无法读取旧记录导入进度，原始数据已保留。");
  return { version: 1, receipts: { ...value.receipts }, ...(value.pending ? { pending: value.pending } : {}) };
}

export function useCloudMoodJournal(filters: MoodFilters = defaultFilters) {
  const ownerId = useAuthStore(state => state.user?.id ?? "anonymous");
  const sessionEpoch = useAuthStore(state => state.sessionEpoch);
  const status = useAuthStore(state => state.status);
  const cache = useQueryClient();
  const rootKey = queryKeys.mood.all(ownerId, sessionEpoch);
  const queryKey = queryKeys.mood.entries(ownerId, sessionEpoch, filters);
  const mounted = useRef(true), writeBusy = useRef(false), importBusy = useRef(false);
  const storageKey = `shixu:mood-journal:${ownerId}`, progressKey = `shixu:mood-journal-import:${ownerId}`;
  const [legacy, setLegacy] = useState<{ owner: string; entries: LegacyMoodEntry[]; error?: unknown }>({ owner: storageKey, entries: [] });

  function isCurrent() {
    const current = useAuthStore.getState();
    return mounted.current && current.user?.id === ownerId && current.sessionEpoch === sessionEpoch && current.status === status;
  }
  function assertCurrent() { if (!isCurrent()) throw changedSession(); }

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      void cache.cancelQueries({ queryKey: queryKeys.mood.all(ownerId, sessionEpoch) });
      cache.removeQueries({ queryKey: queryKeys.mood.all(ownerId, sessionEpoch) });
    };
  }, [cache, ownerId, sessionEpoch]);

  useEffect(() => {
    if (status !== "authenticated") { setLegacy({ owner: storageKey, entries: [] }); return; }
    try { setLegacy({ owner: storageKey, entries: parseLegacy(localStorage.getItem(storageKey)) }); }
    catch (error) { setLegacy({ owner: storageKey, entries: [], error }); }
  }, [status, storageKey, sessionEpoch]);

  const query = useQuery({
    queryKey,
    refetchOnWindowFocus: true,
    enabled: status === "authenticated" || status === "guest",
    queryFn: async ({ signal }) => {
      assertCurrent();
      const result = unwrap(await apiClient.GET("/api/v1/mood/entries", { params: { query: filters }, signal }));
      assertCurrent();
      return moodListResponse(result, ownerId);
    },
  });

  function addToCache(entry: MoodEntry) {
    assertCurrent();
    cache.setQueryData<ApiComponents["MoodEntryListResponse"]>(queryKey, current => ({ items: [entry, ...(current?.items ?? []).filter(item => item.id !== entry.id)].sort((a, b) => Date.parse(b.recordedAt) - Date.parse(a.recordedAt)).slice(0, filters.limit ?? 100) }));
    void cache.invalidateQueries({ queryKey: rootKey });
    void cache.invalidateQueries({ queryKey: queryKeys.energy.todayRoot });
  }

  const create = useMutation({
    networkMode: "always",
    mutationKey: [...rootKey, "create"],
    mutationFn: async (body: CreateMoodEntry) => {
      assertCurrent();
      const result = unwrap(await apiClient.POST("/api/v1/mood/entries", { body }));
      assertCurrent();
      return moodEntryResponse(result, ownerId);
    },
    onSuccess: entry => { if (isCurrent()) addToCache(entry); },
  });
  const remove = useMutation({
    networkMode: "always",
    mutationKey: [...rootKey, "delete"],
    mutationFn: async (id: string) => {
      assertCurrent();
      assertSuccess(await apiClient.DELETE("/api/v1/mood/entries/{id}", { params: { path: { id } } }));
      assertCurrent();
      return id;
    },
    onSuccess: id => {
      if (!isCurrent()) return;
      cache.setQueryData<ApiComponents["MoodEntryListResponse"]>(queryKey, current => ({ items: (current?.items ?? []).filter(entry => entry.id !== id) }));
      void cache.invalidateQueries({ queryKey: rootKey });
      void cache.invalidateQueries({ queryKey: queryKeys.energy.todayRoot });
    },
  });

  const importer = useMutation({
    networkMode: "always",
    mutationKey: [...rootKey, "import"],
    mutationFn: async () => {
      assertCurrent();
      if (status !== "authenticated") throw new Error("请登录正式账号后导入旧本机记录。");
      const original = localStorage.getItem(storageKey), entries = parseLegacy(original), progress = readImportProgress(progressKey);
      if (progress.pending) throw new Error("上次导入的结果尚未确认。请先核对云端记录并备份旧记录，避免重复导入；原始本机记录已保留。");
      // Verify progress is writable before uploading anything; keep originals until every item succeeds.
      localStorage.setItem(progressKey, JSON.stringify(progress));
      for (const entry of entries) {
        assertCurrent();
        const fingerprint = legacyFingerprint(entry);
        if (progress.receipts[fingerprint]) continue;
        // A durable intent prevents duplicate uploads when a response is lost or the session changes.
        progress.pending = fingerprint;
        localStorage.setItem(progressKey, JSON.stringify(progress));
        const wasOffline = typeof navigator !== "undefined" && !navigator.onLine;
        let result: MoodEntry;
        try {
          result = moodEntryResponse(unwrap(await apiClient.POST("/api/v1/mood/entries", { body: { emotion: entry.emotion, note: entry.note, kind: entry.kind, recordedAt: entry.at } })), ownerId);
          assertCurrent();
        } catch (cause) {
          if (isCurrent() && (cause instanceof ApiError || wasOffline)) {
            delete progress.pending;
            localStorage.setItem(progressKey, JSON.stringify(progress));
          }
          throw cause;
        }
        progress.receipts[fingerprint] = result.id;
        delete progress.pending;
        localStorage.setItem(progressKey, JSON.stringify(progress));
        addToCache(result);
      }
      assertCurrent();
      if (localStorage.getItem(storageKey) !== original) throw new Error("导入期间本机记录发生变化，原始数据已保留，请重新确认后重试。");
      localStorage.removeItem(storageKey);
      localStorage.removeItem(progressKey);
      setLegacy({ owner: storageKey, entries: [] });
    },
  });

  async function record(emotion: MoodEntry["emotion"], note: string, kind: MoodEntry["kind"] = "checkin") {
    if (writeBusy.current || importBusy.current || !isCurrent()) return false;
    writeBusy.current = true;
    try { await create.mutateAsync({ emotion, note: note.trim(), kind }); return isCurrent(); }
    catch { return false; }
    finally { writeBusy.current = false; }
  }
  async function deleteEntry(id: string) {
    if (writeBusy.current || importBusy.current || !isCurrent()) return false;
    writeBusy.current = true;
    try { await remove.mutateAsync(id); return isCurrent(); }
    catch { return false; }
    finally { writeBusy.current = false; }
  }
  async function importLegacy() {
    if (importBusy.current || writeBusy.current || !isCurrent()) return false;
    importBusy.current = true;
    try { await importer.mutateAsync(); return isCurrent(); }
    catch { return false; }
    finally { importBusy.current = false; }
  }

  return {
    isGuest: status === "guest",
    entries: isCurrent() ? query.data?.items ?? [] : [],
    isPending: query.isPending, isError: query.isError, error: query.error, refetch: query.refetch,
    record, deleteEntry, importLegacy,
    isSaving: create.isPending, isDeleting: remove.isPending, isImporting: importer.isPending,
    createError: create.error, createKind: create.variables?.kind, deleteError: remove.error, importError: importer.error,
    resetDelete: remove.reset, resetImport: importer.reset,
    legacyCount: status === "authenticated" && legacy.owner === storageKey ? legacy.entries.length : 0,
    legacyError: status === "authenticated" && legacy.owner === storageKey ? legacy.error : undefined,
  };
}

export type MoodJournal = ReturnType<typeof useCloudMoodJournal>;
