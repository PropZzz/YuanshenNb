import { useQuery } from "@tanstack/react-query";
import { apiClient } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { localDate, shiftDay } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";

export function useReviewSummary(from: string, to: string) {
  const enabled = useAuthStore(state => state.status === "authenticated" || state.status === "guest");
  const ownerId = useAuthStore(state => state.user?.id), epoch = useAuthStore(state => state.sessionEpoch);
  return useQuery({ queryKey: [...queryKeys.review.summary(from, to), ownerId, epoch], queryFn: async ({ signal }) => {
    const result = unwrap(await apiClient.GET("/api/v1/review/summary", { params: { query: { from, to } }, signal }));
    if (useAuthStore.getState().user?.id !== ownerId || useAuthStore.getState().sessionEpoch !== epoch) throw new Error("账户已切换，复盘读取已停止。");
    return result;
  }, enabled: enabled && Boolean(from && to), staleTime: 30_000 });
}

export function useRecentReviewSummary() {
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai");
  const to = localDate(new Date(), timezone), from = shiftDay(to, -13);
  return useReviewSummary(from, to);
}
