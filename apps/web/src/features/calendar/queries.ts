import { useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { queryKeys } from "@/api/query-keys";
import type { components } from "@/api/schema";
export async function createScheduleItem(body: components["schemas"]["CreateScheduleItemRequest"], retryKey?: string) {
  const result = unwrap(await apiClient.POST("/api/v1/schedule/items", { body, headers: retryKey ? { "Idempotency-Key": retryKey } : undefined }));
  if (!result.item?.id) throw new Error("日历暂未确认保存，请刷新日历核对");
  return result;
}
export function useSchedules(from: string, to: string) { return useQuery({ queryKey: queryKeys.schedule.items(from,to), queryFn: async ({ signal }) => unwrap(await apiClient.GET("/api/v1/schedule/items", { signal, params: { query: { from, to } } })), staleTime: 15_000 }); }
export function useRescueHistory() { return useQuery({ queryKey: queryKeys.schedule.rescueHistory, queryFn: async ({signal}) => unwrap(await apiClient.GET("/api/v1/schedule/rescue/history", { signal, params: { query: { limit: 10 } } })), staleTime: 15_000 }); }
export function useInvalidateSchedule() { const cache = useQueryClient(); return () => Promise.all([cache.invalidateQueries({queryKey:queryKeys.schedule.itemsRoot}),cache.invalidateQueries({queryKey:queryKeys.schedule.rescueHistory}),cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot}),cache.invalidateQueries({queryKey:queryKeys.review.all})]); }
export const categoryLabels = { deep_work: "深度工作", meeting: "协同会议", recovery: "恢复缓冲", routine: "日常事务", urgent: "紧急任务" } as const;
export const loadLabels = { high: "高认知负荷", medium: "中等负荷", low: "轻量任务" } as const;
export const strategyLabels = { protect_deadline: "优先赶上截止时间", protect_recovery: "多留休息时间", minimize_changes: "少调整现有安排" } as const;
