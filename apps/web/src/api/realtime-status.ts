import { create } from "zustand";
import { useAuthStore } from "@/stores/auth-store";
import type { WsConnectionState } from "./ws";

// Connection metadata only; all server business data stays in Query caches.
export const useRealtimeStatus = create<{ ownerId: string | null; state: WsConnectionState }>(() => ({ ownerId: null, state: "disconnected" }));

export function useRealtimeConnection(): WsConnectionState {
  const ownerId = useAuthStore(state => state.status === "authenticated" ? state.user?.id : undefined);
  return useRealtimeStatus(status => ownerId && status.ownerId === ownerId ? status.state : "disconnected");
}
