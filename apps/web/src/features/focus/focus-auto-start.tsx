import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { create } from "zustand";
import { useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { createPortal } from "react-dom";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";
import { dayRange, localDate, localTime } from "@/lib/datetime";
import { Button } from "@/components/ui/button";
import { InlineError, Notice } from "@/components/ui/states";
import { categoryLabels, loadLabels } from "@/features/calendar/queries";
import { isCurrentPreferencesIdentity, useUserPreferences } from "@/features/settings/user-preferences";
import { playFocusCompleteChime } from "./focus-chime";
import { notifyFocusCompletion, notifySchedulePreStart } from "@/features/settings/use-browser-notifications";
import { hasFocusTimerMounted, useFocusSession } from "./focus-session";
import { recordFocusSegment } from "./focus-recording";
import { useFocusBoundaryClock, useFocusTick } from "./focus-timing";
import "./focus-auto-start.css";

type Item = ApiComponents["ScheduleItemDTO"];
type Occurrence = { status: "prompted" | "starting" | "auto_started" | "skipped" | "failed"; blocked?: boolean; error?: unknown };
const occurrenceKey = (ownerId: string, epoch: number, item: Pick<Item, "id" | "startAt">) => [ownerId, epoch, item.id, item.startAt].join(":");
const useOccurrences = create<{ records: Record<string, Occurrence>; notice: string; put: (key: string, value: Occurrence) => void }>(set => ({
 records: {}, notice: "", put: (key, value) => set(state => ({records: {...state.records, [key]: value}})),
}));
useAuthStore.subscribe((next, old) => {
 if (next.sessionEpoch !== old.sessionEpoch || next.user?.id !== old.user?.id) useOccurrences.setState({records: {}, notice: ""});
});
// Manual starts are terminal too: pausing, resting, navigating or completing must
// never let an automatic boundary take control of the same occurrence again.
useFocusSession.subscribe(state => {
 if (state.run?.scheduleItemId && state.itemStartAt) useOccurrences.getState().put(occurrenceKey(state.run.ownerId, state.run.epoch, {id: state.run.scheduleItemId, startAt: state.itemStartAt}), {status: "auto_started"});
});

export function focusLeadMinutes(item: Item, fallback: number) { return item.reminderMinutes > 0 ? item.reminderMinutes : fallback; }
function eligible(item: Item, ownerId: string, now: number, allowRecovery = false) {
 const start = Date.parse(item.startAt), end = Date.parse(item.endAt);
 return item.userId === ownerId && (allowRecovery || item.category !== "recovery") && (item.status === "planned" || item.status === "in_progress") && Number.isFinite(start) && end > start && end > now;
}

/** The single synchronous claim covers manual and automatic starts, before I/O. */
export async function beginScheduledFocus(item: Item, cache: QueryClient, options: { automatic?: boolean; switchCurrent?: boolean; totalSeconds?: number } = {}) {
 const auth = useAuthStore.getState(), ownerId = auth.user?.id ?? "", epoch = auth.sessionEpoch;
 const identity = {ownerId, sessionEpoch: epoch}, key = occurrenceKey(ownerId, epoch, item), store = useOccurrences.getState();
 if (!isCurrentPreferencesIdentity(identity) || !eligible(item, ownerId, Date.now(), !options.automatic) || store.records[key]?.status === "starting" || Object.values(store.records).some(record => record.status === "starting")) return false;
 const active = useFocusSession.getState(), activeRun = active.run?.key, activeRest = active.rest?.key;
 if ((active.startedAt !== null || active.rest) && !options.switchCurrent) return false;
 store.put(key, {status: "starting"});
 try {
  const updated = auth.status === "guest" ? item : unwrap(await apiClient.PATCH("/api/v1/schedule/items/{id}", {params: {path: {id: item.id}, header: {"X-Expected-Updated-At": item.updatedAt}}, body: {status: "in_progress"}})).item;
  if (!isCurrentPreferencesIdentity(identity)) return false;
  if (updated.id !== item.id || updated.userId !== ownerId || updated.startAt !== item.startAt || !eligible(updated, ownerId, options.automatic ? Date.now() : Date.parse(updated.startAt), !options.automatic)) throw new Error("日程已变更或结束，请重新核对后开始。");
  cache.setQueriesData<ApiComponents["ScheduleItemListResponse"]>({queryKey: queryKeys.schedule.itemsRoot}, old => old && ({...old, items: old.items.map(value => value.id === item.id ? updated : value)}));
  const latest = useFocusSession.getState();
  if (latest.run?.key !== activeRun || latest.rest?.key !== activeRest) throw new Error("当前计时已变更，请确认后重试。");
  if (options.switchCurrent) { recordFocusSegment(latest.pause(), false, cache); latest.endRest(); }
  if (latest.itemId !== item.id || latest.itemStartAt !== item.startAt || latest.custom) latest.choose(ownerId, item.id);
  if (options.automatic) latest.setMode("countdown");
  const current = useFocusSession.getState(), remaining = Math.max(60, Math.floor((Date.parse(updated.endAt) - Date.now()) / 1000));
  current.start(ownerId, item.id, updated.startAt, {title: updated.title, endAt:updated.endAt, totalSeconds: options.totalSeconds ?? current.savedSeconds + remaining});
  store.put(key, {status: "auto_started"});
  if (options.automatic) useOccurrences.setState({notice: "已到点，自动开始专注《" + updated.title + "》"});
  return true;
 } catch (error) {
  if (isCurrentPreferencesIdentity(identity)) store.put(key, {status: "failed", error, blocked: options.switchCurrent});
  return false;
 }
}

export function useScheduledFocusStarting() { return useOccurrences(state => Object.values(state.records).some(record => record.status === "starting")); }

const Hosted = createContext(false);
const NoticeOutlet = createContext<((node: HTMLDivElement | null) => void) | null>(null);
export function FocusAutoStartOutlet() {
 const bind = useContext(NoticeOutlet);
 return <div ref={bind} className="focus-notice-outlet" />;
}
export function FocusAutoStartHost({children, enabled = true}: {children: ReactNode; enabled?: boolean}) {
 const hosted = useContext(Hosted);
 const [outlet, setOutlet] = useState<HTMLDivElement | null>(null);
 const ownerId = useAuthStore(state => state.user?.id), epoch = useAuthStore(state => state.sessionEpoch);
 if (hosted || !ownerId) return <>{children}</>;
 if (!enabled) return <Hosted.Provider value>{children}</Hosted.Provider>;
 return <Hosted.Provider value><NoticeOutlet.Provider value={setOutlet}><AutoStartCoordinator key={ownerId + ":" + epoch} outlet={outlet} />{children}</NoticeOutlet.Provider></Hosted.Provider>;
}

function AutoStartCoordinator({ outlet }: { outlet: HTMLElement | null }) {
 const {ownerId, sessionEpoch, preferences, isLoading, isError} = useUserPreferences();
 const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai");
 const location = useLocation();
 const guestPreview = useAuthStore(state => state.status === "guest");
 const completedCycles = useRef(new Set<string>());
 const [now, setNow] = useState(Date.now), session = useFocusSession(), cache = useQueryClient();
 const {records, notice, put} = useOccurrences();
 const futureObserved = useRef(new Set<string>());
 const range = dayRange(localDate(now - 86400000, timezone), timezone, 3);
 const schedules = useQuery({
  queryKey: [...queryKeys.schedule.items(range.from, range.to), "auto-start", ownerId, sessionEpoch],
  queryFn: async ({signal}) => {
   const result = unwrap(await apiClient.GET("/api/v1/schedule/items", {params: {query: range}, signal}));
   if (!isCurrentPreferencesIdentity({ownerId, sessionEpoch})) throw new Error("账户已切换");
   return result;
  }, staleTime: 15000, retry: false,
 });
 // Keep completion feedback alive when the countdown was started from any view.
 // FocusPage owns its existing visual timer and chime while that route is shown.
 useEffect(() => {
  const run = session.run;
  if (location.pathname === "/focus" || hasFocusTimerMounted() || !run || run.mode !== "countdown" || !run.totalSeconds || completedCycles.current.has(run.countdownCycleId)) return;
  const deadline = run.startedAt + (run.totalSeconds - session.savedSeconds) * 1000;
  if (deadline <= Date.now()) return;
  let timeout: ReturnType<typeof setTimeout>;
  function reconcileCompletion() {
   clearTimeout(timeout);
   if (!isCurrentPreferencesIdentity({ownerId, sessionEpoch}) || useFocusSession.getState().run?.key !== run!.key || completedCycles.current.has(run!.countdownCycleId)) return;
   if (Date.now() < deadline) { timeout = setTimeout(reconcileCompletion, Math.min(2147483647, deadline - Date.now())); return; }
   completedCycles.current.add(run!.countdownCycleId);
   void playFocusCompleteChime();
   notifyFocusCompletion({ownerId, sessionEpoch, segmentId: run!.countdownCycleId, title: run!.title});
   useOccurrences.setState({notice: "专注倒计时已结束《" + run!.title + "》，可继续工作或前往专注页完成。"});
  }
  reconcileCompletion();
  window.addEventListener("focus", reconcileCompletion); document.addEventListener("visibilitychange", reconcileCompletion);
  return () => { clearTimeout(timeout); window.removeEventListener("focus", reconcileCompletion); document.removeEventListener("visibilitychange", reconcileCompletion); };
 }, [session.run, session.savedSeconds, location.pathname, ownerId, sessionEpoch]);
 const boundaries = schedules.data?.items?.filter(item => Number.isFinite(Date.parse(item.startAt))).map(item => ({...item, noticeAt: new Date(Date.parse(item.startAt) - focusLeadMinutes(item, preferences.focusLeadNoticeMinutes) * 60000).toISOString()}));
 useFocusBoundaryClock(setNow, boundaries, timezone);
 const restoredOccurrence = session.recovered && session.ownerId === ownerId ? session.itemId : undefined;
 const candidates = (schedules.data?.items ?? []).filter(item => eligible(item, ownerId, now) &&
   !(item.id === restoredOccurrence && item.startAt === session.itemStartAt)).sort((a,b) => Date.parse(a.startAt) - Date.parse(b.startAt) || a.id.localeCompare(b.id));
 const busy = session.startedAt !== null || !!session.rest || !!restoredOccurrence;
 useEffect(() => {
  if (isLoading || isError) return;
  for (const item of candidates) {
   const key = occurrenceKey(ownerId, sessionEpoch, item), state = useOccurrences.getState().records[key], start = Date.parse(item.startAt);
   if (now < start) futureObserved.current.add(key);
   if (state && state.status !== "prompted") continue;
   if (now < start - focusLeadMinutes(item, preferences.focusLeadNoticeMinutes) * 60000) continue;
   if (busy && !state?.blocked) { put(key, {status: "prompted", blocked: true}); continue; }
   if (now >= start && preferences.autoStartScheduledFocus && !busy && !state?.blocked && (now - start <= 60000 || futureObserved.current.has(key))) {
    void beginScheduledFocus(item, cache, {automatic: true});
    break;
   }
   if (!state) { put(key, {status: "prompted"}); notifySchedulePreStart({ownerId, sessionEpoch, item}); }
  }
 }, [now, schedules.data, preferences, ownerId, sessionEpoch, busy, restoredOccurrence, session.itemStartAt, records, isLoading, isError, cache, put]);
 const prompt = candidates.find(item => {const value = records[occurrenceKey(ownerId, sessionEpoch, item)]; return value?.status === "prompted" || value?.status === "failed";});
 const navigate = useNavigate();
 const tick = useFocusTick(!!prompt);
 if (!prompt) return notice ? <Notice>{notice}</Notice> : null;
 const key = occurrenceKey(ownerId, sessionEpoch, prompt), state = records[key];
 const seconds = Math.max(0, Math.ceil((Date.parse(prompt.startAt) - tick) / 1000));
 const countdown = String(Math.floor(seconds / 60)).padStart(2, "0") + ":" + String(seconds % 60).padStart(2, "0");
 const conflict = busy || state.blocked, late = now - Date.parse(prompt.startAt) > 60000;
 function skip() { put(key, {status: "skipped"}); }
 async function start() { if (await beginScheduledFocus(prompt!, cache, {switchCurrent: conflict})) navigate("/focus"); }
 const content = <section role="dialog" aria-modal="false" aria-label="日程专注开始提示" className="surface-card focus-auto-start-prompt" data-demo={guestPreview || undefined} data-compact={location.pathname !== "/focus"}>
  {guestPreview && <small className="focus-demo-label">游客模拟提醒 · 仅本机计时</small>}
  <h2>{state.status === "failed" ? "自动开始失败，请手动重试" : (late ? "日程已开始 · " : "即将专注 · ") + prompt.title}</h2>
  <p>{localTime(prompt.startAt, timezone)} — {localTime(prompt.endAt, timezone)}</p>

  {conflict ? <p>当前正在{session.rest ? "休息倒计时" : "进行《" + (session.run?.title ?? "此前的专注") + "》"}。确认切换前保持当前计时。</p> : late ? <p>已开始 {Math.floor((now - Date.parse(prompt.startAt)) / 60000)} 分钟，是否开始计时？</p> : <p className="focus-auto-start-countdown">{seconds > 0 ? "将在 " + countdown + (preferences.autoStartScheduledFocus ? " 后准时自动开始专注" : " 后开始（自动计时已关闭）") : "已到计划开始时间，等待你确认开始"}</p>}
  <InlineError error={state.error}/>
  <details className="focus-notice-meta"><summary>日程属性</summary><p><span className="badge">{categoryLabels[prompt.category]}</span> <span className="badge badge-info">{loadLabels[prompt.cognitiveLoad]}</span></p></details>
  <div className="focus-auto-start-actions"><Button onClick={() => void start()}>{conflict ? "结束当前并切换开始新日程" : state.status === "failed" ? "手动重试开始" : "立即开始"}</Button><Button variant="outline" onClick={skip}>{conflict ? "继续当前（跳过本次自动开始）" : late ? "暂不开始" : "跳过本次自动开始"}</Button>{location.pathname !== "/focus" && <Link to="/focus">前往专注页</Link>}</div>
 </section>;
 return outlet ? createPortal(content, outlet) : content;
}
