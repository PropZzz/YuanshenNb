import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import type { ApiComponents } from "@/api/client";
import { Button } from "@/components/ui/button";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { Drawer } from "@/components/ui/drawer";
import { Dialog } from "@/components/ui/dialog";
import { ErrorState, InlineError, LoadingState, Notice } from "@/components/ui/states";
import { localDate, localTime } from "@/lib/datetime";
import type { MoodEntry, MoodJournal } from "./mood-queries";
import "./mood-journal.css";

const emotions = [{ value: "Serene", label: "平静" }, { value: "Focused", label: "专注" }, { value: "Fatigued", label: "轻微疲倦" }, { value: "Anxious", label: "焦虑烦躁" }, { value: "Exhausted", label: "深度倦怠" }] as const;
function Symbol({ children }: { children: string }) { return <SemanticIcon name={children} />; }

export function LegacyMoodImport({ journal }: { journal: MoodJournal }) {
  const [open, setOpen] = useState(false), [done, setDone] = useState(false);
  async function confirm() { if (await journal.importLegacy()) { setOpen(false); setDone(true); } }
  return <>
    <InlineError error={journal.legacyError} />
    {journal.legacyCount > 0 && <div className="mood-import-notice"><p>检测到 {journal.legacyCount} 条旧本机记录。只有你确认后才会上传到云端，仅本人可见。</p><Button variant="outline" size="sm" disabled={journal.isSaving || journal.isDeleting} onClick={() => { journal.resetImport(); setOpen(true); }}>导入旧本机记录</Button></div>}
    {done && <p role="status" className="mood-save-note">旧本机记录已全部导入云端，对应本机旧数据已清除。</p>}
    <Dialog open={open} onOpenChange={next => { if (!journal.isImporting) setOpen(next); }} title="导入旧本机心境记录？" description={`将 ${journal.legacyCount} 条旧本机记录上传到当前账号的私有云端。全部上传成功后才清除对应本机旧数据。`}>
      <p>主观心境独立云端保存，作为当日精力预测的温和软校准，不伪装成穿戴测量。导入失败会保留原始本机记录；重试时会跳过已成功上传的记录。</p>
      <InlineError error={journal.importError} />
      <div className="form-actions"><Button variant="ghost" disabled={journal.isImporting} onClick={() => setOpen(false)}>取消</Button><Button pending={journal.isImporting} onClick={() => void confirm()}>确认导入云端</Button></div>
    </Dialog>
  </>;
}

export function MoodCheckIn({ journal, timezone, day }: { journal: MoodJournal; timezone: string; day: string }) {
  const [selected, setSelected] = useState<MoodEntry["emotion"]>("Focused"), [note, setNote] = useState(""), [saved, setSaved] = useState<false | "current" | "previous">(false);
  const editVersion = useRef(0);
  const todayCount = journal.entries.filter(entry => localDate(entry.recordedAt, timezone) === day).length;
  async function submit(event: FormEvent) {
    event.preventDefault(); setSaved(false);
    const version = editVersion.current;
    if (await journal.record(selected, note)) {
      const unchanged = version === editVersion.current;
      if (unchanged) setNote("");
      setSaved(unchanged ? "current" : "previous");
    }
  }
  return <article className="surface-card mood-checkin">
    <header><div><h2>记录心情</h2><p>{journal.isGuest ? "游客示例 · 只读。登录后可保存自己的主观心境，并用于温和校准精力预测。" : "心情记录会帮助估算今天的精力。"}</p></div><span>{journal.isGuest ? `今日 ${todayCount} 条示例 · 只读` : journal.isPending ? "正在读取" : journal.isError ? "读取失败" : `今日 ${todayCount} 次`}</span></header>
    <div className="mood-options" aria-label="选择当下心境">{emotions.map(emotion => <button type="button" key={emotion.value} className={`mood-option mood-${emotion.value} ${selected === emotion.value ? "selected" : ""}`} aria-label={`${emotion.label} ${emotion.value}`} aria-pressed={selected === emotion.value} onClick={() => { setSelected(emotion.value); setSaved(false); editVersion.current++; }}><i /><strong>{emotion.label}</strong></button>)}</div>
    <form onSubmit={event => void submit(event)} className="mood-note-form"><label className="sr-only" htmlFor="mood-note-input">添加状态笔记</label><input id="mood-note-input" value={note} maxLength={1000} onChange={event => { setNote(event.target.value); setSaved(false); editVersion.current++; }} autoComplete="off" placeholder="添加简短状态笔记，记录此刻的感受…" /><Button type="submit" variant="secondary" pending={journal.isSaving} disabled={journal.isImporting || journal.isDeleting}><Symbol>check</Symbol>记录打卡</Button></form>
    <InlineError error={journal.createKind === "checkin" ? journal.createError : null} />
    {saved && <p role="status" className="mood-save-note">{saved === "current" ? "已保存到云端，仅本人可见。" : "上一条已保存，当前修改尚未提交。"}</p>}
  </article>;
}

