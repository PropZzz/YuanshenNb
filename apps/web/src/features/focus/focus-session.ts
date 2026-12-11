import { create } from "zustand";
import { useAuthStore } from "@/stores/auth-store";
import { createLocalId } from "@/features/legacy/local-id";

export type FocusRun = Readonly<{
  key: string;
  countdownCycleId: string;
  ownerId: string;
  epoch: number;
  title: string;
  scheduleItemId?: string;
  goalId?: string;
  mode: "flow" | "countdown";
  totalSeconds?: number;
  startedAt: number;
}>;
export type FocusSegment = Readonly<FocusRun & { endedAt: number; seconds: number }>;
type RunDetails = { title?: string; goalId?: string; custom?: boolean; totalSeconds?: number };
export type CustomFocus = { id: string; title: string; goalId?: string; totalSeconds: number };
export type FocusRest = { key: string; ownerId: string; epoch: number; startedAt: number; totalSeconds: number; kind: "short" | "long" };

type FocusSession = {
  ownerId: string | null;
  itemId: string | undefined;
  itemStartAt: string | null;
  mode: "flow" | "countdown";
  startedAt: number | null;
  savedSeconds: number;
  countdownCycleId: string | null;
  run: FocusRun | null;
  stoppedRun: FocusSegment | null;
  custom: CustomFocus | null;
  rest: FocusRest | null;
  completedPeriods: number;
  choose: (ownerId: string, itemId: string) => void;
  chooseCustom: (ownerId: string, details: Omit<CustomFocus, "id">) => void;
  start: (ownerId: string, itemId: string, itemStartAt: string, details?: RunDetails) => void;
  pause: () => FocusSegment | null;
  setMode: (mode: "flow" | "countdown") => void;
  beginRest: (totalSeconds: number, kind: FocusRest["kind"]) => void;
  endRest: () => void;
  clear: () => void;
};
// Memory-only session survives view navigation, and is cleared on account changes.
export const useFocusSession = create<FocusSession>((set, get) => ({
  ownerId: null, itemId: undefined, itemStartAt: null, mode: "flow", startedAt: null, savedSeconds: 0, countdownCycleId: null, run: null, stoppedRun: null, custom: null, rest: null, completedPeriods: 0,
  choose: (ownerId,itemId) => set({ownerId,itemId,itemStartAt:null,startedAt:null,savedSeconds:0,countdownCycleId:null,run:null,stoppedRun:null,custom:null,rest:null}),
  chooseCustom: (ownerId, details) => {
    if (get().startedAt !== null || get().rest) return;
    const custom = { ...details, id: `custom-${createLocalId()}` };
    set({ownerId,itemId:custom.id,itemStartAt:null,startedAt:null,savedSeconds:0,countdownCycleId:null,run:null,stoppedRun:null,custom});
  },
  start: (ownerId,itemId,itemStartAt,details = {}) => {
    const old=get();
    if (old.startedAt !== null || old.rest) return;
    const startedAt = Date.now(), epoch = useAuthStore.getState().sessionEpoch;
    const countdownCycleId = old.ownerId === ownerId && old.itemId === itemId && old.countdownCycleId ? old.countdownCycleId : createLocalId();
    const run = Object.freeze({ key: createLocalId(), countdownCycleId, ownerId, epoch, title: details.title ?? itemId, scheduleItemId: details.custom ? undefined : itemId, goalId: details.goalId, mode: old.mode, totalSeconds: details.totalSeconds, startedAt });
    set({ownerId,itemId,itemStartAt:details.custom ? null : itemStartAt,startedAt,run,countdownCycleId,stoppedRun:null,savedSeconds:old.ownerId===ownerId&&old.itemId===itemId?old.savedSeconds:0});
  },
  pause: () => {
    const old=get();
    if(old.startedAt===null || !old.run) return old.stoppedRun;
    const endedAt = Math.max(old.startedAt, Date.now()), seconds = Math.max(0,Math.floor((endedAt-old.startedAt)/1000));
    const stoppedRun = Object.freeze({...old.run, endedAt, seconds});
    set({savedSeconds:old.savedSeconds+seconds,startedAt:null,run:null,stoppedRun});
    return stoppedRun;
  },
  setMode: mode => set({mode}),
  beginRest: (totalSeconds, kind) => {
    const old = get(), auth = useAuthStore.getState();
    if (old.startedAt !== null || !old.ownerId || old.rest) return;
    set({ rest: { key: createLocalId(), ownerId: old.ownerId, epoch: auth.sessionEpoch, startedAt: Date.now(), totalSeconds, kind }, savedSeconds: 0, countdownCycleId: null, stoppedRun: null, completedPeriods: old.completedPeriods + 1 });
  },
  endRest: () => set({ rest: null }),
  clear: () => set({ownerId:null,itemId:undefined,itemStartAt:null,startedAt:null,savedSeconds:0,countdownCycleId:null,run:null,stoppedRun:null,custom:null,rest:null,completedPeriods:0}),
}));
useAuthStore.subscribe((state,previous) => { if(state.sessionEpoch!==previous.sessionEpoch||state.user?.id!==previous.user?.id)useFocusSession.getState().clear(); });


let focusTimerMounts = 0;
export function registerFocusTimerMount() { focusTimerMounts += 1; }
export function unregisterFocusTimerMount() { focusTimerMounts = Math.max(0, focusTimerMounts - 1); }
export function hasFocusTimerMounted() { return focusTimerMounts > 0; }
