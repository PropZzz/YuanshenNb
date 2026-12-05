import { useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "./client";
import { unwrap } from "./unwrap";
import { ShixuWsClient, type WsConnectionState } from "./ws";
import { queryKeys } from "./query-keys";
import { useAuthStore } from "@/stores/auth-store";
import { useToast } from "@/components/ui/toast";
import { useRealtimeStatus } from "./realtime-status";

const syncMessages = {
  "energy.updated": "精力状态已更新",
  "workspace.meeting_confirmed": "团队会议已确认",
  "workspace.meeting_cancelled": "团队会议已取消",
  "workspace.meeting_responded": "会议回复已更新",
} as const;

export function useRealtime(previewLocked = false) {
  const cache = useQueryClient();
  const { push } = useToast();
  const authenticated = useAuthStore(s => s.status === "authenticated");
  const ownerId = useAuthStore(s => s.user?.id);
  const [state, setState] = useState<WsConnectionState>("connecting");
  const [alert, setAlert] = useState<ApiComponents["WsEnergyOverloadAlertPayload"] | null>(null);
  useEffect(() => {
    if (!authenticated || previewLocked) {
      setState("disconnected");
      useRealtimeStatus.setState({ ownerId: null, state: "disconnected" });
      setAlert(null);
      return;
    }
    let active = true;
    const notified = new Map<string, number>();
    const isCurrent = () => active && useAuthStore.getState().status === "authenticated" && useAuthStore.getState().user?.id === ownerId;
    const updateState = (next: WsConnectionState) => {
      if (!isCurrent()) return;
      setState(next);
      useRealtimeStatus.setState({ ownerId: ownerId ?? null, state: next });
    };
    updateState("connecting");
    const socket = new ShixuWsClient({getTicket:async()=>unwrap(await apiClient.POST("/api/v1/auth/ws-ticket")).ticket,onStateChange:updateState,onReconnected:()=>{if (isCurrent()) void cache.invalidateQueries();},onEvent:event=>{
      if (!isCurrent()) return;
      if (event.type === "planning.updated") {
        if (event.payload.userId !== ownerId) return;
        if (event.payload.scope === "goals") {
          void cache.invalidateQueries({ queryKey: ["goals"] });
          void cache.invalidateQueries({ queryKey: ["microtasks"] });
        }
        if (event.payload.scope === "microtasks") void cache.invalidateQueries({ queryKey: ["microtasks"] });
        if (event.payload.scope === "mood") void cache.invalidateQueries({ queryKey: ["mood"] });
        return;
      }
      if (event.type in syncMessages) {
        const now = Date.now(), previous = notified.get(event.type);
        if (previous === undefined || now - previous >= 5_000) {
          notified.set(event.type, now);
          push({ title: syncMessages[event.type as keyof typeof syncMessages], tone: "info", durationMs: 3500 });
        }
      }
      if(event.type==="energy.updated") void cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot});
      if(event.type==="energy.overload_alert") {setAlert(event.payload);void cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot});}
      if(event.type==="energy.updated" || event.type==="energy.overload_alert" || event.type==="schedule.updated" || event.type.startsWith("workspace.meeting_")) void cache.invalidateQueries({queryKey:queryKeys.review.all});
      if(event.type==="schedule.updated" || event.type.startsWith("workspace.meeting_")) {void cache.invalidateQueries({queryKey:queryKeys.schedule.itemsRoot});void cache.invalidateQueries({queryKey:queryKeys.schedule.rescueHistory});void cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot});}
      if("workspaceId" in event.payload) {const id=event.payload.workspaceId;void cache.invalidateQueries({queryKey:queryKeys.workspaces.availabilityRoot(id)});void cache.invalidateQueries({queryKey:queryKeys.workspaces.meetings(id)});void cache.invalidateQueries({queryKey:queryKeys.workspaces.all});}
    }});socket.connect();return()=>{ active = false; socket.disconnect(); if (useRealtimeStatus.getState().ownerId === ownerId) useRealtimeStatus.setState({ ownerId: null, state: "disconnected" }); };
  },[authenticated, ownerId, previewLocked, cache, push]);
  return {state,alert,dismissAlert:()=>setAlert(null)};
}