export function MoodTimeline({ journal, timezone, day, onAdd }: { journal: MoodJournal; timezone: string; day: string; onAdd: () => void }) {
  const [selected, setSelected] = useState<MoodEntry>(), [confirmDelete, setConfirmDelete] = useState(false);
  const entries = journal.entries.filter(entry => localDate(entry.recordedAt, timezone) === day);
  async function removeSelected() { if (selected && await journal.deleteEntry(selected.id)) { setConfirmDelete(false); setSelected(undefined); } }
  return <>
    <section className="surface-card mood-timeline"><header><div><h2>今日记录</h2><p>{journal.isGuest ? "游客示例 · 只读，以下不是你的个人记录" : "心境与恢复练习"}</p></div><Button variant="ghost" size="sm" onClick={onAdd}><Symbol>add</Symbol>补记一条</Button></header>
      <div className="mood-timeline-list">{journal.isPending ? <LoadingState label={journal.isGuest ? "正在读取游客心境示例" : "正在读取云端心境记录"} /> : journal.isError ? <ErrorState error={journal.error} retry={() => void journal.refetch()} /> : entries.length ? entries.map(entry => <button type="button" className="mood-log" key={entry.id} aria-label="查看打卡详情" onClick={() => { journal.resetDelete(); setSelected(entry); }}><div><time dateTime={entry.recordedAt}>{localTime(entry.recordedAt, timezone)}</time><span className={`mood-log-label mood-label-${entry.emotion}`}>{emotions.find(emotion => emotion.value === entry.emotion)?.label}</span><small>{journal.isGuest ? "游客示例 · 只读" : entry.kind === "breathing" ? "恢复练习 · 云端" : "私有云端"}</small></div><p>{entry.note || "无附带备注，已记录当下感受。"}</p></button>) : <div className="mood-empty"><Symbol>edit_note</Symbol><strong>今天还没有心境记录</strong><p>{journal.isGuest ? "登录正式账号后可创建自己的心境记录。" : "选择当下的感受，留下第一条只属于你的云端记录。"}</p></div>}</div>
      <footer><Symbol>info</Symbol>心情和呼吸记录会同步到你的账号，仅自己可见。</footer>
    </section>
    <Drawer open={!!selected} onOpenChange={open => { if (!open && !journal.isDeleting) { setSelected(undefined); setConfirmDelete(false); } }} title="心境打卡详情" description={journal.isGuest ? "这是游客只读示例，未保存到你的云端账号。" : "此条保存在当前账号的云端，仅本人可见。"} width={420} className="mood-detail-drawer">{selected && <>
      <div className="mood-detail-heading"><span className={`mood-log-label mood-label-${selected.emotion}`}>{emotions.find(emotion => emotion.value === selected.emotion)?.label}</span><time dateTime={selected.recordedAt}>{localDate(selected.recordedAt, timezone)} {localTime(selected.recordedAt, timezone)}</time></div><p className="mood-detail-note">{selected.note || "无附带备注。"}</p>
      <dl className="mood-detail-fields"><div><dt>记录类型</dt><dd>{selected.kind === "breathing" ? "五分钟呼吸练习完成" : "主观心境打卡"}</dd></div><div><dt>保存范围</dt><dd>{journal.isGuest ? "游客静态示例" : "仅自己可见"}</dd></div><div><dt>展示时区</dt><dd>{timezone}</dd></div><div><dt>对精力的影响</dt><dd>{selected.kind === "breathing" ? "帮助估算休息后的恢复情况" : "近期感受对精力估算的影响更大"}</dd></div></dl>
      <Button variant="danger" disabled={journal.isImporting || journal.isSaving || journal.isDeleting} onClick={() => { journal.resetDelete(); setConfirmDelete(true); }}>删除记录</Button>
    </>}</Drawer>
    <Dialog open={confirmDelete} onOpenChange={open => { if (!journal.isDeleting) setConfirmDelete(open); }} title="删除这条心境记录？" description={journal.isGuest ? "游客示例为只读，删除操作需要登录正式账号。" : "确认后将从当前账号的云端删除，无法恢复。删除后服务端会重新校准当日精力预测，不会改动日程。"}><InlineError error={journal.deleteError} /><div className="form-actions"><Button variant="ghost" disabled={journal.isDeleting} onClick={() => setConfirmDelete(false)}>取消</Button><Button variant="danger" pending={journal.isDeleting} onClick={() => void removeSelected()}>确认删除</Button></div></Dialog>
  </>;
}

