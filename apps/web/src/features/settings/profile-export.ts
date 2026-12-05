import { useEffect, useRef, useState } from "react";
import { apiClient, type ApiComponents } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { downloadText } from "@/features/legacy/local-data";
import { assertPlanningIdentity, currentPlanningIdentity, type PlanningIdentity } from "@/features/planning/queries";
import { assertGoalListResponse, assertMicrotaskListResponse } from "@/features/planning/response-validation";
import { dayRange, localDate, shiftDay } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";

type ExportKind = "week" | "account";
const limitations = "日程包含近 62 个本地自然日（含已取消），复盘仅含近 7 天每日最新已存精力、真实专注与周期汇总；目标、微任务（含归档）、心境读取当前账户全部可用记录，另含云端工作台偏好。不含专注片段原始明细。各接口依次读取，不是同一事务快照；不含原始生理样本、其他成员数据、会话凭证、本机偏好或编辑器草稿；不把计划时长作为实际专注时长。";

function safeUser(user: ApiComponents["UserProfile"]): ApiComponents["UserProfile"] {
  const { id, displayName, email, timezone, themeMode, createdAt, updatedAt } = user;
  return { id, displayName, email, timezone, themeMode, createdAt, updatedAt };
}
function assertOwner(records: { userId: string }[], ownerId: string) {
  if (!Array.isArray(records) || records.some(record => record.userId !== ownerId)) throw new Error("账户数据响应不一致，已停止导出，请重新登录后重试。");
}
function encodeCopy(value: unknown): string {
  // Future transport additions cannot silently put credentials into a file.
  const privateKeys = new Set(["accesstoken", "refreshtoken", "token", "tokenhash", "password", "passwordhash", "authorization", "cookie", "setcookie", "jwtsecret"]);
  return JSON.stringify(value, (key, entry: unknown) => privateKeys.has(key.toLowerCase().replace(/[-_]/g, "")) ? undefined : entry, 2);
}

