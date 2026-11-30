import { useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "./client";
import { unwrap } from "./unwrap";
import { ShixuWsClient, type WsConnectionState } from "./ws";
import { queryKeys } from "./query-keys";
import { useAuthStore } from "@/stores/auth-store";
import { useToast } from "@/components/ui/toast";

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
      setAlert(null);
      return;
    }
    let active = true;
    const notified = new Map<string, number>();
    const isCurrent = () => active && useAuthStore.getState().status === "authenticated" && useAuthStore.getState().user?.id === ownerId;
    const socket = new ShixuWsClient({getTicket:async()=>unwrap(await apiClient.POST("/api/v1/auth/ws-ticket")).ticket,onStateChange:setState,onReconnected:()=>{if (isCurrent()) void cache.invalidateQueries();},onEvent:event=>{
      if (!isCurrent()) return;
      if (event.type in syncMessages) {
        const now = Date.now(), previous = notified.get(event.type);
        if (previous === undefined || now - previous >= 5_000) {
          notified.set(event.type, now);
          push({ title: syncMessages[event.type as keyof typeof syncMessages], tone: "info", durationMs: 3500 });
        }
      }
      if(event.type==="energy.updated") void cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot});
      if(event.type==="energy.overload_alert") {setAlert(event.payload);void cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot});}
      if(event.type==="schedule.updated" || event.type.startsWith("workspace.meeting_")) {void cache.invalidateQueries({queryKey:queryKeys.schedule.itemsRoot});void cache.invalidateQueries({queryKey:queryKeys.schedule.rescueHistory});void cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot});}
      if("workspaceId" in event.payload) {const id=event.payload.workspaceId;void cache.invalidateQueries({queryKey:queryKeys.workspaces.availabilityRoot(id)});void cache.invalidateQueries({queryKey:queryKeys.workspaces.meetings(id)});void cache.invalidateQueries({queryKey:queryKeys.workspaces.all});}
    }});socket.connect();return()=>{ active = false; socket.disconnect(); };
  },[authenticated, ownerId, previewLocked, cache, push]);
  return {state,alert,dismissAlert:()=>setAlert(null)};
}