export function CareTools({ journal, open, onOpenChange }: { journal: MoodJournal; open: boolean; onOpenChange: (open: boolean) => void }) {
  const [deadline, setDeadline] = useState<number>(), [now, setNow] = useState(Date.now()), [snoozedUntil, setSnoozedUntil] = useState<number>();
  useEffect(() => {
    if ((!open || deadline === undefined) && snoozedUntil === undefined) return;
    const id = window.setInterval(() => setNow(Date.now()), 250); return () => window.clearInterval(id);
  }, [open, deadline, snoozedUntil]);
  const remaining = deadline === undefined ? 300 : Math.max(0, Math.ceil((deadline - now) / 1000)), elapsed = 300 - remaining;
  const phase = elapsed % 19 < 4 ? "缓慢吸气" : elapsed % 19 < 11 ? "舒适停顿" : "缓慢呼气";
  const phaseSeconds = elapsed % 19 < 4 ? 4 - elapsed % 19 : elapsed % 19 < 11 ? 11 - elapsed % 19 : 19 - elapsed % 19;
  function close() { if (!journal.isSaving) { onOpenChange(false); setDeadline(undefined); } }
  async function complete() { if (deadline !== undefined && remaining === 0 && await journal.record("Serene", "完成了 5 分钟呼吸节律练习。", "breathing")) { onOpenChange(false); setDeadline(undefined); } }
  return <>
    <section className={`mood-care-strip ${snoozedUntil && snoozedUntil > now ? "mood-care-snoozed" : ""}`}><span className="mood-care-icon"><Symbol>psychology_alt</Symbol></span><div><h2>关怀与恢复建议 <span>{journal.isGuest ? "游客示例 · 只读" : "本机计时 · 完成后确认存云端"}</span></h2><p>{snoozedUntil && snoozedUntil > now ? "已暂缓关怀提示，将在本页停留满 5 分钟后重新显示。不会发送系统推送。" : "为当下留一点恢复空间。可以尝试一段舒适的呼吸练习，或整理适合轻松完成的小事。"}</p></div><div className="mood-care-actions"><Button variant="ghost" onClick={() => onOpenChange(true)}><Symbol>self_improvement</Symbol>开始 5 分钟呼吸练习</Button><Link to="/micro" className="button button-ghost"><Symbol>checklist</Symbol>查看微任务</Link><Button variant="ghost" size="icon" aria-label="5分钟后在本页提醒" title="5分钟后在本页提醒" onClick={() => { setNow(Date.now()); setSnoozedUntil(Date.now() + 300000); }}><Symbol>alarm</Symbol></Button></div></section>
    <Dialog open={open} onOpenChange={next => { if (!next) close(); }} title="5分钟极简节律重置" description="按舒适的节奏呼吸，可以随时停止；完成后确认入库可帮助回补急性认知疲劳，不会自动调整日程。"><div className="mood-breathing-guide"><div className={`mood-breath-circle ${deadline !== undefined && remaining > 0 ? "is-running" : ""}`}><span>{deadline === undefined ? "5m" : remaining === 0 ? "完成" : `${phaseSeconds}s`}</span></div><strong>{deadline === undefined ? "准备好，再开始" : remaining === 0 ? "练习计时已完成" : phase}</strong><time role="timer" aria-label="呼吸练习剩余时间">{String(Math.floor(remaining / 60)).padStart(2, "0")}:{String(remaining % 60).padStart(2, "0")}</time></div><Notice>{journal.isGuest ? "游客可体验本机计时，完成记录需登录后保存。" : "完成记录仅在五分钟计时结束且你确认后写入云端，仅本人可见。提前关闭不会记录为完成。"}</Notice><InlineError error={journal.createKind === "breathing" ? journal.createError : null} /><div className="form-actions">{deadline === undefined ? <Button variant="outline" onClick={() => { setNow(Date.now()); setDeadline(Date.now() + 300000); }}>开始 5 分钟练习</Button> : <Button variant="ghost" disabled={journal.isSaving} onClick={close}>结束练习</Button>}<Button variant="secondary" pending={journal.isSaving} disabled={deadline === undefined || remaining > 0 || journal.isImporting || journal.isDeleting} onClick={() => void complete()}>完成呼吸并记入恢复</Button></div></Dialog>
  </>;
}

