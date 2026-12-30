import { isProblemCode } from "@/api/errors";
import { CompletionScale } from "@/components/ui/completion-scale";
import { EnergyRuler } from "@/components/ui/energy-ruler";
import { EnergyCurve } from "@/features/energy/energy-page";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, useReducedMotion } from "motion/react";
import * as m from "motion/react-m";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router-dom";
import { ChevronLeft, ChevronRight, ArrowRight, BatteryCharging, CalendarCheck, CheckCheck, CircleCheck, Clock3, Pause, Play, RefreshCw, ShieldCheck, Timer } from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";
import { displayDay, localDate, localTime } from "@/lib/datetime";
import { Button } from "@/components/ui/button";
import { ErrorState, InlineError, LoadingState, Notice } from "@/components/ui/states";
import { useEnergy, freshnessLabels, tierLabels } from "@/features/energy/queries";
import { categoryLabels, loadLabels, useInvalidateSchedule, useRescueHistory } from "@/features/calendar/queries";
import { FocusTimer } from "./focus-timer";
import { useFocusBoundaryClock } from "./focus-timing";
import { useFocusSession, type FocusSegment } from "./focus-session";
import { useFocusCalendar } from "./focus-calendar";
import { useWakeLock } from "./use-wake-lock";
import { FocusMicrotaskCard, FocusSoundscape, FocusSteps, FocusTeamCard, QuickFeelingFeedback } from "./focus-local-tools";
import { canDetachRejectedFocusRecord, recordFocusSegment, saveFocusRecordWithoutLinks, sendFocusRecord, useFocusRecords } from "./focus-recording";
import { useUserPreferences } from "@/features/settings/user-preferences";
import { notifyFocusCompletion } from "@/features/settings/use-browser-notifications";
import { FocusCustomForm } from "./focus-custom-form";

import { FocusAutoStartHost, beginScheduledFocus, useScheduledFocusStarting } from "./focus-auto-start";

const compactTierLabels: Record<keyof typeof tierLabels, string> = { peak: "高峰", steady: "平稳", strained: "偏低", depleted: "恢复" };

