import { useLocalWorkspace } from "@/features/legacy/local-data";
import { useGoals, useMicrotasks, usePlanningMutation, type CreateMicrotask } from "./queries";

export function usePlanningWorkspace() {
  const tasks = useMicrotasks(), goals = useGoals(), mutation = usePlanningMutation(), local = useLocalWorkspace();
  return {
    data: { tasks: tasks.data?.items ?? [], goals: goals.data?.items ?? [], drafts: local.data.drafts },
    error: tasks.error ?? goals.error ?? mutation.error ?? local.error,
    tasks, goals, mutation,
    update: local.update,
  };
}

export function microtaskInput(input: { title: string; description?: string; durationMinutes: number; priority: CreateMicrotask["priority"]; cognitiveLoad: CreateMicrotask["cognitiveLoad"]; tags?: string[]; goalId?: string }): CreateMicrotask {
  const title = input.title.trim();
  if (!title || title.length > 240) throw new Error("任务标题需为 1 至 240 个字符");
  if (!Number.isInteger(input.durationMinutes) || input.durationMinutes < 1 || input.durationMinutes > 1440) throw new Error("预估时长需为 1 至 1440 分钟的整数");
  return { ...input, title, completed: false, archived: false };
}
