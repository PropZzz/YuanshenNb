import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { apiClient } from "@/api/client";
import { ApiError } from "@/api/errors";
import { unwrap } from "@/api/unwrap";
import { queryKeys } from "@/api/query-keys";
import { Button } from "@/components/ui/button";
import { InlineError } from "@/components/ui/states";
import { useAuthStore } from "@/stores/auth-store";
import { localWorkspaceKey, readLocalData, type LocalGoal, type LocalTask } from "@/features/legacy/local-data";
import { assertPlanningIdentity, usePlanningIdentity, type CreateGoal, type CreateMicrotask, type PlanningIdentity } from "./queries";
import { assertGoalResponse, assertMicrotaskListResponse } from "./response-validation";

type Receipt = { cloudId: string; fingerprint: string };
type ImportProgress = { version: 1; goals: Record<string, Receipt>; tasks: Record<string, Receipt>; pending?: string[] };
const progressKey = (ownerId: string) => `shixu:planning-import:v1:${ownerId}`;
const fingerprint = (item: LocalGoal | LocalTask) => JSON.stringify(item);
function readProgress(ownerId: string): ImportProgress {
  const raw = localStorage.getItem(progressKey(ownerId));
  if (!raw) return { version: 1, goals: {}, tasks: {} };
  const progress = JSON.parse(raw) as ImportProgress;
  if (progress.version !== 1 || !progress.goals || !progress.tasks) throw new Error("导入进度无法读取，旧记录已保留。请先导出备份。");
  return progress;
}
function saveProgress(identity: PlanningIdentity, progress: ImportProgress) { assertPlanningIdentity(identity); localStorage.setItem(progressKey(identity.ownerId), JSON.stringify(progress)); }

async function acknowledged<T>(identity: PlanningIdentity, progress: ImportProgress, ids: string[], request: () => Promise<T>): Promise<T> {
  // A durable intent prevents a timeout, lost response, or storage failure from silently duplicating imports.
  if (progress.pending?.length) throw new Error("上次导入的结果尚未确认。请先核对云端记录并导出旧记录备份，避免重复导入。");
  progress.pending = ids; saveProgress(identity, progress);
  const wasOffline = typeof navigator !== "undefined" && !navigator.onLine;
  try { const result = await request(); assertPlanningIdentity(identity); return result; }
  catch (cause) {
    if (cause instanceof ApiError || wasOffline) { delete progress.pending; saveProgress(identity, progress); }
    throw cause;
  }
}

