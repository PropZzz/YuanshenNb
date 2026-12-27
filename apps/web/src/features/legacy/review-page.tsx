import { Select } from "@/components/ui/select";
import { useMemo, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { CalendarDays, ChevronLeft, ChevronRight, Download, RefreshCw, Search } from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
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
  const [anchor, setAnchor] = useState(today), [period, setPeriod] = useState("week"), [search, setSearch] = useState(""), [snapshot, setSnapshot] = useState<Snapshot | null>(null), [exportError, setExportError] = useState<Error | null>(null), [saved, setSaved] = useState(false);
  const workspace = useLocalWorkspace(), [note, setNote] = useState(workspace.data.drafts.reviewNote ?? ""), [mood, setMood] = useState(workspace.data.drafts.mood ?? "");
  const periodRange = useMemo(() => { if (period === "week") { const days = weekDays(anchor); return { first: days[0], last: days[6], ...dayRange(days[0], timezone, 7) }; } const first = `${anchor.slice(0, 7)}-01`, next = new Date(`${first}T12:00:00Z`); next.setUTCMonth(next.getUTCMonth() + 1); const last = shiftDay(next.toISOString().slice(0, 10), -1); return { first, last, from: dayRange(first, timezone).from, to: dayRange(next.toISOString().slice(0, 10), timezone).from }; }, [anchor, period, timezone]);
  const schedule = useSchedules(periodRange.from, periodRange.to), history = useReviewHistory(), summary = useReviewSummary(periodRange.first, periodRange.last), invalidate = useInvalidateSchedule();
  const undo = useMutation({ mutationFn: async (id: string) => unwrap(await apiClient.POST("/api/v1/schedule/rescue/undo", { body: { snapshotId: id } })), onSuccess: async () => { setSnapshot(null); await invalidate(); } });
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
  const total = summary.data?.rescue.totalCount;
  const more = history.hasNextPage && (total === undefined || snapshots.length < total);
  const incomplete = more || (total !== undefined && total !== snapshots.length);
  const coverage = total === undefined ? `本周期已载入 ${snapshots.length} 条` : `本周期已载入 ${snapshots.length} / ${total} 条`;
  const filtered = snapshots.filter(record => record.afterItems.some(item => item.title.toLocaleLowerCase().includes(search.toLocaleLowerCase())) || strategyLabels[record.strategy].includes(search));
  function move(amount: number) { if (period === "week") setAnchor(shiftDay(anchor, amount * 7)); else { const date = new Date(`${anchor.slice(0, 7)}-01T12:00:00Z`); date.setUTCMonth(date.getUTCMonth() + amount); setAnchor(date.toISOString().slice(0, 10)); } }
  function report() { try { downloadText(`时序复盘-${periodRange.first}.json`, JSON.stringify({ format: "shixu-review", period: { from: periodRange.first, to: periodRange.last, timezone }, reviewSummary: summary.data, plannedItems: items, rescueSnapshots: snapshots, rescueDetailsComplete: !incomplete, note: workspace.data.drafts.reviewNote ?? "", mood: workspace.data.drafts.mood ?? "", limitations: "周期汇总来自服务端全部周期记录，精力只含每日最新已存快照且不补缺失日期；实际专注汇总按片段开始日期归属，包含已保存的运行秒数、不含暂停和休息；不含专注片段原始明细。" + (incomplete ? "救援快照明细仅包含已载入的本周期记录。" : "") }, null, 2)); setExportError(null); } catch (cause) { setExportError(cause as Error); } }
  return <div className="legacy-page legacy-review"><LegacyHeader eyebrow="系统审计 / 调度运行记录" title="智能复盘" actions={<Button variant="outline" onClick={report} disabled={!summary.data || !schedule.data || !history.data || summary.isError || schedule.isError || history.isError || history.isFetching}><Download size={15} />导出报告</Button>} />
    <div className="legacy-review-toolbar"><div className="legacy-segmented"><button type="button" aria-pressed={period === "week"} onClick={() => setPeriod("week")}>周复盘</button><button type="button" aria-pressed={period === "month"} onClick={() => setPeriod("month")}>月复盘</button></div><div className="legacy-date-pager"><Button variant="ghost" size="icon" aria-label="上个周期" onClick={() => move(-1)}><ChevronLeft size={17} /></Button><CalendarDays size={16} /><span>{periodRange.first} ~ {periodRange.last}</span><Button variant="ghost" size="sm" onClick={() => setAnchor(today)}>当前{period === "week" ? "周" : "月"}</Button><Button variant="ghost" size="icon" aria-label="下个周期" onClick={() => move(1)}><ChevronRight size={17} /></Button></div></div><InlineError error={exportError} />
    {summary.isPending ? <LoadingState label="正在读取完整周期复盘" /> : summary.data ? <><InlineError error={summary.error} /><ReviewSummary summary={summary.data} /></> : <ErrorState error={summary.error} retry={() => void summary.refetch()} />}
    <InlineError error={schedule.error} />
    <section className="legacy-card legacy-audit"><SectionHeading title="日程调整记录"><label className="legacy-search"><Search size={14} /><input aria-label="过滤紧急任务名称" value={search} onChange={event => setSearch(event.target.value)} placeholder="搜索日程或方案…" /></label></SectionHeading>{history.data && <p className="legacy-muted" role="status">{coverage}{incomplete ? "，搜索和导出仅包含已载入的明细。" : "。"}</p>}
      {history.isPending ? <LoadingState label="正在读取救援历史" /> : history.isError && !history.isFetchNextPageError ? <ErrorState error={history.error} retry={() => void history.refetch()} /> : !filtered.length ? <p role="status">{incomplete ? "已载入的记录中暂无匹配项。" : search ? "没有匹配的记录，请尝试其他关键字。" : "暂无救援记录"}</p> : <div className="legacy-table-scroll"><table className="legacy-table"><thead><tr><th>调整时间</th><th>原因</th><th>采用方案</th><th>涉及日程</th><th>执行状态</th><th>详情</th></tr></thead><tbody>{filtered.map(record => <tr key={record.id}><td>{record.localDay}<small>{localTime(record.appliedAt, timezone)}</small></td><td>{{ urgent_task: "紧急任务", team_meeting_overload: "团队会议过载", wearable_fatigue: "穿戴疲劳" }[record.triggerReason]}</td><td>{strategyLabels[record.strategy]}</td><td>{record.afterItems.length} 项日程</td><td><span className="legacy-badge">{record.status === "applied" ? "已采用" : "已撤销"}</span></td><td><Button variant="ghost" size="sm" onClick={() => { undo.reset(); setSnapshot(record); }}>查看调整</Button></td></tr>)}</tbody></table></div>}
      {history.isFetchNextPageError && <InlineError error={history.error} />}
      {more && (!history.isError || history.isFetchNextPageError) && <Button variant="outline" disabled={history.isFetching} onClick={() => void history.fetchNextPage()}>
        {history.isFetchingNextPage ? "正在读取…" : history.isFetchNextPageError ? "重试加载更早记录" : "加载更早记录"}
      </Button>}
      {!!history.data && !more && incomplete && !history.isError && <Button variant="outline" disabled={history.isFetching || summary.isFetching} onClick={() => void Promise.all([history.refetch(), summary.refetch()])}>刷新统计与明细</Button>}
    </section>

    <section className="legacy-card"><SectionHeading title="本次复盘笔记" detail="由你填写"><LocalBadge /></SectionHeading><form className="legacy-form" onSubmit={event => { event.preventDefault(); if (workspace.update(current => ({ ...current, drafts: { ...current.drafts, reviewNote: note, mood } }))) setSaved(true); }}><div className="legacy-form-grid"><label>此刻的状态<Select variant="soft" value={mood} onValueChange={value => { setMood(value); setSaved(false); }} options={[{ value: "", label: "不记录" }, { value: "平静", label: "平静" }, { value: "专注", label: "专注" }, { value: "疲劳", label: "疲劳" }, { value: "压力较大", label: "压力较大" }]} /></label><label>复盘笔记<textarea value={note} onChange={event => { setNote(event.target.value); setSaved(false); }} rows={3} placeholder="哪些安排有效？下一次想调整什么？" /></label></div><InlineError error={workspace.error} /><div className="legacy-actions"><Button type="submit">保存本机笔记</Button>{saved && <span role="status" className="legacy-positive">笔记已保存 · 仅本机</span>}</div></form></section>
    <Drawer open={Boolean(snapshot)} onOpenChange={open => !open && setSnapshot(null)} title="日程调整详情" description="比较调整前后的日程，也可以撤销这次调整。">{snapshot && <div className="legacy-detail"><h3>{strategyLabels[snapshot.strategy]}</h3><p>{snapshot.localDay} · {snapshot.status === "reverted" ? "已撤销" : "已采用"}</p>{([['应用前', snapshot.beforeItems], ['应用后', snapshot.afterItems]] as const).map(([label, list]) => <section key={label}><h4>{label}</h4>{list.map(item => <div className="legacy-snapshot-row" key={item.id}><strong>{item.title}</strong><span>{localTime(item.startAt, timezone)}–{localTime(item.endAt, timezone)} · {item.durationMinutes}m</span></div>)}</section>)}<InlineError error={undo.error} /><Button disabled={snapshot.status === "reverted"} pending={undo.isPending} onClick={() => undo.mutate(snapshot.id)}><RefreshCw size={15} />撤销本次调整</Button></div>}</Drawer>
  </div>;
}