export function FocusPage() { return <FocusAutoStartHost><FocusPageContent /></FocusAutoStartHost>; }
function FocusPageContent() {
  const timezone = useAuthStore(s => s.user?.timezone ?? "Asia/Shanghai");
  const reducedMotion = useReducedMotion();
  const session=useFocusSession(),ownerId=useAuthStore(s=>s.user?.id??"");
  const sessionEpoch = useAuthStore(s => s.sessionEpoch), guest = useAuthStore(s => s.status === "guest");
  const { preferences } = useUserPreferences();
  const storageFailed = useFocusRecords(state => state.storageFailed);
  const records = useFocusRecords(state => state.records);
  const {mode,setMode}=session;
  const [now, setNow] = useState(Date.now());
  const calendar = useFocusCalendar(now, ownerId, timezone);
  const { day, schedule, pending, choose, todayItems: items } = calendar;
  const custom = session.ownerId === ownerId ? session.custom : null;
  const current = custom ? undefined : calendar.current;
  const rows = useRef<HTMLDivElement>(null);
  const unfinished = items.filter(item => item.status !== "completed");
  const ended = unfinished.length > 0 && unfinished.every(item => Date.parse(item.endAt) <= now);
  const [reviewId, setReviewId] = useState("");
  const reviewIndex = Math.max(0, unfinished.findIndex(item => item.id === reviewId));
  const reviewItem = unfinished[reviewIndex];
  const reviewStep = (step: number) => setReviewId(unfinished[(reviewIndex + step + unfinished.length) % unfinished.length].id);
  const allDone = items.length > 0 && !unfinished.length;
  const rowIds = items.map(item => item.id).join(",");
  // Add only the space needed to finish a scroll on a full row.
  useEffect(() => {
    const list = rows.current;
    if (!list || !rowIds || typeof ResizeObserver === "undefined") return;
    const entries = Array.from(list.querySelectorAll<HTMLElement>(".focus-task-row"));
    const updateTail = () => {
      const height = list.clientHeight;
      let used = 0;
      let gap = 0;
      for (let index = entries.length - 1; index >= 0; index--) {
        const size = entries[index].getBoundingClientRect().height;
        if (used + size > height + 0.5) {
          if (used > 0 && size <= height) gap = Math.max(0, height - used);
          break;
        }
        used += size;
      }
      list.style.setProperty("--ledger-tail", gap + "px");
    };
    updateTail();
    const observer = new ResizeObserver(updateTail);
    observer.observe(list);
    entries.forEach(entry => observer.observe(entry));
    return () => { observer.disconnect(); list.style.removeProperty("--ledger-tail"); };
  }, [rowIds]);
  const anchor = current?.id ?? items.find(i => i.status !== "completed" && Date.parse(i.endAt) > now)?.id;
  useEffect(() => {
    const list = rows.current;
    if (!list || !anchor) return;
    const target = Array.from(list.children).find(row => row.getAttribute("data-item") === anchor);
    if (!target) return;
    const frame = requestAnimationFrame(() => {
      const row = target.getBoundingClientRect(), box = list.getBoundingClientRect();
      if (row.top < box.top || row.bottom > box.bottom) list.scrollTop += row.top - box.top;
    });
    return () => cancelAnimationFrame(frame);
  }, [anchor, day]);
  const rest = session.ownerId === ownerId ? session.rest : null;
  const energy = useEnergy(day), history = useRescueHistory(), invalidate = useInvalidateSchedule(), cache = useQueryClient();
  const matchingSession = session.ownerId === ownerId && session.itemId === (custom?.id ?? current?.id);
  const startedAt=matchingSession?session.startedAt:null,savedSeconds=matchingSession?session.savedSeconds:0;
  const [immersive, setImmersive] = useState(false), [fullscreenError, setFullscreenError] = useState<unknown>(null);
  const focusRoot = useRef<HTMLDivElement>(null);
  function exitImmersion() { setImmersive(false); setFullscreenError(null); if (document.fullscreenElement === focusRoot.current) void document.exitFullscreen().catch(() => undefined); }
  async function enterFullscreen() { try { await focusRoot.current?.requestFullscreen(); } catch { setFullscreenError(new Error("浏览器未允许全屏，可继续使用当前沉浸视图。")); } }
  useEffect(() => { if (!immersive) return; function escape(event: KeyboardEvent) { if (event.key === "Escape") exitImmersion(); } document.addEventListener("keydown", escape); return () => document.removeEventListener("keydown", escape); }, [immersive]);
  useEffect(() => { const root = focusRoot.current; return () => { if (document.fullscreenElement === root && document.exitFullscreen) void document.exitFullscreen().catch(() => undefined); }; }, []);
  const running = startedAt !== null, elapsed = savedSeconds;
  useWakeLock(immersive || running || !!rest);
  const total = session.run?.totalSeconds ?? custom?.totalSeconds ?? (current?.durationMinutes ?? preferences.defaultFocusMinutes) * 60;
  useFocusBoundaryClock(setNow, schedule.data?.items, timezone);
  type StatusChange = { itemId: string; updatedAt: string; ownerId: string; epoch: number; status: "in_progress" | "completed"; title: string; total: number; segment: FocusSegment | null };
  function isCurrent(identity: { ownerId: string; epoch: number }) { const auth = useAuthStore.getState(); return auth.user?.id === identity.ownerId && auth.sessionEpoch === identity.epoch; }
  const update = useMutation({retry: false, mutationFn: async (variables: StatusChange) => {
    if (!isCurrent(variables)) throw new Error("账户已切换，请在当前账户重新确认操作。");
    const { itemId, status } = variables;
    const result = unwrap(await apiClient.PATCH("/api/v1/schedule/items/{id}", {
      params: { path: { id: itemId }, header: { "X-Expected-Updated-At": variables.updatedAt } }, body: { status },
    }));
    if (result.item.id !== itemId || result.item.userId !== variables.ownerId || result.item.status !== status) {
      throw new Error("未能确认日程状态，请重新核对日历。");
    }
    return result;
  }, onSuccess: (data, variables) => {
    // A response can arrive after navigation, a time boundary, or account changes.
    // Always bind to the requested item and ignore a previous account's response.
    if (!isCurrent(variables) || data.item.userId !== variables.ownerId) return;
    cache.setQueriesData<ApiComponents["ScheduleItemListResponse"]>({ queryKey: queryKeys.schedule.itemsRoot }, old => old && ({ ...old, items: old.items.map(item => item.id === variables.itemId ? data.item : item) }));
    if (variables.status === "in_progress") { setNow(Date.now()); session.start(variables.ownerId,variables.itemId,data.item.startAt,{ title: variables.title, endAt:data.item.endAt, totalSeconds: variables.total }); }
    else {
      recordFocusSegment(variables.segment, true, cache);
      if (useFocusSession.getState().ownerId === variables.ownerId && useFocusSession.getState().itemId === variables.itemId) session.clear();
    }
    void invalidate();
  }, onError: (error, variables) => {
    if (!isCurrent(variables)) return;
    if (variables.status === "completed") recordFocusSegment(variables.segment, false, cache);
    if (isProblemCode(error, "STALE_BASELINE_VERSION")) void invalidate();
  }});
  const completionConflict = update.variables?.epoch === sessionEpoch && isProblemCode(update.error, "STALE_BASELINE_VERSION");
  const scheduledStarting = useScheduledFocusStarting();
  const updatePending = scheduledStarting || update.isPending && update.variables?.ownerId === ownerId && update.variables.epoch === sessionEpoch;
  function pause() { recordFocusSegment(session.pause(), false, cache); }
  function startWork() {
    if (useFocusSession.getState().startedAt !== null || updatePending) return;
    if (custom) session.start(ownerId, custom.id, new Date().toISOString(), { title: custom.title, goalId: custom.goalId, custom: true, totalSeconds: custom.totalSeconds });
    else if (guest && current) session.start(ownerId, current.id, current.startAt, { title: current.title, totalSeconds: total });
    else if (current) void beginScheduledFocus(current, cache, {totalSeconds: total});
  }
  function complete() {
    if (updatePending) return;
    const segment = session.pause();
    if (guest) session.clear();
    else if (current) update.mutate({ itemId: current.id, updatedAt: current.updatedAt, ownerId, epoch: sessionEpoch, status: "completed", title: current.title, total, segment });
    else if (custom) { recordFocusSegment(segment, true, cache); session.clear(); }
  }
  const nextBreakLong = (session.completedPeriods + 1) % preferences.longBreakInterval === 0;
  function startRest() {
    if ((!running && savedSeconds === 0) || updatePending || rest) return;
    pause();
    session.beginRest((nextBreakLong ? preferences.longBreakMinutes : preferences.shortBreakMinutes) * 60, nextBreakLong ? "long" : "short");
  }
  function finishRest() {
    const latest = useFocusSession.getState().rest;
    if (!rest || latest?.key !== rest.key || !isCurrent(rest)) return;
    session.endRest();
    if (preferences.autoStartNextFocus) startWork();
  }
  function countdownComplete() {
    const run = useFocusSession.getState().run;
    if (run && run.ownerId === ownerId && run.epoch === sessionEpoch) notifyFocusCompletion({ ownerId, sessionEpoch, segmentId: run.countdownCycleId, title: run.title });
  }
  function itemTime(startAt: string, endAt?: string) {
    const startDay = localDate(startAt, timezone), endDay = endAt ? localDate(endAt, timezone) : startDay;
    const start = `${startDay === day ? "" : `${displayDay(startDay, { month: "long", day: "numeric" })} `}${localTime(startAt, timezone)}`;
    return endAt ? `${start} — ${endDay === startDay ? "" : `${displayDay(endDay, { month: "long", day: "numeric" })} `}${localTime(endAt, timezone)}` : start;
  }
  const scheduleReady = !!schedule.data;
  const scheduleNotice = schedule.isError
    ? scheduleReady ? "日历刷新失败，显示上次读取的安排。" : "日历读取失败，暂时无法显示安排。"
    : "正在读取日历安排…";
  const upcoming = pending.filter(item => item.id !== current?.id);
  const association = calendar.pinned ? "本次专注" : current && Date.parse(current.startAt) <= now ? "正在进行" : "下一项";
  void history;





  return <div ref={focusRoot} className={`focus-page ${immersive ? "is-immersive" : ""}`}>
    <section className="focus-mobile-summary" aria-label="今日状态"><h2>{displayDay(day,{month:"long",day:"numeric",weekday:"long"})}</h2><Link to="/energy"><span className="focus-mobile-energy-icon"><BatteryCharging size={20}/></span><span>精力 <strong>{energy.data?.score??"—"}</strong><small>{energy.data?freshnessLabels[energy.data.dataFreshness]:energy.isError?"暂时无法读取精力":"正在读取精力"}</small></span>{energy.data&&<progress value={energy.data.score} max={100} aria-label="今日精力"/>}</Link></section>

    <div className="focus-columns"><div className="focus-main-column"><section className="surface-card focus-control">{immersive && <div className="focus-immersion-toolbar"><p>仅简化本页显示，不会屏蔽系统通知或控制其他应用。</p><div><Button variant="ghost" size="sm" disabled={typeof document.documentElement.requestFullscreen !== "function"} onClick={() => void enterFullscreen()}>浏览器全屏</Button><Button variant="outline" size="sm" onClick={exitImmersion}>退出沉浸</Button></div><InlineError error={fullscreenError} /></div>}
      {completionConflict && <div role="alert" className="focus-schedule-status">
        <span>「{update.variables?.title}」已在其他位置更改，本次未标记完成。请核对最新日程。</span>
        <Button variant="outline" size="sm" onClick={() => update.reset()}>知道了</Button>
      </div>}
      {calendar.stoppedMessage && <Notice>{calendar.stoppedMessage}</Notice>}
      <FocusCustomForm key={`${ownerId}:${sessionEpoch}`} ownerId={ownerId} defaultMinutes={preferences.defaultFocusMinutes} disabled={running || !!rest || updatePending}/>
      {records.filter(record => record.parts > 1 && record.part === 0).map(record => <Notice key={`split-${record.key}`}>「{record.body.title}」的超长专注已按每段最多 24 小时拆为 {record.parts} 段，完整保留计时。{records.filter(part => part.runKey === record.runKey).every(part => part.status === "saved" || records.some(copy => copy.key === part.supersededBy && copy.status === "saved")) ? "全部已保存。" : "保存进度见下方。"}</Notice>)}
      {matchingSession && session.recovered && <p role="status">{running ? "已恢复计时，沿用原开始时间。" : "计时已恢复，仍保持暂停。"}</p>}
      {storageFailed && <p role="alert">此标签页无法暂存计时，请在刷新或离开前重试保存。</p>}
      {records.filter(record => record.status !== "saved" && !record.supersededBy).map(record => <div className="focus-save-status" key={record.key} role="status"><p>{record.status === "failed" ? record.error ? "专注片段尚未保存，已保留原始计时，可重试。" : "已恢复待确认的专注片段，请重试保存。" : "正在保存专注片段…"} <br />{record.body.title} · {record.body.durationSeconds} 秒<br />{localDate(record.body.startedAt,timezone)} {localTime(record.body.startedAt,timezone)} 开始</p>{record.status === "failed" && <><InlineError error={record.error}/><Button variant="outline" size="sm" onClick={() => void sendFocusRecord(record.key, cache)} aria-label={`重试保存 ${record.body.title}`}>重试保存</Button>{canDetachRejectedFocusRecord(record) && <><p>另存会解除本片段的日程和目标关联，保留标题及计时。</p><Button variant="outline" size="sm" onClick={() => saveFocusRecordWithoutLinks(record.key, cache)}>解除失效关联后另存</Button></>}</>}</div>)}
      {calendar.loading && !custom ? <LoadingState label="正在读取日历专注任务"/> : calendar.error && !current && !custom ? <ErrorState error={calendar.error} retry={()=>void calendar.retry()}/> : current || custom ? <>
        {current ? <><div className="focus-calendar-association"><span aria-label="日历关联状态"><CalendarCheck size={14}/>日历 · {association}</span><Link to={`/calendar?day=${localDate(current.startAt,timezone)}&detail=${encodeURIComponent(current.id)}`} aria-label="在日历中查看当前事项">查看事项 <ArrowRight size={13}/></Link></div>
        <div className="focus-session-meta flex flex-wrap justify-between gap-2"><div className="flex gap-2"><span className="badge badge-info">{loadLabels[current.cognitiveLoad]}</span><span className="badge">{categoryLabels[current.category]}</span></div><span className="badge" aria-label="当前事项时间"><Clock3 size={12}/>{itemTime(current.startAt,current.endAt)}</span></div></> : <div className="focus-calendar-association"><span>自定义专注 · 默认 {Math.round(total / 60)} 分钟{custom?.goalId ? " · 已关联目标" : ""}</span>{calendar.current && <Button variant="ghost" size="sm" disabled={running || !!rest || updatePending} onClick={() => choose(calendar.current!.id)}>返回日历事项</Button>}</div>}
        {calendar.error && <InlineError error={calendar.error}/>}
        <h1 className="focus-task-title">{custom?.title ?? current?.title}</h1>
        <div className="focus-timer-panel">{rest ? <p className="focus-rest-label">{rest.kind === "long" ? "长" : "短"}休息中 · 休息不计入专注时长</p> : <div className="segmented" aria-label="计时方式"><button type="button" aria-pressed={mode==="flow"} disabled={running} onClick={()=>setMode("flow")}>正向心流</button><button type="button" aria-pressed={mode==="countdown"} disabled={running} onClick={()=>setMode("countdown")}>任务倒计时</button><button type="button" aria-pressed={immersive} onClick={() => immersive ? exitImmersion() : setImmersive(true)}>沉浸 · 勿扰</button></div>}
          {rest ? <FocusTimer key={`${ownerId}:${sessionEpoch}:rest`} startedAt={rest.startedAt} savedSeconds={0} total={rest.totalSeconds} mode="countdown" completionId={rest.key} onComplete={finishRest} resting/> : <FocusTimer key={`${ownerId}:${sessionEpoch}:work`} startedAt={startedAt} savedSeconds={savedSeconds} total={total} mode={mode} completionId={session.run?.countdownCycleId} onComplete={countdownComplete}/>}
          <div className="focus-timer-actions">{rest ? <Button variant="outline" onClick={() => session.endRest()}>结束休息</Button> : <><Button disabled={updatePending} onClick={()=>running?pause():startWork()} pending={updatePending&&update.variables?.status==="in_progress"}><span className="focus-play-icon-slot inline-grid place-items-center size-[17px]" aria-hidden="true"><AnimatePresence initial={false} mode="popLayout"><m.span key={running ? "pause" : "play"} className="inline-flex items-center justify-center" initial={reducedMotion ? { opacity: 0 } : { opacity: 0, scale: 0.25, filter: "blur(4px)" }} animate={{ opacity: 1, scale: 1, filter: "blur(0px)" }} exit={reducedMotion ? { opacity: 0 } : { opacity: 0, scale: 0.25, filter: "blur(4px)" }} transition={reducedMotion ? { duration: 0.08 } : { type: "spring", duration: 0.3, bounce: 0 }}>{running ? <Pause size={17}/> : <Play size={17}/>}</m.span></AnimatePresence></span><span>{running?"暂停专注":elapsed?"继续专注":"开始专注"}</span></Button><Button variant="outline" disabled={updatePending} onClick={complete} aria-label="完成当前任务"><CheckCheck size={17}/><span>{custom ? "结束专注" : "完成"}</span></Button><Button variant="ghost" disabled={updatePending || (!running && !savedSeconds)} onClick={startRest}>开始{nextBreakLong ? `长休息 · ${preferences.longBreakMinutes}` : `短休息 · ${preferences.shortBreakMinutes}`} 分钟</Button></>}</div>
          <InlineError error={!completionConflict && update.variables?.epoch === sessionEpoch ? update.error : null}/>
        </div>
        <details className="focus-recording-help"><summary>任务说明与计时保存规则</summary><div className="focus-task-detail"><CircleCheck size={19}/><div><strong>{current?.notes||"为这一件事，留一段不被打扰的时间。"}</strong><p>{guest ? "本次预览仅作本地计时，不会更改日程或云端记录。" : "运行满 60 秒后暂停，或完成任务的有效计时会保存至云端；休息不计时。"}</p></div></div></details>
      </> : ended && reviewItem ? <div className="day-close">
        <div className="day-close-head">
          <span><Clock3 size={17}/>今天的日程时段已结束</span>
          <Button variant="ghost" size="sm" aria-label="检查今日日程" onClick={()=>void calendar.retry()}><RefreshCw size={15}/>刷新</Button>
        </div>
        <h1>还有 {unfinished.length} 项未标记完成</h1>
        <p>逐项查看原安排，决定是否需要改期。</p>
        <div className="day-close-review">
          <div aria-live="polite" aria-atomic="true">
            <small>{reviewIndex+1} / {unfinished.length}　{localTime(reviewItem.startAt,timezone)}–{localTime(reviewItem.endAt,timezone)} · {reviewItem.durationMinutes} 分钟</small>
            <strong>{reviewItem.title}</strong>
          </div>
          {unfinished.length>1 && <div className="review-pager">
            <button type="button" aria-label="上一项未完成日程" onClick={()=>reviewStep(-1)}><ChevronLeft size={18}/></button>
            <button type="button" aria-label="下一项未完成日程" onClick={()=>reviewStep(1)}><ChevronRight size={18}/></button>
          </div>}
        </div>
        <div className="day-close-actions">
          <Link className="button button-primary" to={`/calendar?view=day&day=${day}&detail=${encodeURIComponent(reviewItem.id)}`}>
            查看这项日程<ArrowRight size={16}/>
          </Link>
          <Link className="button button-outline" to={`/calendar?view=day&day=${day}`}>回顾今日安排</Link>
        </div>
      </div> : <div className="focus-empty-control">
        {allDone ? <CircleCheck size={34}/> : <Clock3 size={34}/>}
        <h1>{allDone ? "今天的计划已完成" : items.length ? "今天没有更多日程" : "今天还没有安排"}</h1>
        <p className="focus-empty-note">{allDone ? `已完成全部 ${items.length} 项安排，看看今天的专注记录吧。`
          : "可从日历安排任务，也可以直接自定义专注。"}</p>
        <div>
          <Link to={allDone ? "/review" : "/calendar?new=1"} className="button button-primary">
            <CalendarCheck size={16}/>{allDone ? "查看复盘" : "去安排第一段专注"}
          </Link>
          <Button variant="outline" aria-label="检查今日日程" onClick={()=>void calendar.retry()}><RefreshCw size={15}/>刷新</Button>
        </div>
      </div>}
    </section></div>
    <aside className="focus-side-column">{scheduleReady && !schedule.isError && items.length === 0 ? (
      <nav className="surface-card focus-task-list focus-start-links" aria-label="常用入口">
        <h2 className="card-title">常用入口</h2>
        {[
          ["/calendar","查看完整日历","查看近期安排"],
          ["/goals","我的目标","规划目标和执行步骤"],
          ["/energy","精力与心情","记录感受，查看精力趋势"],
        ].map(([path,label,hint]) => <Link key={path} to={path}>
          <span>{label}<small>{hint}</small></span><ArrowRight size={16} aria-hidden="true"/>
        </Link>)}
      </nav>
    ) : <section className="surface-card focus-task-list" data-few={items.length <= 2}><header className="card-header"><h2 className="card-title">今日安排 {scheduleReady && items.length > 0 && <span className="badge ml-2">{items.filter(i=>i.status==="completed").length} / {items.length} 已完成</span>}</h2><Link to="/calendar" className="text-xs text-secondary">查看完整日历 <ArrowRight size={13} className="inline"/></Link></header>
      {(!scheduleReady || schedule.isError) && <div className="focus-schedule-status" role="status">
        <span>{scheduleNotice}</span>
        {schedule.isError && <Button size="sm" variant="outline" disabled={schedule.isFetching} onClick={() => void schedule.refetch()}>
          {schedule.isFetching ? "正在重试…" : "重试读取日历"}
        </Button>}
      </div>}
      {scheduleReady && items.length > 0 && <>{items.length <= 2 && <div className="ledger-total"><span>今日计划</span><strong>{items.reduce((sum, i) => sum + i.durationMinutes, 0)} 分钟</strong></div>}<div className="focus-ledger-heading"><span>开始</span><span>精力</span><span>事项与时长</span><span>状态</span></div><div className="focus-task-rows" ref={rows}>{items.map(i=><button data-item={i.id} type="button" key={i.id} disabled={running||!!rest||updatePending||i.status==="completed"||Date.parse(i.endAt)<=now} onClick={()=>choose(i.id)} className={`focus-task-row ${current?.id===i.id?"selected":""} ${i.status==="completed"?"completed":""}`}><time dateTime={i.startAt}>{localTime(i.startAt,timezone)}</time><span className="focus-row-energy">{(() => {const point=energy.data?.localDay===day && energy.data.timezone===timezone ? energy.data.hourlyCurve.find(p=>Date.parse(p.hourStartAt)<=Date.parse(i.startAt)&&Date.parse(i.startAt)<Date.parse(p.hourStartAt)+3600000) : undefined;return point ? <><i className={`tier-${point.tier}`}/><span className="sr-only">{tierLabels[point.tier]}</span><small aria-hidden="true">{compactTierLabels[point.tier]}</small></> : <small>—</small>;})()}</span><span className="focus-row-title"><strong>{i.title}</strong><small>{i.durationMinutes} 分钟 · {categoryLabels[i.category]}</small></span><span className="badge">{i.status==="completed"?"已完成":current?.id===i.id?"已选中":Date.parse(i.endAt)<=now?"已过时段":i.flexibility==="hard_locked"?"固定":"选择专注"}</span></button>)}</div><CompletionScale completed={items.filter(i=>i.status==="completed").length} total={items.length} label="今日完成" /></>}
    </section>}<section className="focus-support-grid" aria-label="专注辅助工具"><FocusSteps ownerId={ownerId} taskId={current?.id} timezone={timezone} /><details className="focus-sound-disclosure"><summary>背景音</summary><FocusSoundscape ownerId={ownerId} /></details><section className="surface-card focus-energy"><header className="flex items-center justify-between gap-2"><h2 className="card-title">今日精力</h2><span className="badge badge-success">{energy.data?tierLabels[energy.data.tier]:"等待计算"}</span></header>{energy.isError?<ErrorState error={energy.error} retry={()=>void energy.refetch()}/>:energy.isPending?<LoadingState label="正在读取精力状态"/>:<><div className="focus-energy-score"><span>当前精力</span><strong>{energy.data.score}<small> / 100</small></strong></div><EnergyCurve energy={energy.data}/><EnergyRuler score={energy.data.score} /><div className="focus-energy-advice"><BatteryCharging size={16}/><strong>{freshnessLabels[energy.data.dataFreshness]}</strong></div><Link to="/energy" className="text-xs text-secondary">查看来源与节律曲线 <ArrowRight size={12} className="inline"/></Link></>}<QuickFeelingFeedback ownerId={ownerId} /></section></section>
    <div className="focus-bottom-row"><section className="surface-card focus-upcoming-card"><header className="card-header"><h2 className="card-title">后续待办</h2>{scheduleReady && <span className="badge">{upcoming.length} 项</span>}</header>
      <div className="focus-upcoming">
        {(!scheduleReady || schedule.isError) && <p>{scheduleNotice}</p>}{upcoming.slice(0,5).map(i=><button type="button" key={i.id} disabled={running||!!rest||updatePending} onClick={()=>choose(i.id)}><span className={`upcoming-line category-${i.category}`}/><div><strong>{i.title}</strong><small>{categoryLabels[i.category]} · {i.durationMinutes} 分钟</small></div><time dateTime={i.startAt}>{itemTime(i.startAt)}</time></button>)}{scheduleReady && !schedule.isError && upcoming.length===0&&<p>暂时没有更多待办，专注于眼前的这一刻。</p>}</div></section>
    <div className="surface-card focus-utility-stack"><section className="focus-protection"><ShieldCheck size={18}/><div><h2>日程突发调整</h2><p>临时有事？先比较调整方案，再决定是否重排。</p><Link to="/calendar?rescue=1">查看救援方案 <ArrowRight size={12}/></Link></div></section>
    <Link to="/calendar?new=1" className="focus-plan-link"><Timer size={18}/><span><strong>安排新日程</strong><small>前往日历选择时间段</small></span><ArrowRight size={15}/></Link><details className="focus-support-disclosure"><summary>微任务与团队协作</summary><FocusMicrotaskCard /><FocusTeamCard /></details></div></div></aside></div>
  </div>;
}
