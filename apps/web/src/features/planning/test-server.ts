import { vi } from "vitest";
import type { components } from "@/api/schema";
import { emptyReviewSummary } from "@/features/review/__fixtures__/summary";

type Schemas = components["schemas"];
export const json = (body: unknown, status = 200) => new Response(JSON.stringify(status >= 400 ? { type: "https://shixu.app/errors/SERVICE_UNAVAILABLE", title: "Unavailable", code: "SERVICE_UNAVAILABLE", ...(body as object) } : body), { status, headers: { "Content-Type": "application/json" } });
export function planningServer() {
  const tasks: Schemas["MicrotaskDTO"][] = [], goals: Schemas["GoalDTO"][] = [];
  const writes: Array<{ method: string; path: string; body: Record<string, unknown> }> = [];
  let serial = 0;
  const fetch = vi.fn(async (request: Request) => {
    const url = new URL(request.url), path = url.pathname;
    if (path === "/api/v1/review/summary" && request.method === "GET") return json(emptyReviewSummary(url.searchParams.get("from")!, url.searchParams.get("to")!));
    const body = request.method === "GET" || request.method === "DELETE" ? {} : await request.clone().json();
    if (request.method !== "GET") writes.push({ method: request.method, path, body });
    const task = (value: Record<string, unknown>): Schemas["MicrotaskDTO"] => ({ id: `cloud-task-${++serial}`, userId: "local-user", title: "", description: "", durationMinutes: 15, priority: "P1", cognitiveLoad: "medium", tags: [], completed: false, completedAt: value.completed ? "2026-12-04T12:00:00Z" : null, archived: false, goalId: null, createdAt: "2026-12-04T12:00:00Z", updatedAt: "2026-12-04T12:00:00Z", ...value });
    if (path === "/api/v1/microtasks/batch") { const items = body.items.map(task); tasks.push(...items); return json({ items }, 201); }
    if (path === "/api/v1/microtasks" && request.method === "POST") { const item = task(body); tasks.push(item); return json(item, 201); }
    if (path === "/api/v1/goals" && request.method === "POST") { const item = { id: `cloud-goal-${++serial}`, userId: "local-user", title: "", description: "", deadline: null, priority: "P1" as const, steps: [], createdAt: "2026-12-04T12:00:00Z", updatedAt: "2026-12-04T12:00:00Z", ...body }; goals.push(item); return json(item, 201); }
    for (const [resource, records] of [["microtasks", tasks], ["goals", goals]] as const) {
      if (path === `/api/v1/${resource}`) return json({ items: records });
      if (path.startsWith(`/api/v1/${resource}/`)) {
        const index = records.findIndex(item => item.id === path.split("/").at(-1));
        if (index < 0) return json({ status: 404, detail: "记录已删除" }, 404);
        if (request.method === "DELETE") { records.splice(index, 1); return new Response(null, { status: 204 }); }
        const item = records[index]; Object.assign(item, body);
        if ("completed" in body && "completedAt" in item) item.completedAt = body.completed ? "2026-12-04T12:00:00Z" : null;
        return json(item);
      }
    }
    return json({ items: [] });
  });
  return { tasks, goals, writes, fetch };
}