export async function importLegacyPlanning(domain: "tasks" | "goals", identity: PlanningIdentity) {
  assertPlanningIdentity(identity);
  const snapshot = readLocalData(identity.ownerId), progress = readProgress(identity.ownerId);
  if (progress.pending?.length) throw new Error("上次导入的结果尚未确认。请先核对云端记录并导出旧记录备份，避免重复导入。");
  if (domain === "goals") {
    for (const goal of snapshot.goals) {
      assertPlanningIdentity(identity);
      if (progress.goals[goal.id]?.fingerprint === fingerprint(goal)) continue;
      if (progress.goals[goal.id]) throw new Error("已导入的本机目标发生变化，请在云端目标中继续编辑，避免重复创建。");
      const body: CreateGoal = { title: goal.title, description: goal.description, priority: goal.priority, steps: goal.steps, ...(goal.deadline ? { deadline: goal.deadline } : {}) };
      const item = await acknowledged(identity, progress, [goal.id], async () => unwrap(await apiClient.POST("/api/v1/goals", { body })));
      assertGoalResponse(item, identity.ownerId, "云端导入响应");
      progress.goals[goal.id] = { cloudId: item.id, fingerprint: fingerprint(goal) }; delete progress.pending; saveProgress(identity, progress);
    }
  } else {
    const remaining = snapshot.tasks.filter(task => progress.tasks[task.id]?.fingerprint !== fingerprint(task));
    if (remaining.some(task => task.goalId && !progress.goals[task.goalId])) throw new Error("请先导入目标，再导入关联的微任务；无法识别的旧目标关联不会上传。");
    if (remaining.some(task => progress.tasks[task.id])) throw new Error("已导入的本机微任务发生变化，请在云端微任务中继续编辑，避免重复创建。");
    for (let offset = 0; offset < remaining.length; offset += 100) {
      assertPlanningIdentity(identity);
      const chunk = remaining.slice(offset, offset + 100);
      const items: CreateMicrotask[] = chunk.map(task => ({ title: task.title, description: task.description, durationMinutes: task.duration, priority: task.priority, cognitiveLoad: task.load, tags: task.tags, completed: task.completed, archived: task.archived ?? false, ...(task.goalId ? { goalId: progress.goals[task.goalId].cloudId } : {}) }));
      const result = await acknowledged(identity, progress, chunk.map(task => task.id), async () => unwrap(await apiClient.POST("/api/v1/microtasks/batch", { body: { items } })));
      assertMicrotaskListResponse(result, identity.ownerId, "云端导入响应", chunk.length);
      chunk.forEach((task, index) => { progress.tasks[task.id] = { cloudId: result.items[index].id, fingerprint: fingerprint(task) }; });
      delete progress.pending; saveProgress(identity, progress);
    }
  }
  assertPlanningIdentity(identity);
  const current = readLocalData(identity.ownerId);
  const imported = new Map(snapshot[domain].map(item => [item.id, fingerprint(item)]));
  const next = { ...current, [domain]: current[domain].filter(item => imported.get(item.id) !== fingerprint(item)) };
  localStorage.setItem(localWorkspaceKey(identity.ownerId), JSON.stringify(next));
  window.dispatchEvent(new Event("shixu:local-workspace-changed"));
}

export function LegacyPlanningImport({ domain }: { domain: "tasks" | "goals" }) {
  const identity = usePlanningIdentity(), client = useQueryClient(), authenticated = useAuthStore(state => state.status === "authenticated");
  const [confirm, setConfirm] = useState(false), [pending, setPending] = useState(false), [error, setError] = useState<Error | null>(null), [notice, setNotice] = useState("");
  let count = 0, readError: Error | null = null;
  if (authenticated) { try { count = readLocalData(identity.ownerId)[domain].length; } catch (cause) { readError = cause as Error; } }
  if (!authenticated || (!count && !notice && !readError && !error)) return null;
  const label = domain === "tasks" ? "微任务" : "目标";
  async function run() {
    if (pending) return; setPending(true); setError(null);
    try {
      await importLegacyPlanning(domain, identity);
      assertPlanningIdentity(identity);
      await client.invalidateQueries({ queryKey: domain === "tasks" ? queryKeys.microtasks.all(identity.ownerId, identity.epoch) : queryKeys.goals.all(identity.ownerId, identity.epoch) });
      assertPlanningIdentity(identity); setConfirm(false); setNotice(`旧本机${label}已导入当前账户，草稿与其他本机记录已保留。`);
    } catch (cause) { setError(cause as Error); }
    finally { setPending(false); }
  }
  return <section className="legacy-card" aria-label={`旧本机${label}导入`}>
    {count > 0 && <><h3>发现 {count} 项旧本机{label}</h3><p>旧记录尚未上传。确认后将导入当前账户；全部写入成功才移除对应的旧记录。{domain === "tasks" && "有关联的微任务需先导入目标。"}</p>
      {confirm ? <div className="legacy-actions"><p>请确认将这些记录导入「{useAuthStore.getState().user?.displayName}」的云端账户。</p><Button disabled={pending} onClick={() => void run()}>{pending ? "正在导入…" : `确认导入${label}到当前账户`}</Button><Button disabled={pending} variant="ghost" onClick={() => setConfirm(false)}>暂不导入</Button></div> : <Button variant="outline" onClick={() => setConfirm(true)}>导入旧本机{label}</Button>}</>}
    <InlineError error={error ?? readError} />{notice && <p role="status">{notice}</p>}
  </section>;
}
