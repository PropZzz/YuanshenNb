import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient } from "@/api/client";
import { assertSuccess, unwrap } from "@/api/unwrap";
import { queryKeys } from "@/api/query-keys";
import type { components } from "@/api/schema";
import { useAuthStore } from "@/stores/auth-store";
import { assertGoalListResponse, assertGoalResponse, assertMicrotaskListResponse, assertMicrotaskResponse } from "./response-validation";

type Schemas = components["schemas"];
export type Priority = Schemas["Priority"];
export type Goal = Schemas["GoalDTO"];
export type Microtask = Schemas["MicrotaskDTO"];
export type CreateGoal = Schemas["CreateGoalRequest"];
export type UpdateGoal = Schemas["UpdateGoalRequest"];
export type CreateMicrotask = Schemas["CreateMicrotaskRequest"];
export type UpdateMicrotask = Schemas["UpdateMicrotaskRequest"];
export type PlanningIdentity = { ownerId: string; epoch: number };
export function currentPlanningIdentity(): PlanningIdentity { const state = useAuthStore.getState(); return { ownerId: state.user?.id ?? "anonymous", epoch: state.sessionEpoch }; }
export function assertPlanningIdentity(identity: PlanningIdentity) { const current = currentPlanningIdentity(); if (current.ownerId !== identity.ownerId || current.epoch !== identity.epoch) throw new Error("账户已切换，请在当前账户重新确认操作。"); }
export function usePlanningIdentity() { const ownerId = useAuthStore(state => state.user?.id ?? "anonymous"), epoch = useAuthStore(state => state.sessionEpoch); return { ownerId, epoch }; }

export function useMicrotasks() {
  const identity = usePlanningIdentity(), enabled = useAuthStore(state => state.status === "authenticated" || state.status === "guest");
  return useQuery({ queryKey: queryKeys.microtasks.all(identity.ownerId, identity.epoch), enabled, retry: false, refetchOnWindowFocus: true, queryFn: async ({ signal }) => {
    assertPlanningIdentity(identity);
    const result = unwrap(await apiClient.GET("/api/v1/microtasks", { params: { query: { includeArchived: true } }, signal }));
    assertPlanningIdentity(identity); assertMicrotaskListResponse(result, identity.ownerId); return result;
  } });
}
export function useGoals() {
  const identity = usePlanningIdentity(), enabled = useAuthStore(state => state.status === "authenticated" || state.status === "guest");
  return useQuery({ queryKey: queryKeys.goals.all(identity.ownerId, identity.epoch), enabled, retry: false, refetchOnWindowFocus: true, queryFn: async ({ signal }) => {
    assertPlanningIdentity(identity);
    const result = unwrap(await apiClient.GET("/api/v1/goals", { signal }));
    assertPlanningIdentity(identity); assertGoalListResponse(result, identity.ownerId); return result;
  } });
}

type PlanningAction =
  | { kind: "createTask"; body: CreateMicrotask }
  | { kind: "batchTasks"; items: CreateMicrotask[] }
  | { kind: "updateTask"; id: string; body: UpdateMicrotask }
  | { kind: "deleteTask"; id: string }
  | { kind: "createGoal"; key?: string; body: CreateGoal }
  | { kind: "updateGoal"; id: string; body: UpdateGoal }
  | { kind: "deleteGoal"; id: string };

export async function planningRequest(action: PlanningAction, identity: PlanningIdentity) {
  assertPlanningIdentity(identity);
  switch (action.kind) {
    case "createTask": { const result = unwrap(await apiClient.POST("/api/v1/microtasks", { body: action.body })); assertPlanningIdentity(identity); assertMicrotaskResponse(result, identity.ownerId); return result; }
    case "batchTasks": { const result = unwrap(await apiClient.POST("/api/v1/microtasks/batch", { body: { items: action.items } })); assertPlanningIdentity(identity); assertMicrotaskListResponse(result, identity.ownerId, "云端响应", action.items.length); return result; }
    case "updateTask": { const result = unwrap(await apiClient.PATCH("/api/v1/microtasks/{id}", { params: { path: { id: action.id } }, body: action.body })); assertPlanningIdentity(identity); assertMicrotaskResponse(result, identity.ownerId, "云端响应", action.id); return result; }
    case "deleteTask": assertSuccess(await apiClient.DELETE("/api/v1/microtasks/{id}", { params: { path: { id: action.id } } })); break;
    case "createGoal": { const result = unwrap(await apiClient.POST("/api/v1/goals", { headers: action.key ? { "Idempotency-Key": action.key } : undefined, body: action.body })); assertPlanningIdentity(identity); assertGoalResponse(result, identity.ownerId); return result; }
    case "updateGoal": { const result = unwrap(await apiClient.PATCH("/api/v1/goals/{id}", { params: { path: { id: action.id } }, body: action.body })); assertPlanningIdentity(identity); assertGoalResponse(result, identity.ownerId, "云端响应", action.id); return result; }
    case "deleteGoal": assertSuccess(await apiClient.DELETE("/api/v1/goals/{id}", { params: { path: { id: action.id } } })); break;
  }
  assertPlanningIdentity(identity);
}

