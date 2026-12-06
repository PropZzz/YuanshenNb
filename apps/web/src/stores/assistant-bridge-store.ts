import { create } from "zustand";
import type { components } from "@/api/schema";
import { useAuthStore } from "./auth-store";
import { isValidDay } from "@/lib/datetime";

export type AssistantUIContext = components["schemas"]["AssistantUIContext"];
export interface GhostItem {
  key: string; title: string; startAt: string; endAt: string;
  beforeStartAt?: string; beforeEndAt?: string;
  variant: "create" | "move_from" | "move_to" | "cancel";
}
export interface GhostPreview {
  proposalId: string;
  kind: components["schemas"]["AssistantActionProposal"]["kind"];
  items: GhostItem[];
}
export interface AssistantLaunchRequest { id: string; prompt: string; autoSend?: boolean; focusDay?: string }
export interface AssistantCalendarFocus { id: string; day: string; highlightItemId?: string }
interface BridgeState {
  uiContext: AssistantUIContext;
  ghostPreview: GhostPreview | null;
  launchRequest: AssistantLaunchRequest | null;
  calendarFocus: AssistantCalendarFocus | null;
  syncContext: (patch: Partial<AssistantUIContext>) => void;
  clearContext: () => void;
  setGhostPreview: (preview: GhostPreview | null) => void;
  clearGhostPreview: (proposalId?: string) => void;
  requestLaunch: (request: Omit<AssistantLaunchRequest, "id">, context?: AssistantUIContext) => void;
  consumeLaunch: (id: string) => void;
  requestCalendarFocus: (request: Omit<AssistantCalendarFocus, "id">) => void;
  consumeCalendarFocus: (id: string) => void;
}
let nextLaunch = 0;
const authenticated = () => useAuthStore.getState().status === "authenticated";
export const useAssistantBridgeStore = create<BridgeState>((set) => ({
  uiContext: {}, ghostPreview: null, launchRequest: null, calendarFocus: null,
  syncContext: patch => {
    if (!authenticated()) return;
    set(state => ({ uiContext: { ...(patch.activeRoute && patch.activeRoute !== state.uiContext.activeRoute ? {} : state.uiContext), ...patch } }));
  },
  clearContext: () => set(state => ({ uiContext: state.uiContext.activeRoute ? { activeRoute: state.uiContext.activeRoute } : {} })),
  setGhostPreview: ghostPreview => { if (authenticated()) set({ ghostPreview }); },
  clearGhostPreview: proposalId => set(state => !proposalId || state.ghostPreview?.proposalId === proposalId ? { ghostPreview: null } : {}),
  requestLaunch: (request, context) => {
    if (!authenticated()) return;
    set(state => ({ uiContext: context ?? state.uiContext, launchRequest: { ...request, id: `launch-${++nextLaunch}` }, ghostPreview: null }));
  },
  consumeLaunch: id => set(state => state.launchRequest?.id === id ? { launchRequest: null } : {}),
  requestCalendarFocus: request => {
    if (!authenticated() || !isValidDay(request.day)) return;
    set({ calendarFocus: { ...request, id: `calendar-${++nextLaunch}` }, ghostPreview: null });
  },
  consumeCalendarFocus: id => set(state => state.calendarFocus?.id === id ? { calendarFocus: null } : {}),
}));

// Identity changes synchronously clear ephemeral hints, previews and one-use launches.
useAuthStore.subscribe((state, previous) => {
  if (state.user?.id !== previous.user?.id || state.sessionEpoch !== previous.sessionEpoch || state.status !== previous.status) {
    useAssistantBridgeStore.setState({ uiContext: {}, ghostPreview: null, launchRequest: null, calendarFocus: null });
  }
});
