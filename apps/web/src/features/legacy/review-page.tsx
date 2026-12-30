import { snapshotChanges, snapshotRange } from "@/features/calendar/rescue-snapshot";
import { Select } from "@/components/ui/select";
import { useMemo, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { CalendarDays, ChevronLeft, ChevronRight, Download, RefreshCw, Search } from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { isProblemCode } from "@/api/errors";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { ErrorState, InlineError, LoadingState } from "@/components/ui/states";
import { strategyLabels, useInvalidateSchedule, useSchedules } from "@/features/calendar/queries";
import { useReviewHistory, useReviewSummary } from "@/features/review/queries";
import { ReviewSummary } from "@/features/review/review-summary";
import { dayRange, localDate, localTime, shiftDay, weekDays } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { LegacyHeader, LocalBadge, SectionHeading } from "./legacy-shared";
import { downloadText, useLocalWorkspace } from "./local-data";

type Snapshot = ApiComponents["RescueSnapshotRecord"];
export function ReviewPage() {
  const identity = useAuthStore(state => state.user?.id ?? "anonymous");
  return <ReviewWorkspace key={identity} />;
}
function ReviewWorkspace() {
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai"), today = localDate(new Date(), timezone);
  const [anchor, setAnchor] = useState(today), [period, setPeriod] = useState("week"), [search, setSearch] = useState(""), [snapshotId, setSnapshotId] = useState<string | null>(null), [exportError, setExportError] = useState<Error | null>(null), [savedKey, setSavedKey] = useState("");
  const workspace = useLocalWorkspace();
  const [edits, setEdits] = useState<Record<string, { note:string; mood:string }>>({});
  const periodRange = useMemo(() => { if (period === "week") { const days = weekDays(anchor); return { first: days[0], last: days[6], ...dayRange(days[0], timezone, 7) }; } const first = `${anchor.slice(0, 7)}-01`, next = new Date(`${first}T12:00:00Z`); next.setUTCMonth(next.getUTCMonth() + 1); const last = shiftDay(next.toISOString().slice(0, 10), -1); return { first, last, from: dayRange(first, timezone).from, to: dayRange(next.toISOString().slice(0, 10), timezone).from }; }, [anchor, period, timezone]);
  const key = `review:${timezone}:${periodRange.first}:${periodRange.last}` as const;
  const savedNote = workspace.data.drafts[`${key}:note`] ?? "";
  const savedMood = workspace.data.drafts[`${key}:mood`] ?? "";
  const {note,mood} = edits[key] ?? {note:savedNote,mood:savedMood};
  const dirty = note !== savedNote || mood !== savedMood;
  function changeNote(next: {note:string; mood:string}) {
    setSavedKey("");
    setEdits(current => ({...current,[key]:next}));
  }
  function saveNote() {
    if (!workspace.update(current => ({ ...current, drafts: { ...current.drafts, [`${key}:note`]:note, [`${key}:mood`]:mood } }))) return;
    setEdits(current => { const next = {...current}; delete next[key]; return next; });
    setSavedKey(key);
  }
  const schedule = useSchedules(periodRange.from, periodRange.to), history = useReviewHistory(periodRange.first, periodRange.last), summary = useReviewSummary(periodRange.first, periodRange.last), invalidate = useInvalidateSchedule();
  const undo = useMutation({ mutationFn: async (id: string) => unwrap(await apiClient.POST("/api/v1/schedule/rescue/undo", { body: { snapshotId: id } })), onSuccess: async (_, id) => {
    setSnapshotId(current => current === id ? null : current);
    await invalidate();
  }, onError: async error => {
    if (isProblemCode(error,"ALREADY_REVERTED") || isProblemCode(error,"SNAPSHOT_RESTORE_CONFLICT")) await invalidate();
  } });
  const items = (schedule.data?.items ?? []).filter(item => item.status !== "cancelled");
  const snapshots = useMemo(() => {
    const records = new Map<string, Snapshot>();
    for (const page of history.data?.pages ?? []) {
      for (const record of page.snapshots) {
        if (record.localDay >= periodRange.first && record.localDay <= periodRange.last) records.set(record.id, record);
      }
    }
    return [...records.values()];
  }, [history.data, periodRange.first, periodRange.last]);
  const snapshot = snapshots.find(record => record.id === snapshotId);
  const alreadyReverted = snapshot?.status === "reverted" || (undo.variables === snapshotId && isProblemCode(undo.error,"ALREADY_REVERTED"));
  const total = summary.data?.rescue.totalCount;
  const more = history.hasNextPage && (total === undefined || snapshots.length < total);
  const incomplete = more || (total !== undefined && total !== snapshots.length);
  const coverage = total === undefined ? `本周期已载入 ${snapshots.length} 条` : `本周期已载入 ${snapshots.length} / ${total} 条`;
  const term = search.trim().toLowerCase();
  const filtered = term ? snapshots.filter(record => {
    const matches = (item: {title: string}) => item.title.toLowerCase().includes(term);
    return strategyLabels[record.strategy].includes(term) || record.afterItems.some(matches) || record.beforeItems?.some(matches);
  }) : snapshots;
  function move(amount: number) { if (period === "week") setAnchor(shiftDay(anchor, amount * 7)); else { const date = new Date(`${anchor.slice(0, 7)}-01T12:00:00Z`); date.setUTCMonth(date.getUTCMonth() + amount); setAnchor(date.toISOString().slice(0, 10)); } }
  function report() { try { downloadText(`时序复盘-${periodRange.first}.json`, JSON.stringify({ format: "shixu-review", period: { from: periodRange.first, to: periodRange.last, timezone }, reviewSummary: summary.data, plannedItems: items, rescueSnapshots: snapshots, rescueDetailsComplete: !incomplete, note, mood, limitations: "周期汇总来自服务端全部周期记录，精力只含每日最新已存快照且不补缺失日期；实际专注汇总按片段开始日期归属，包含已保存的运行秒数、不含暂停和休息；不含专注片段原始明细。" + (incomplete ? "救援快照明细仅包含已载入的本周期记录。" : "") }, null, 2)); setExportError(null); } catch (cause) { setExportError(cause as Error); } }
  return <div className="legacy-page legacy-review"><LegacyHeader eyebrow="系统审计 / 调度运行记录" title="智能复盘" actions={<Button variant="outline" onClick={report} disabled={!summary.data || !schedule.data || !history.data || summary.isError || schedule.isError || history.isError || history.isFetching || schedule.isFetching || summary.isFetching}><Download size={15} />导出报告</Button>} />
    <div className="legacy-review-toolbar"><div className="legacy-segmented"><button type="button" aria-pressed={period === "week"} onClick={() => setPeriod("week")}>周复盘</button><button type="button" aria-pressed={period === "month"} onClick={() => setPeriod("month")}>月复盘</button></div><div className="legacy-date-pager"><Button variant="ghost" size="icon" aria-label="上个周期" onClick={() => move(-1)}><ChevronLeft size={17} /></Button><CalendarDays size={16} /><span>{periodRange.first} ~ {periodRange.last}</span><Button variant="ghost" size="sm" onClick={() => setAnchor(today)}>当前{period === "week" ? "周" : "月"}</Button><Button variant="ghost" size="icon" aria-label="下个周期" onClick={() => move(1)}><ChevronRight size={17} /></Button></div></div><InlineError error={exportError} />
    {schedule.isError && <div className="legacy-actions review-retry">
      <p role="alert">日程明细未能加载，暂时无法导出报告。</p>
      <Button variant="outline" disabled={schedule.isFetching} onClick={() => void schedule.refetch()}>重试加载日程明细</Button>
    </div>}
    {summary.isError && summary.data && <Button variant="outline" disabled={summary.isFetching} onClick={() => void summary.refetch()}>重试更新周期统计</Button>}
    {summary.isPending ? <LoadingState label="正在读取完整周期复盘" /> : summary.data ? <><InlineError error={summary.error} /><ReviewSummary summary={summary.data} /></> : <ErrorState error={summary.error} retry={() => void summary.refetch()} />}
    <section className="legacy-card legacy-audit"><SectionHeading title="日程调整记录"><label className="legacy-search"><Search size={14} /><input type="search" aria-label="搜索日程或方案" onKeyDown={event => { if (event.key === "Escape" && search && !event.nativeEvent.isComposing) { event.preventDefault(); event.stopPropagation(); setSearch(""); } }} value={search} onChange={event => setSearch(event.target.value)} placeholder="搜索日程或方案…" /></label></SectionHeading>{history.data && <p className="legacy-muted" role="status">{coverage}{term && `，匹配 ${filtered.length} 条`}。{incomplete && "搜索和导出仅包含已载入的明细。"}{term && "导出不受搜索条件影响。"}</p>}
      {history.isError && history.data && !history.isFetchNextPageError && <ErrorState error={history.error} retry={() => void history.refetch()} />}
      {history.isPending ? <LoadingState label="正在读取日程调整记录" /> : history.isError && !history.data ? <ErrorState error={history.error} retry={() => void history.refetch()} /> : !filtered.length ? <p role="status">{incomplete ? (term ? "已载入的记录中暂无匹配项。" : "本周期明细尚未载入完整。") : term ? "没有匹配的记录，请尝试其他关键字。" : "本周期暂无日程调整记录"}</p> : <div className="legacy-table-scroll"><table className="legacy-table"><thead><tr><th>调整时间</th><th>原因</th><th>采用方案</th><th>涉及日程</th><th>执行状态</th><th>详情</th></tr></thead><tbody>{filtered.map(record => <tr key={record.id}><td>{localDate(record.appliedAt, timezone)}<small>{localTime(record.appliedAt, timezone)}</small></td><td>{{ urgent_task: "紧急任务", team_meeting_overload: "团队会议过载", wearable_fatigue: "穿戴疲劳" }[record.triggerReason]}</td><td>{strategyLabels[record.strategy]}</td><td>{snapshotChanges(record).length} 项日程</td><td><span className="legacy-badge">{record.status === "applied" ? "已采用" : "已撤销"}</span></td><td><Button variant="ghost" size="sm" onClick={() => { if (!undo.isPending) undo.reset(); setSnapshotId(record.id); }}>查看调整</Button></td></tr>)}</tbody></table></div>}
      {history.isFetchNextPageError && <InlineError error={history.error} />}
      {more && (!history.isError || history.isFetchNextPageError) && <Button variant="outline" disabled={history.isFetching} onClick={() => void history.fetchNextPage()}>
        {history.isFetchingNextPage ? "正在读取…" : history.isFetchNextPageError ? "重试加载更早记录" : "加载更早记录"}
      </Button>}
      {!!history.data && !more && incomplete && !history.isError && <Button variant="outline" disabled={history.isFetching || summary.isFetching} onClick={() => void Promise.all([history.refetch(), summary.refetch()])}>刷新统计与明细</Button>}
    </section>

    <section className="legacy-card"><SectionHeading title="本次复盘笔记" ><LocalBadge /></SectionHeading><p className="legacy-muted">{periodRange.first} 至 {periodRange.last}</p>
      {(workspace.data.drafts.reviewNote || workspace.data.drafts.mood) && <details><summary>查看未归档的旧笔记</summary>
        <p>{workspace.data.drafts.mood} {workspace.data.drafts.reviewNote}</p>
        <Button variant="outline" disabled={!!note || !!mood} onClick={()=>changeNote({note:workspace.data.drafts.reviewNote ?? "",mood:workspace.data.drafts.mood ?? ""})}>复制到本周期</Button>
      </details>}<form className="legacy-form" onSubmit={event => { event.preventDefault(); saveNote(); }}><div className="legacy-form-grid"><label>此刻的状态<Select variant="soft" value={mood} onValueChange={value => { changeNote({note,mood:value}); }} options={[{ value: "", label: "不记录" }, { value: "平静", label: "平静" }, { value: "专注", label: "专注" }, { value: "疲劳", label: "疲劳" }, { value: "压力较大", label: "压力较大" }]} /></label><label>复盘笔记<textarea value={note} onChange={event => { changeNote({note:event.target.value,mood}); }} rows={3} placeholder="哪些安排有效？下一次想调整什么？" /></label></div><InlineError error={workspace.error} /><div className="legacy-actions"><Button type="submit">保存本机笔记</Button>{dirty && <span role="status">尚未保存，导出将包含当前内容</span>}{!dirty && savedKey === key && <span role="status" className="legacy-positive">笔记已保存 · 仅本机</span>}</div></form></section>
    <Drawer open={Boolean(snapshot)} onOpenChange={open => !open && !undo.isPending && setSnapshotId(null)}
      title="日程调整详情" description="比较调整前后的日程，也可以撤销这次调整。">
      {snapshot && <div className="legacy-detail">
        <h3>{strategyLabels[snapshot.strategy]}</h3>
        <p>计划日期 {snapshot.localDay} · {alreadyReverted ? "已撤销" : "已采用"}</p>
        <SnapshotDetails key={snapshot.id} snapshot={snapshot} timezone={timezone} />
        <InlineError error={undo.variables === snapshotId ? undo.error : null} />
        <Button disabled={alreadyReverted || (undo.variables === snapshotId && isProblemCode(undo.error,"SNAPSHOT_RESTORE_CONFLICT")) || history.isError || history.isFetching}
          pending={undo.isPending} onClick={() => undo.mutate(snapshot.id)}>
          <RefreshCw size={15} />撤销本次调整
        </Button>
      </div>}
    </Drawer>
  </div>;
}


function SnapshotDetails({snapshot, timezone}: {snapshot: Snapshot; timezone: string}) {
  const changes = snapshotChanges(snapshot);
  const affected = new Set(changes.map(({item}) => item.id));
  const unchanged = snapshot.afterItems.filter(item => !affected.has(item.id));
  return <section className="review-snapshot">
    <h4>变动日程（{changes.length}）</h4>
    {changes.map(({item,old}) => <div className="legacy-snapshot-row" key={item.id}>
      <strong>{item.title}</strong>
      {old && old.title !== item.title && <span>原名称 <b>{old.title}</b></span>}
      {old && <span>原时段　{snapshotRange(old,timezone)}</span>}
      <span className="snapshot-new-time">{old ? "调整后" : "新增"}　{snapshotRange(item,timezone)}</span>
      <span>{item.durationMinutes} 分钟</span>
    </div>)}
    {unchanged.length > 0 && <details>
      <summary>保持不变的日程（{unchanged.length}）</summary>
      {unchanged.map(item => <div className="legacy-snapshot-row" key={item.id}>
        <strong>{item.title}</strong>
        <span>{snapshotRange(item,timezone)} · {item.durationMinutes} 分钟</span>
      </div>)}
    </details>}
  </section>;
}