export type GoalDecomposePreviewRequest = Schemas["GoalDecomposePreviewRequest"];
export type GoalDecomposePreviewResponse = Schemas["GoalDecomposePreviewResponse"];
export type GoalDecomposeCommitRequest = Schemas["GoalDecomposeCommitRequest"];
export type GoalDecomposeCommitResponse = Schemas["GoalDecomposeCommitResponse"];

export function useGoalDecomposePreview(goalId: string) {
  const identity = usePlanningIdentity();
  return useMutation({
    retry: false,
    networkMode: "always",
    mutationFn: async (body: GoalDecomposePreviewRequest) => {
      assertPlanningIdentity(identity);
      const result = unwrap(await apiClient.POST("/api/v1/goals/{id}/decompose/preview", { params: { path: { id: goalId } }, body }));
      assertPlanningIdentity(identity);
      return result;
    },
  });
}

export function useGoalDecomposeCommit(goalId: string) {
  const client = useQueryClient(), identity = usePlanningIdentity();
  return useMutation({
    retry: false,
    networkMode: "always",
    mutationFn: async (body: GoalDecomposeCommitRequest) => {
      assertPlanningIdentity(identity);
      const result = unwrap(await apiClient.POST("/api/v1/goals/{id}/decompose/commit", { params: { path: { id: goalId } }, body }));
      assertPlanningIdentity(identity);
      return result;
    },
    onSuccess: async () => {
      const current = currentPlanningIdentity();
      if (identity.ownerId !== current.ownerId || identity.epoch !== current.epoch) return;
      await Promise.all([
        client.invalidateQueries({ queryKey: queryKeys.goals.all(identity.ownerId, identity.epoch) }),
        client.invalidateQueries({ queryKey: queryKeys.microtasks.all(identity.ownerId, identity.epoch) }),
        client.invalidateQueries({ queryKey: queryKeys.schedule.itemsRoot }),
        client.invalidateQueries({ queryKey: queryKeys.energy.todayRoot }),
        client.invalidateQueries({ queryKey: queryKeys.review.all }),
      ]);
    },
  });
}

export function usePlanningMutation() {
  const client = useQueryClient(), identity = usePlanningIdentity();
  return useMutation({ retry: false, networkMode: "always", mutationKey: ["planning", identity.ownerId, identity.epoch], mutationFn: async (action: PlanningAction | PlanningAction[]) => {
    const actions = Array.isArray(action) ? action : [action];
    // Recheck before each request: switching accounts must also stop the remaining batch.
    try {
      for (const item of actions) {
        const result = await planningRequest(item, identity);
        if (item.kind !== "updateTask") continue;
        assertPlanningIdentity(identity);
        assertMicrotaskResponse(result, identity.ownerId, "云端响应", item.id);
        // Keep acknowledged changes even if the subsequent list refresh fails.
        const queryKey = queryKeys.microtasks.all(identity.ownerId, identity.epoch);
        await client.cancelQueries({ queryKey, exact: true });
        assertPlanningIdentity(identity);
        client.setQueryData<Schemas["MicrotaskListResponse"]>(queryKey, current => current && ({
          ...current,
          items: current.items.map(task => task.id === result.id && Date.parse(task.updatedAt) <= Date.parse(result.updatedAt) ? result : task),
        }));
      }
    }
    finally {
      const current = currentPlanningIdentity();
      if (identity.ownerId === current.ownerId && identity.epoch === current.epoch) await Promise.all([
        client.invalidateQueries({ queryKey: queryKeys.microtasks.all(identity.ownerId, identity.epoch) }),
        client.invalidateQueries({ queryKey: queryKeys.goals.all(identity.ownerId, identity.epoch) }),
      ]);
    }
    assertPlanningIdentity(identity);
  } });
}
