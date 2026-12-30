import { useEffect, useRef } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { apiClient } from "@/api/client";
import type { components } from "@/api/schema";
import { unwrap } from "@/api/unwrap";
import { createScheduleItem, useInvalidateSchedule } from "@/features/calendar/queries";
import { useAuthStore } from "@/stores/auth-store";

export type CaptureDraft = components["schemas"]["CaptureDraft"];
export type CaptureAttachment = components["schemas"]["CaptureAttachment"];
export type CaptureParseRequest = components["schemas"]["AICaptureParseRequest"];

function useIdentity() {
  const ownerId = useAuthStore(state => state.user?.id), epoch = useAuthStore(state => state.sessionEpoch);
  function assertCurrent() {
    const current = useAuthStore.getState();
    if (current.status !== "authenticated" || current.user?.id !== ownerId || current.sessionEpoch !== epoch) throw new Error("账户已切换，请在当前账户重新录入");
  }
  return { ownerId, epoch, assertCurrent };
}

export function useCaptureCapabilities() {
  const identity = useIdentity(), authenticated = useAuthStore(state => state.status === "authenticated");
  return useQuery({
    queryKey: ["capture", "capabilities", identity.ownerId, identity.epoch], enabled: authenticated,
    staleTime: 60_000, retry: false,
    queryFn: async ({ signal }) => {
      identity.assertCurrent();
      const result = unwrap(await apiClient.GET("/api/v1/schedule/capture/capabilities", { signal }));
      identity.assertCurrent();
      return result;
    },
  });
}

export function useParseCapture() {
  const identity = useIdentity(), controller = useRef<AbortController | null>(null);
  useEffect(() => () => controller.current?.abort(), []);
  return useMutation({
    mutationKey: ["capture", "parse", identity.ownerId, identity.epoch], retry: false, networkMode: "always",
    mutationFn: async (body: CaptureParseRequest) => {
      identity.assertCurrent(); controller.current?.abort(); controller.current = new AbortController();
      if (new Blob([JSON.stringify(body)]).size > 6 * 1024 * 1024) throw new Error("附件总量超过 6 MiB，请移除部分附件后重试");
      const result = unwrap(await apiClient.POST("/api/v1/schedule/capture/parse", { body, signal: controller.current.signal }));
      identity.assertCurrent();
      if (!Array.isArray(result.drafts) || !result.drafts.length) throw new Error("AI 未返回有效草稿，请补充内容后重试");
      return result;
    },
  });
}

export function useCreateCapturedSchedule() {
  const identity = useIdentity(), invalidate = useInvalidateSchedule();
  return useMutation({
    mutationKey: ["capture", "confirm", identity.ownerId, identity.epoch], retry: false, networkMode: "always",
    mutationFn: async ({body, key}: {body: components["schemas"]["CreateScheduleItemRequest"]; key: string}) => {
      identity.assertCurrent();
      try {
        const result = await createScheduleItem(body, key);
        identity.assertCurrent(); return result;
      } finally {
        const state = useAuthStore.getState();
        if (state.user?.id === identity.ownerId && state.sessionEpoch === identity.epoch) await invalidate();
      }
    },
  });
}