export function SourceDetails({ energy, open, onOpenChange }: { energy: ApiComponents["EnergyTodayResponse"]; open: boolean; onOpenChange: (open: boolean) => void }) {
  const diagnostics = energy.diagnostics, sources = { health_connect: "Health Connect", ble_gatt: "BLE 心率设备", replay_demo: "回放测试源" };
  return <Drawer open={open} onOpenChange={onOpenChange} width={480} title="穿戴数据来源详情" description="查看最近同步的记录和精力估算依据。" className="energy-source-drawer"><dl className="mood-detail-fields"><div><dt>当前数据来源</dt><dd>{diagnostics.primarySource ? sources[diagnostics.primarySource] : "尚未收到可用穿戴样本"}</dd></div><div><dt>计算日期与时区</dt><dd>{energy.localDay} · {energy.timezone}</dd></div><div><dt>最近计算时间</dt><dd>{localTime(energy.computedAt, energy.timezone)}</dd></div><div><dt>上次同步</dt><dd>{diagnostics.lastSyncedAt ? `${localDate(diagnostics.lastSyncedAt, energy.timezone)} ${localTime(diagnostics.lastSyncedAt, energy.timezone)}` : "尚未同步"}</dd></div><div><dt>已记录天数</dt><dd>{diagnostics.baselineReadyDays} / 14 天</dd></div><div><dt>HRV 基线</dt><dd>{diagnostics.hrvBaselineMs === undefined ? "尚未建立" : `${diagnostics.hrvBaselineMs} ms`}</dd></div><div><dt>静息心率基线</dt><dd>{diagnostics.rhrBaselineBpm === undefined ? "尚未建立" : `${diagnostics.rhrBaselineBpm} bpm`}</dd></div>{diagnostics.modelConfidence !== undefined && <div><dt>模型置信度</dt><dd>{Math.round(diagnostics.modelConfidence * 100)}%</dd></div>}{diagnostics.circadianRegularityScore !== undefined && <div><dt>作息规律度</dt><dd>{Math.round(diagnostics.circadianRegularityScore)} / 100</dd></div>}</dl><Notice>请在 Android 应用同步穿戴数据。作息估算和测试记录不代表实时测量。</Notice></Drawer>;
}
