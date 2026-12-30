import { create } from "zustand";
import { holdFocusSegment, useFocusRecords } from "./focus-recording";
import { focusLiveKey, useAuthStore } from "@/stores/auth-store";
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
  plannedEnd?: number;
  startedAt: number;
}>;
export type FocusSegment = Readonly<FocusRun & { endedAt: number; seconds: number }>;
type RunDetails = { endAt?: string; title?: string; goalId?: string; custom?: boolean; totalSeconds?: number };
export type CustomFocus = { id: string; title: string; goalId?: string; totalSeconds: number };
export type FocusRest = { key: string; ownerId: string; epoch: number; startedAt: number; totalSeconds: number; kind: "short" | "long" };

type FocusSession = {
  recovered: boolean;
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
// Live state stays in memory. Only active and paused work has a tab checkpoint.
export const useFocusSession = create<FocusSession>((set, get) => ({
  recovered:false, ownerId: null, itemId: undefined, itemStartAt: null, mode: "flow", startedAt: null, savedSeconds: 0, countdownCycleId: null, run: null, stoppedRun: null, custom: null, rest: null, completedPeriods: 0,
  choose: (ownerId,itemId) => set({recovered:false,ownerId,itemId,itemStartAt:null,startedAt:null,savedSeconds:0,countdownCycleId:null,run:null,stoppedRun:null,custom:null,rest:null}),
  chooseCustom: (ownerId, details) => {
    if (get().startedAt !== null || get().rest) return;
    const custom = { ...details, id: `custom-${createLocalId()}` };
    set({recovered:false,ownerId,itemId:custom.id,itemStartAt:null,startedAt:null,savedSeconds:0,countdownCycleId:null,run:null,stoppedRun:null,custom});
  },
  start: (ownerId,itemId,itemStartAt,details = {}) => {
    const old=get();
    if (old.startedAt !== null || old.rest) return;
    const startedAt = Date.now(), epoch = useAuthStore.getState().sessionEpoch;
    const countdownCycleId = old.ownerId === ownerId && old.itemId === itemId && old.countdownCycleId ? old.countdownCycleId : createLocalId();
    const run = Object.freeze({ key: createLocalId(), countdownCycleId, ownerId, epoch, title: details.title ?? itemId, scheduleItemId: details.custom ? undefined : itemId, goalId: details.goalId, mode: old.mode, plannedEnd: details.endAt ? Date.parse(details.endAt) : undefined, totalSeconds: details.totalSeconds, startedAt });
    set({recovered:false,ownerId,itemId,itemStartAt:details.custom ? null : itemStartAt,startedAt,run,countdownCycleId,stoppedRun:null,savedSeconds:old.ownerId===ownerId&&old.itemId===itemId?old.savedSeconds:0});
  },
  pause: () => {
    const old=get();
    if(old.startedAt===null || !old.run) return old.stoppedRun;
    const endedAt = Math.max(old.startedAt, Date.now()), seconds = Math.max(0,Math.floor((endedAt-old.startedAt)/1000));
    const stoppedRun = Object.freeze({...old.run, endedAt, seconds});
    set({recovered:false,savedSeconds:old.savedSeconds+seconds,startedAt:null,run:null,stoppedRun});
    return stoppedRun;
  },
  setMode: mode => set({mode}),
  beginRest: (totalSeconds, kind) => {
    const old = get(), auth = useAuthStore.getState();
    if (old.startedAt !== null || !old.ownerId || old.rest) return;
    set({ recovered:false, rest: { key: createLocalId(), ownerId: old.ownerId, epoch: auth.sessionEpoch, startedAt: Date.now(), totalSeconds, kind }, savedSeconds: 0, countdownCycleId: null, stoppedRun: null, completedPeriods: old.completedPeriods + 1 });
  },
  endRest: () => set({ rest: null }),
  clear: () => set({recovered:false,ownerId:null,itemId:undefined,itemStartAt:null,startedAt:null,savedSeconds:0,countdownCycleId:null,run:null,stoppedRun:null,custom:null,rest:null,completedPeriods:0}),
}));
const dayMs = 86_400_000;
function checkpoint(state: FocusSession) {
  const auth = useAuthStore.getState();
  if (auth.status !== "authenticated") return;
  try {
    const {ownerId,itemId,itemStartAt,mode,savedSeconds,countdownCycleId,run,custom} = state;
    if (ownerId !== auth.user?.id || (!run && !savedSeconds) || state.rest) {
      sessionStorage.removeItem(focusLiveKey);
      return;
    }
    sessionStorage.setItem(focusLiveKey, JSON.stringify({ownerId,itemId,itemStartAt,mode,savedSeconds,countdownCycleId,run,custom,storedAt:Date.now()}));
  } catch { /* In-memory timing remains available if tab storage is blocked. */ }
}

function restoreTimer() {
  const auth = useAuthStore.getState();
  if (auth.status !== "authenticated" || !auth.user) return;
  try {
    const raw = sessionStorage.getItem(focusLiveKey);
    if (!raw) return;
    sessionStorage.removeItem(focusLiveKey);
    const {ownerId,itemId,itemStartAt,mode,savedSeconds,countdownCycleId,run,custom,storedAt} = JSON.parse(raw);
    const now = Date.now();
    const validId = (v:unknown) => typeof v === "string" && v.length > 0 && v.length <= 200;
    if (ownerId !== auth.user.id || !validId(itemId) || !validId(countdownCycleId) ||
        !Number.isSafeInteger(storedAt) || storedAt > now || now-storedAt >= dayMs ||
        !Number.isSafeInteger(savedSeconds) || savedSeconds < 0 || !["flow","countdown"].includes(mode)) return;
    if (custom ? custom.id !== itemId || typeof custom.title !== "string" || !Number.isSafeInteger(custom.totalSeconds) ||
        custom.totalSeconds <= 0 || itemStartAt !== null || (custom.goalId != null && !validId(custom.goalId))
      : typeof itemStartAt !== "string" || !Number.isFinite(Date.parse(itemStartAt))) return;

    let active: FocusRun | null = null;
    if (run) {
      if (run.ownerId !== ownerId || !validId(run.key) || run.countdownCycleId !== countdownCycleId ||
          (custom ? run.scheduleItemId != null : run.scheduleItemId !== itemId) ||
          !Number.isSafeInteger(run.startedAt) || run.startedAt > storedAt || now-run.startedAt >= dayMs ||
          typeof run.title !== "string" || !run.title.trim() || (run.goalId != null && !validId(run.goalId)) ||
          !["flow","countdown"].includes(run.mode) ||
          (run.totalSeconds != null && (!Number.isSafeInteger(run.totalSeconds) || run.totalSeconds < 1)) ||
          (run.plannedEnd != null && !Number.isSafeInteger(run.plannedEnd)) ||
          useFocusRecords.getState().records.some(row=>row.runKey===run.key)) return;
      active = Object.freeze({...run,epoch:auth.sessionEpoch}) as FocusRun;
      const deadline = Math.min(active.plannedEnd ?? Infinity, active.mode==="countdown" && active.totalSeconds
        ? active.startedAt + Math.max(0,active.totalSeconds-savedSeconds)*1000 : Infinity);
      if (deadline <= now) {
        holdFocusSegment({...active,endedAt:deadline,seconds:Math.floor((deadline-active.startedAt)/1000)});
        return;
      }
    }
    useFocusSession.setState({ownerId,itemId,itemStartAt,mode,savedSeconds,countdownCycleId,custom,
      startedAt:active?.startedAt ?? null,run:active,stoppedRun:null,rest:null,recovered:true});
  } catch { /* Invalid or unavailable checkpoints cannot start a timer. */ }
}
useFocusSession.subscribe(checkpoint);
restoreTimer();
useAuthStore.subscribe((state,previous) => {
  if(state.sessionEpoch===previous.sessionEpoch && state.user?.id===previous.user?.id) return;
  if (previous.status === "unknown" && state.status === "authenticated") restoreTimer();
  else useFocusSession.getState().clear();
});


let focusTimerMounts = 0;
export function registerFocusTimerMount() { focusTimerMounts += 1; }
export function unregisterFocusTimerMount() { focusTimerMounts = Math.max(0, focusTimerMounts - 1); }
export function hasFocusTimerMounted() { return focusTimerMounts > 0; }