export async function collectProfileExport(kind: ExportKind, identity: PlanningIdentity, signal: AbortSignal) {
  const current = () => { assertPlanningIdentity(identity); if (signal.aborted) throw new Error("导出已取消，请重新开始。"); };
  async function read<T>(request: Promise<{ data?: T; error?: unknown; response: Response }>) {
    current(); const result = unwrap(await request); current(); return result;
  }
  current();
  const user = await read(apiClient.GET("/api/v1/auth/me", { signal }));
  if (user.id !== identity.ownerId) throw new Error("账户资料已变化，导出已停止。");
  const today = localDate(new Date(), user.timezone), weekFrom = shiftDay(today, -6);
  const reviewSummary = await read(apiClient.GET("/api/v1/review/summary", { params: { query: { from: weekFrom, to: today } }, signal }));
  if (reviewSummary.from !== weekFrom || reviewSummary.to !== today || reviewSummary.timezone !== user.timezone) throw new Error("复盘日期与账户时区不一致，请刷新后重试。");
  const exportedAt = new Date().toISOString(), demo = useAuthStore.getState().status === "guest";
  if (kind === "week") return { filename: `时序周报-${weekFrom}.json`, content: encodeCopy({ format: "shixu-weekly-review", version: 1, exportedAt, demo, period: { from: weekFrom, to: today, timezone: user.timezone }, reviewSummary, limitations: "仅含近 7 个本地自然日的服务端复盘汇总，含实际专注分钟与每日统计，缺失快照不补值；不含专注片段原始明细或完整救援快照明细，不含密码哈希或身份令牌。" }) };

  const energyProfile = await read(apiClient.GET("/api/v1/energy/profile", { signal }));
  if (energyProfile.userId !== identity.ownerId) throw new Error("工作节律账户不一致，导出已停止。");
  const userPreferences = await read(apiClient.GET("/api/v1/auth/preferences", { signal }));
  if (userPreferences.userId !== identity.ownerId) throw new Error("工作台偏好账户不一致，导出已停止。");
  const firstDay = shiftDay(today, -61), midpoint = shiftDay(firstDay, 31);
  // The schedule endpoint limits elapsed time to 62*24h; two local 31-day
  // windows also handle autumn DST without exceeding that existing limit.
  const windows = [dayRange(firstDay, user.timezone, 31), dayRange(midpoint, user.timezone, 31)];
  const scheduleMap = new Map<string, ApiComponents["ScheduleItemDTO"]>();
  for (const window of windows) {
    const schedules = await read(apiClient.GET("/api/v1/schedule/items", { params: { query: { ...window, includeCancelled: true } }, signal }));
    assertOwner(schedules.items, identity.ownerId);
    for (const item of schedules.items) scheduleMap.set(item.id, item);
  }
  const goals = await read(apiClient.GET("/api/v1/goals", { signal }));
  assertGoalListResponse(goals, identity.ownerId, "导出目标");
  const microtasks = await read(apiClient.GET("/api/v1/microtasks", { params: { query: { includeArchived: true } }, signal }));
  assertMicrotaskListResponse(microtasks, identity.ownerId, "导出微任务");
  const moodEntries: ApiComponents["MoodEntryDTO"][] = [], cursors = new Set<string>(), ids = new Set<string>();
  let cursor: string | undefined;
  do {
    const page = await read(apiClient.GET("/api/v1/mood/entries", { params: { query: { limit: 500, ...(cursor ? { cursor } : {}) } }, signal }));
    assertOwner(page.items, identity.ownerId);
    for (const entry of page.items) {
      if (ids.has(entry.id)) throw new Error("心境分页返回了重复记录，未生成不完整副本；请重试。");
      ids.add(entry.id); moodEntries.push(entry);
    }
    cursor = page.nextCursor;
    if (cursor && (!page.items.length || cursors.has(cursor))) throw new Error("心境分页未能继续，未生成不完整副本；请重试。");
    if (cursor) cursors.add(cursor);
  } while (cursor);
  current();
  return { filename: `时序账户副本-${today}.json`, content: encodeCopy({
    format: "shixu-account-data", version: 1, exportedAt, demo,
    scope: { timezone: user.timezone, schedule: { from: firstDay, to: today, calendarDays: 62, includeCancelled: true }, review: { from: weekFrom, to: today, calendarDays: 7 }, goals: "all", microtasks: "all_including_archived", moodEntries: "all_pages" },
    privacy: "仅当前账户；不含密码哈希、身份令牌或登录会话。文件含你的个人计划与心境，请自行妥善保管。",
    data: { user: safeUser(user), energyProfile, userPreferences, scheduleItems: [...scheduleMap.values()].sort((a, b) => a.startAt.localeCompare(b.startAt) || a.id.localeCompare(b.id)), goals: goals.items, microtasks: microtasks.items, moodEntries, reviewSummary },
    limitations,
  }) };
}

export function useProfileExport() {
  const [busy, setBusy] = useState<ExportKind | null>(null), [error, setError] = useState<unknown>(null), [notice, setNotice] = useState("");
  const flight = useRef<AbortController | null>(null), mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; flight.current?.abort(); }; }, []);
  async function exportData(kind: ExportKind) {
    if (flight.current) return;
    const controller = new AbortController(), identity = currentPlanningIdentity(); flight.current = controller;
    setBusy(kind); setError(null); setNotice("");
    try {
      const file = await collectProfileExport(kind, identity, controller.signal);
      assertPlanningIdentity(identity); if (!mounted.current || controller.signal.aborted) return;
      downloadText(file.filename, file.content);
      setNotice(`${kind === "week" ? "近 7 天周报已导出" : "账户数据副本已导出"}${useAuthStore.getState().status === "guest" ? " · 游客演示数据" : ""}，不含密码哈希或身份令牌。`);
    } catch (cause) {
      if (mounted.current && !controller.signal.aborted) setError(cause);
    } finally { if (flight.current === controller) flight.current = null; if (mounted.current) setBusy(null); }
  }
  return { busy, error, notice, exportData: (kind: ExportKind) => { void exportData(kind); } };
}
