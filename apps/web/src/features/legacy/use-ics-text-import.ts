import { useEffect, useRef, useState } from "react";
import { apiClient, type ApiComponents } from "@/api/client";
import { ApiError } from "@/api/errors";
import { errorMessage, unwrap } from "@/api/unwrap";
import { useImportOperation } from "@/features/calendar/use-import-operation";
import { useInvalidateSchedule } from "@/features/calendar/queries";
import { markImportDuplicates, parseIcsImport, type ImportPreviewRow } from "@/features/calendar/schedule-import-parser";
import { useAuthStore } from "@/stores/auth-store";

type RowResult = { state: "saved" | "failed" | "uncertain"; message?: string };
const maxQueryRange = 62 * 86_400_000;

// Fetch the imported intervals in contract-sized windows, including widely separated events.
function calendarWindows(rows: ImportPreviewRow[]) {
  const windows: { from: number; to: number }[] = [];
  const intervals = rows.flatMap(row => row.payload ? [{ from: Date.parse(row.payload.startAt), to: Date.parse(row.payload.endAt) }] : []).sort((a, b) => a.from - b.from);
  for (const interval of intervals) {
    const last = windows.at(-1);
    if (last && interval.to - last.from <= maxQueryRange) {
      last.to = Math.max(last.to, interval.to);
      continue;
    }
    for (let from = interval.from; from < interval.to; from += maxQueryRange) windows.push({ from, to: Math.min(interval.to, from + maxQueryRange) });
  }
  return windows;
}

export function useIcsTextImport(timezone: string) {
  const invalidate = useInvalidateSchedule();
  const [rows, setRows] = useState<ImportPreviewRow[]>([]);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [results, setResults] = useState<Record<string, RowResult>>({});
  const [reading, setReading] = useState(false), [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(), [status, setStatus] = useState("");
  const generation = useRef(0), mounted = useRef(true), submitting = useRef(false), lookup = useRef<AbortController | null>(null);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; generation.current++; lookup.current?.abort(); }; }, []);

  const saved = Object.values(results).filter(result => result.state === "saved").length;
  const failed = Object.values(results).filter(result => result.state === "failed").length;
  const operation = useImportOperation();
  const paused = rows.find(row => results[row.id]?.state === "uncertain");
  const uncertain = !!paused;
  const sourceLocked = busy || saved > 0 || uncertain;
  const eligible = rows.filter(row => row.payload && !row.duplicate && results[row.id]?.state !== "saved" && results[row.id]?.state !== "uncertain");
  const count = eligible.filter(row => selected.has(row.id)).length;

  function reset() {
    if (submitting.current || sourceLocked) return;
    generation.current++; lookup.current?.abort(); lookup.current = null;
    setRows([]); setSelected(new Set()); setResults({}); setReading(false); setError(undefined); setStatus("");
  }
  function sessionGuard(turn: number) {
    const { user, sessionEpoch } = useAuthStore.getState();
    return () => mounted.current && generation.current === turn && useAuthStore.getState().user?.id === user?.id && useAuthStore.getState().sessionEpoch === sessionEpoch;
  }
  async function parse(raw: string) {
    if (submitting.current || sourceLocked || reading || !raw.trim()) return;
    reset(); const turn = ++generation.current, current = sessionGuard(turn), controller = new AbortController();
    lookup.current = controller; setReading(true);
    try {
      if (new Blob([raw]).size > 5 * 1024 * 1024) throw new Error("ICS 文本大于 5 MB，请分批导入");
      const parsed = parseIcsImport(raw, timezone), existing = new Map<string, ApiComponents["ScheduleItemDTO"]>();
      for (const window of calendarWindows(parsed)) {
        if (!current()) return;
        const response = unwrap(await apiClient.GET("/api/v1/schedule/items", { params: { query: { from: new Date(window.from).toISOString(), to: new Date(window.to).toISOString() } }, signal: controller.signal }));
        if (!current()) return;
        if (!Array.isArray(response.items)) throw new Error("服务端未返回日程清单，请重新解析后核对。");
        for (const item of response.items) existing.set(item.id, item);
      }
      if (!current()) return;
      const marked = markImportDuplicates(parsed, [...existing.values()]);
      setRows(marked); setSelected(new Set(marked.filter(row => row.payload && !row.duplicate).map(row => row.id)));
      setStatus("预览已生成，确认前不会写入日历。");
    } catch (cause) {
      if (current()) setError(cause);
    } finally {
      if (current()) { setReading(false); lookup.current = null; }
    }
  }
  function select(id: string, checked: boolean) {
    if (busy || uncertain || !eligible.some(row => row.id === id)) return;
    setSelected(previous => { const next = new Set(previous); if (checked) next.add(id); else next.delete(id); return next; });
  }
  async function confirm(retry?: ImportPreviewRow) {
    if (submitting.current || reading || retry !== paused || (!retry && !count)) return;
    submitting.current = true; setBusy(true); setError(undefined);
    const current = sessionGuard(generation.current), pending = retry ? [retry] : eligible.filter(row => selected.has(row.id));
    let successCount = saved, failureCount = 0, unknownCount = 0;
    try {
      for (const row of pending) {
        if (!current()) return;
        const request = operation(row, !!retry);
        try {
          const response = unwrap(await apiClient.POST("/api/v1/schedule/items", request));
          if (!current()) return;
          if (!response.item?.id) throw new Error("服务端响应缺少保存确认");
          successCount++;
          setResults(previous => ({ ...previous, [row.id]: { state: "saved" } }));
          setSelected(previous => { const next = new Set(previous); next.delete(row.id); return next; });
        } catch (cause) {
          if (!current()) return;
          const unknown = !!retry || !(cause instanceof ApiError) || cause.status >= 500 || cause.status === 408;
          if (unknown) { unknownCount++; setSelected(previous => { const next = new Set(previous); next.delete(row.id); return next; }); }
          else failureCount++;
          setResults(previous => ({ ...previous, [row.id]: { state: unknown ? "uncertain" : "failed", message: cause instanceof ApiError ? errorMessage(cause) : "保存结果未确认" } }));
          if (unknown) break;
        }
      }
      if (!current()) return;
      setStatus(unknownCount ? `已成功导入 ${successCount} 条，导入已暂停。` : failureCount ? `已成功导入 ${successCount} 条，${failureCount} 条导入失败。请检查后重试；已成功的日程不会再次提交。` : `已成功导入 ${successCount} 条。`);
      await invalidate();
    } catch (cause) {
      if (current()) setError(cause);
    } finally {
      submitting.current = false;
      if (current()) setBusy(false);
    }
  }
  return { rows, selected, results, reading, busy, error, status, saved, failed, paused, uncertain, sourceLocked, count, parse, reset, select, confirm };
}

export type IcsTextImport = ReturnType<typeof useIcsTextImport>;
