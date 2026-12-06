import { ApiError } from "@/api/errors";
import { errorMessage } from "@/api/unwrap";
import { localDate, localTime, localDateTimeToISO, shiftDay } from "@/lib/datetime";

export function relativeSessionTime(value: string | undefined, timezone: string, now = new Date()): string {
  if (!value || !Number.isFinite(Date.parse(value))) return "";
  const date = new Date(value), day = localDate(date, timezone), today = localDate(now, timezone);
  if (now.getTime() >= date.getTime() && now.getTime() - date.getTime() < 60_000) return "刚刚";
  if (day === today) return `今天 ${localTime(date, timezone)}`;
  if (day === shiftDay(today, -1)) return "昨天";
  return new Intl.DateTimeFormat("zh-CN", { month: "numeric", day: "numeric", timeZone: timezone }).format(date);
}

export function shiftDraftTime(draft: { startAt: string; endAt: string }, offset: number | "tomorrow", timezone: string) {
  const move = (value: string) => offset === "tomorrow"
    ? localDateTimeToISO(`${shiftDay(localDate(value, timezone), 1)}T${localTime(value, timezone)}`, timezone)
    : new Date(Date.parse(value) + offset * 60_000).toISOString();
  const startAt = move(draft.startAt), endAt = move(draft.endAt);
  if (Date.parse(endAt) <= Date.parse(startAt)) throw new Error("调整后的结束时间需要晚于开始时间，请展开微调选择时间");
  return { startAt, endAt };
}

export function assistantFailure(cause: unknown): { message: string; action: "retry" | "settings" | "history" } {
  const message = errorMessage(cause);
  const code = cause instanceof Error && "code" in cause ? cause.code : "";
  if (code === "AI_UPSTREAM_TIMEOUT" || cause instanceof TypeError || cause instanceof ApiError && [408, 504].includes(cause.status) || /timeout|timed out|fetch|network|超时|网络/i.test(message)) return { message: "刚才响应有点慢，没连上", action: "retry" };
  if (code === "AI_UPSTREAM_FAILED" || code === "AI_CAPTURE_DISABLED" || cause instanceof ApiError && [401, 403, 502, 503].includes(cause.status) || /密钥|模型.*不可用|provider|api.?key/i.test(message)) return { message: "当前模型好像连不上或密钥失效了", action: "settings" };
  return { message, action: "history" };
}
