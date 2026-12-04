import type { ApiComponents, ProblemDetail } from "@/api/client";
import { dayRange, isValidDay } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { GUEST_WORKSPACE_ID, guestAvailability, guestEnergy, guestEnergyProfile, guestMeetings, guestMembers, guestMeetingRecommendations, guestRescueOptions, guestReviewSummary, guestSampleContext, guestSchedules, guestWorkspace } from "./guest-preview-data";

export const GUEST_READONLY_DETAIL = "游客预览模式为只读体验，登录正式账号后可保存更改并同步至云端。";

function json(data: unknown, status = 200, problem = false): Response {
  return new Response(JSON.stringify(data), { status, headers: { "Content-Type": problem ? "application/problem+json" : "application/json", "Cache-Control": "no-store" } });
}

function readonlyResponse() {
  const problem: ProblemDetail = { type: "urn:shixu:guest-preview:readonly", title: "游客预览仅供只读浏览", status: 403, code: "GUEST_PREVIEW_READONLY", detail: GUEST_READONLY_DETAIL };
  return json(problem, 403, true);
}

/** Closed local transport: unrecognised routes never fall through to the server. */
export async function handleGuestPreviewRequest(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  const url = new URL(input instanceof Request ? input.url : String(input), typeof window === "undefined" ? "http://localhost" : window.location.origin);
  const method = (init?.method ?? (input instanceof Request ? input.method : "GET")).toUpperCase();
  const path = url.pathname;
  if (method === "POST" && path === "/api/v1/auth/logout") {
    useAuthStore.getState().exitGuestPreview();
    return new Response(null, { status: 204 });
  }
  if (method === "POST" && path === "/api/v1/schedule/rescue/options") {
    const body: unknown = input instanceof Request ? await input.clone().json().catch(() => null) : typeof init?.body === "string" ? JSON.parse(init.body) : null;
    const day = body && typeof body === "object" && "day" in body && typeof body.day === "string" && isValidDay(body.day) ? body.day : guestSampleContext().day;
    return json(guestRescueOptions(day));
  }
  if (method === "POST" && path === `/api/v1/workspaces/${GUEST_WORKSPACE_ID}/meetings/recommend`) return json(guestMeetingRecommendations());
  if (method !== "GET" && method !== "HEAD") return readonlyResponse();

  const { user, day, timestamp } = guestSampleContext();
  const range = dayRange(day, user.timezone);
  switch (path) {
    case "/api/v1/auth/me": return json(user);
    case "/api/v1/health": return json({ ok: true, dbStatus: "up", version: "guest-preview-local-sample", serverTime: timestamp } satisfies ApiComponents["HealthResponse"]);
    case "/api/v1/review/summary": {
      const from = url.searchParams.get("from"), to = url.searchParams.get("to");
      if (!isValidDay(from) || !isValidDay(to) || from > to) {
        return json({ type: "urn:shixu:guest-preview:invalid-review-range", title: "无效的复盘日期范围", status: 422, code: "VALIDATION_FAILED", detail: "from 与 to 必须是有效的 YYYY-MM-DD 本地日期，且 from 不得晚于 to。" } satisfies ProblemDetail, 422, true);
      }
      if ((Date.parse(`${to}T12:00:00Z`) - Date.parse(`${from}T12:00:00Z`)) / 86_400_000 + 1 > 62) {
        return json({ type: "urn:shixu:guest-preview:review-range-too-large", title: "复盘日期范围过大", status: 422, code: "RANGE_TOO_LARGE", detail: "单次复盘最多查询 62 个自然日，包含起止日期。" } satisfies ProblemDetail, 422, true);
      }
      return json(guestReviewSummary(from, to));
    }
    case "/api/v1/energy/today": {
      const requested = url.searchParams.get("day");
      return json(guestEnergy(isValidDay(requested) ? requested : undefined));
    }
    case "/api/v1/energy/profile": return json(guestEnergyProfile());
    case "/api/v1/schedule/items": {
      const from = Date.parse(url.searchParams.get("from") ?? range.from), to = Date.parse(url.searchParams.get("to") ?? range.to);
      return json({ baselineLocalDay: day, baselineVersion: "guest-preview-static", items: guestSchedules().filter(item => Date.parse(item.startAt) < to && Date.parse(item.endAt) > from) } satisfies ApiComponents["ScheduleItemListResponse"]);
    }
    case "/api/v1/schedule/rescue/history": return json({ snapshots: [] } satisfies ApiComponents["RescueHistoryResponse"]);
    case "/api/v1/workspaces": return json({ workspaces: [guestWorkspace()] } satisfies ApiComponents["WorkspaceListResponse"]);
    case `/api/v1/workspaces/${GUEST_WORKSPACE_ID}/members`: return json({ workspaceId: GUEST_WORKSPACE_ID, members: guestMembers() } satisfies ApiComponents["WorkspaceMemberListResponse"]);
    case `/api/v1/workspaces/${GUEST_WORKSPACE_ID}/availability`: return json(guestAvailability(url.searchParams.get("from") ?? range.from, url.searchParams.get("to") ?? range.to));
    case `/api/v1/workspaces/${GUEST_WORKSPACE_ID}/meetings`: return json({ meetings: guestMeetings() } satisfies ApiComponents["MeetingProposalListResponse"]);
    default: return json({ type: "urn:shixu:guest-preview:not-found", title: "暂无此项演示", status: 404, code: "NOT_FOUND", detail: "游客预览未提供此项演示数据，登录正式账号后可访问对应内容。" } satisfies ProblemDetail, 404, true);
  }
}
