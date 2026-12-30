import { ApiError } from "@/api/errors";
import { Select } from "@/components/ui/select";
import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import { AnimatePresence } from "motion/react";
import * as m from "motion/react-m";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router-dom";
import { Archive, CalendarPlus, Check, CheckCircle2, ChevronRight, Clock3, Grid2X2, Layers, List, ListTree, Plus, Search, Trash2, Zap } from "@/components/ui/reference-icons";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { InlineError } from "@/components/ui/states";
import { localDate } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { CapabilityNote, EmptyBlock, SectionHeading } from "./legacy-shared";
import { usePlanningWorkspace, microtaskInput } from "@/features/planning/workspace";
import { usePlanningIdentity, type Priority, type Microtask } from "@/features/planning/queries";
import { priorityLabels } from "@/features/planning/labels";
import { LegacyPlanningImport } from "@/features/planning/legacy-import";
import { createLocalId } from "./local-id";

const priorities: Priority[] = ["P0", "P1", "P2", "P3"];
const loadLabels = { low: "轻松", medium: "适中", high: "高负荷" };
type Workspace = ReturnType<typeof usePlanningWorkspace>;
function CloudBadge() { const guest = useAuthStore(state => state.status === "guest"); return guest ? <span className="legacy-badge">游客示例 · 只读</span> : null; }

export function MicrotasksPage() {
  const identity = usePlanningIdentity();
  return <MicrotasksWorkspace key={`${identity.ownerId}:${identity.epoch}`} />;
}
function MicrotasksWorkspace() {
  const entryFormId = useId();
  const workspace = usePlanningWorkspace(), { data } = workspace;
  const [params, setParams] = useSearchParams(), location = useLocation(), navigate = useNavigate();
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai");
  const [batchMode, setBatchMode] = useState(false);
  const [filtersOpen, setFiltersOpen] = useState(false);
  const [capture, setCapture] = useState(""), [search, setSearch] = useState(""), [priority, setPriority] = useState("all"), [duration, setDuration] = useState("all"), [view, setView] = useState("list"), [selected, setSelected] = useState<string[]>([]), [confirmBatchDelete, setConfirmBatchDelete] = useState(false);
  const [notice, setNotice] = useState(""), [operationError, setOperationError] = useState<Error | null>(null);
  const tasks = data.tasks.filter(task => !task.archived), pending = tasks.filter(task => !task.completed);
  const compact = pending.length <= 3 && view === "list" && priority === "all" && duration === "all" && !search.trim();
  useEffect(() => { const items = workspace.tasks.data?.items; if (items) setSelected(current => current.filter(id => items.some(task => task.id === id && !task.completed && !task.archived))); }, [workspace.tasks.data]);
  const entryOpen = params.get("panel") === "entry" || /\/microtask-entry(?:-breakdown)?$/.test(location.pathname);
  const captureOpen = params.get("panel") === "capture";
  const taskId = params.get("task") ?? (location.pathname.endsWith("/microtask-detail") ? params.get("id") : null);
  const creating = params.get("panel") === "new" || (location.pathname.endsWith("/microtask-detail") && !taskId);
  const focused = data.tasks.find(task => task.id === taskId);
  function close() { if (/\/microtask-(?:entry(?:-breakdown)?|detail)$/.test(location.pathname)) navigate("/microtasks", { replace: true }); else { const next = new URLSearchParams(params); next.delete("panel"); next.delete("task"); next.delete("id"); setParams(next); } }
  function open(panel: string) { setParams({ panel }); }
  async function perform(action: Parameters<typeof workspace.mutation.mutateAsync>[0], message: string, clearSelection = false) {
    setOperationError(null); setNotice("");
    try { await workspace.mutation.mutateAsync(action); if (clearSelection) { setSelected([]); setConfirmBatchDelete(false); setBatchMode(false); } setNotice(message); }
    catch (cause) { setOperationError(cause as Error); }
  }
  function toggle(task: Microtask) { void perform({ kind: "updateTask", id: task.id, body: { expectedUpdatedAt: task.updatedAt, completed: !task.completed, ...(task.completed && task.archived ? { archived: false } : {}) } }, task.completed ? "已恢复为待处理" : "微任务已完成"); }
  function batchComplete() { void perform(selection.map(({id, updatedAt}) => ({ kind: "updateTask" as const, id, body: { completed: true, expectedUpdatedAt: updatedAt } })), "所选微任务已完成", true); }
  function batchDelete() { void perform(selection.map(({id}) => ({ kind: "deleteTask" as const, id })), "已删除所选微任务", true); }
  function batchSchedule() {
    const picked = selection;
    if (!picked.length) return;
    const totalMinutes = Math.min(480, Math.max(15, picked.reduce((sum, task) => sum + task.durationMinutes, 0)));
    const title = picked.length === 1 ? picked[0].title : `微任务冲刺：${picked[0].title} 等 ${picked.length} 项`;
    const notes = picked.map((task, index) => `${index + 1}. ${task.title} (${task.durationMinutes}m)`).join("\n");
    const query = new URLSearchParams({ new: "1", title, duration: String(totalMinutes), notes });
    navigate(`/calendar?${query.toString()}`);
  }
  const searchInput = useRef<HTMLInputElement>(null);
  const term = search.trim().toLocaleLowerCase();
  const filtering = !!term || priority !== "all" || duration !== "all";
  const matching = data.tasks.filter(task => {
    const minutes = task.durationMinutes;
    if (duration === "5" && minutes > 5) return false;
    if (duration === "15" && (minutes <= 5 || minutes > 15)) return false;
    if (duration === "30" && minutes <= 15) return false;
    const tags = task.tags.map(tag => "#" + tag.toLocaleLowerCase());
    if (term.startsWith("#")) return tags.some(tag => tag.includes(term));
    return task.title.toLocaleLowerCase().includes(term) || tags.some(tag => tag.includes(term));
  });
  const results = matching.filter(task => priority === "all" || task.priority === priority);
  const visible = results.filter(task => !task.archived && !task.completed);
  const completed = results.filter(task => !task.archived && task.completed);
  const archived = results.filter(task => task.archived);

  const selection = pending.filter(task => selected.includes(task.id));
  const hiddenCount = selection.filter(task => !visible.includes(task)).length;
  const groups = view === "matrix" ? priorities.map(value => ({ title: priorityLabels[value], tasks: visible.filter(task => task.priority === value) })) : [
    { title: "优先处理", tasks: visible.filter(task => task.priority === "P0") },
    { title: "5 分钟内可完成", tasks: visible.filter(task => task.priority !== "P0" && task.durationMinutes <= 5) },
    { title: "待处理", tasks: visible.filter(task => task.priority !== "P0" && task.priority !== "P3" && task.durationMinutes > 5) },
    { title: "稍后处理", tasks: visible.filter(task => task.priority === "P3" && task.durationMinutes > 5) },
  ];
  return <div className="legacy-page legacy-microtasks">
    <section className="legacy-card legacy-micro-hero"><div className="legacy-micro-intro"><div><div className="task-heading"><h1>微任务</h1><CloudBadge />
        <Button variant="outline" size="sm" aria-pressed={batchMode} disabled={workspace.mutation.isPending || (!batchMode && !pending.length)} onClick={() => {
          setBatchMode(!batchMode); setSelected([]); setConfirmBatchDelete(false);
        }}>{batchMode ? "退出批量" : "批量选择"}</Button></div></div><div className="legacy-micro-metrics"><div><span>待处理</span><strong>{pending.length}<small> 项 · {pending.reduce((total, task) => total + task.durationMinutes, 0)}m</small></strong></div><div><span>今日已完成</span><strong className="legacy-positive">{tasks.filter(task => task.completedAt && localDate(task.completedAt, timezone) === localDate(new Date(), timezone)).length}<small> 项</small></strong></div><div><span>累计归档</span><strong>{data.tasks.filter(task => task.archived).length}<small> 项</small></strong></div></div></div>
      <form className="legacy-capture" onSubmit={event => { event.preventDefault(); open("entry"); }}><label className="sr-only" htmlFor="legacy-capture">快速记录</label><div><span><Zap size={18} /><input id="legacy-capture" value={capture} onChange={event => setCapture(event.target.value)} placeholder="记下需要处理的事情…" /><kbd>Enter ↵</kbd></span><Button type="submit" disabled={workspace.mutation.isPending}><ListTree size={16} />整理为步骤</Button><Button variant="outline" onClick={() => open("new")}><Plus size={16} />新建微任务</Button></div></form>
    </section>
    <div className="legacy-micro-toolbar legacy-card" data-compact={compact && !filtersOpen}>
      {compact && <button type="button" className="button button-outline" aria-expanded={filtersOpen} onClick={() => setFiltersOpen(v => !v)}>{filtersOpen ? "收起筛选" : "筛选与视图"}</button>}
      {(!compact || filtersOpen) && <><div className="legacy-segmented" aria-label="微任务视图"><button type="button" aria-pressed={view === "list"} onClick={() => setView("list")}><List size={15} />清单</button><button type="button" aria-pressed={view === "matrix"} onClick={() => setView("matrix")}><Grid2X2 size={15} />按优先级</button></div><div className="legacy-filter-pills" aria-label="优先级筛选">{["all", ...priorities].map(value => <button type="button" key={value} aria-pressed={priority === value} onClick={() => setPriority(value)}>{value === "all" ? "全部" : priorityLabels[value as Priority]} ({matching.filter(task => value === "all" || task.priority === value).length})</button>)}</div><Select variant="compact" aria-label="时长筛选" value={String(duration)} onValueChange={value => setDuration(value)} options={[{ value: "all", label: "全部时长" }, { value: "5", label: "5 分钟以内" }, { value: "15", label: "6–15 分钟" }, { value: "30", label: "15 分钟以上" }]} /></>}
      <label className="legacy-search"><Search size={15} /><input ref={searchInput} aria-label="搜索微任务" placeholder="搜索任务或 #标签…" value={search} onChange={event => setSearch(event.target.value)} /></label></div>
    <LegacyPlanningImport domain="tasks" /><InlineError error={operationError ?? workspace.error} />{workspace.tasks.isPending && <p role="status">正在加载微任务…</p>}{workspace.tasks.isError && <Button variant="outline" onClick={() => void workspace.tasks.refetch()}>重试加载微任务</Button>}{notice && <p className="notice" role="status">{notice}</p>}
    {selection.length > 0 && <div className="legacy-batch">
      <span role="status">已选 {selection.length} 项{hiddenCount > 0 && "，其中 " + hiddenCount + " 项已被筛选隐藏"}</span>
      {confirmBatchDelete && <div className="batch-removal"><strong>将删除以下任务，删除后无法恢复</strong><ul>{selection.map(task => <li key={task.id}>{task.title}</li>)}</ul></div>}
      {!confirmBatchDelete && <><span>预计耗时 {selection.reduce((sum, task) => sum + task.durationMinutes, 0)} 分钟</span><Button variant="secondary" size="sm" onClick={batchSchedule}><CalendarPlus size={14} />排入日历</Button><Button variant="outline" size="sm" disabled={workspace.mutation.isPending} onClick={batchComplete}><CheckCircle2 size={14} />批量完成</Button></>}{confirmBatchDelete ? <><Button variant="danger" size="sm" disabled={workspace.mutation.isPending} onClick={batchDelete}>确认删除</Button><Button variant="ghost" size="sm" onClick={() => setConfirmBatchDelete(false)}>保留</Button></> : <Button variant="ghost" size="sm" onClick={() => setConfirmBatchDelete(true)}><Trash2 size={14} />批量删除</Button>}<Button variant="ghost" size="sm" onClick={() => { setSelected([]); setConfirmBatchDelete(false); setBatchMode(false); }}>取消选择</Button></div>}
    <div className="legacy-micro-grid" data-few={view === "list" && visible.length <= 3}><div className={view === "matrix" ? "legacy-micro-groups legacy-quadrants" : "legacy-micro-groups"}>
      {workspace.tasks.isSuccess && !data.tasks.length && <EmptyBlock title="还没有微任务" description="记下一件小事，之后再安排时间。"><Button variant="outline" onClick={() => open("entry")}>录入第一个微任务</Button></EmptyBlock>}
      {workspace.tasks.isSuccess && data.tasks.length > 0 && (filtering ? results.length === 0 : !visible.length && completed.length > 0) && <div className="legacy-group-empty" role="status">
        {filtering ? <>
          <p>没有符合筛选条件的任务，请调整筛选或搜索。</p>
          <Button variant="outline" onClick={() => { setPriority("all"); setDuration("all"); setSearch(""); searchInput.current?.focus(); }}>清除全部筛选</Button>
        </> : <p>待办已清空。可在下方查看已完成的任务。</p>}
      </div>}
      {workspace.tasks.data && visible.length > 0 && groups.filter(group => view === "matrix" || group.tasks.length > 0).map((group, groupIndex) => <section key={group.title} className={`legacy-task-group legacy-task-group-${groupIndex}`}><SectionHeading title={group.title} detail={`${group.tasks.length} 项`} />{group.tasks.length ? <div className="legacy-task-list"><AnimatePresence mode="popLayout" initial={false}>{group.tasks.map(task => <m.article layout initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -8, transition: { duration: 0.15, ease: "easeOut" } }} transition={{ type: "spring", bounce: 0, visualDuration: 0.26 }} key={task.id} className={`legacy-task-row priority-${task.priority.toLowerCase()}`}>{batchMode && <input disabled={workspace.mutation.isPending} aria-label={`选择微任务：${task.title}`} type="checkbox" checked={selected.includes(task.id)} onChange={event => { const checked = event.currentTarget.checked; setConfirmBatchDelete(false); setSelected(current => checked ? [...current, task.id] : current.filter(id => id !== task.id)); }} />}<button type="button" className="legacy-task-main" aria-label={`查看微任务：${task.title}`} onClick={() => setParams({ task: task.id })}><strong>{task.title}</strong><span><b>{priorityLabels[task.priority]}</b>{task.tags.map(tag => <span key={tag}>#{tag}</span>)}<Clock3 size={12} />{task.durationMinutes}m <span>· {loadLabels[task.cognitiveLoad]}</span></span></button>{!batchMode && <button type="button" className="legacy-task-complete" aria-label={`完成微任务：${task.title}`} disabled={workspace.mutation.isPending} onClick={() => toggle(task)}><Check size={15} /><span>完成</span></button>}<ChevronRight size={15} className="legacy-muted" /></m.article>)}</AnimatePresence></div> : <div className="legacy-group-empty">此分组暂无待处理任务</div>}</section>)}
      {completed.length > 0 && <section className="legacy-card"><SectionHeading title="已完成" detail={`${completed.length} 项`} />{completed.map(task => <div className="legacy-completed-row" key={task.id}><CheckCircle2 size={16} /><button type="button" aria-label={`查看微任务：${task.title}`} onClick={() => setParams({ task: task.id })}>{task.title}</button><Button variant="ghost" size="sm" disabled={workspace.mutation.isPending} onClick={() => void perform({ kind: "updateTask", id: task.id, body: { archived: true, expectedUpdatedAt: task.updatedAt } }, "微任务已归档")}><Archive size={13} />归档</Button></div>)}</section>}
      {archived.length > 0 && <section className="legacy-card"><SectionHeading title="已归档" detail={`${archived.length} 项`} />{archived.map(task => <div className="legacy-completed-row" key={task.id}><Archive size={16} /><button type="button" aria-label={`查看微任务：${task.title}`} onClick={() => setParams({ task: task.id })}>{task.title}</button><Button variant="ghost" size="sm" disabled={workspace.mutation.isPending} aria-label={`取消归档：${task.title}`} onClick={() => void perform({ kind: "updateTask", id: task.id, body: { archived: false, expectedUpdatedAt: task.updatedAt } }, "已取消归档")}>取消归档</Button></div>)}</section>}
    </div><aside className="legacy-stack"><section className="legacy-card legacy-sprint"><h2>留 15 分钟，清理小事</h2><p>把几件短任务放在一起做。</p><div className="legacy-sprint-clock">15:00<span>建议专注时长</span><div aria-hidden="true" className="sprint-scale">{[0,5,10,15].map(n => <b key={n}>{n}</b>)}</div></div><Link className="button button-secondary" to="/focus">前往专注</Link><small>进入后选择时长并开始。</small></section><section className="legacy-card"><SectionHeading icon={CheckCircle2} title="完成情况" /><div className="legacy-two-stat"><div><span>已完成</span><strong>{data.tasks.filter(task => task.completed).length}<small> 项</small></strong></div><div><span>待处理</span><strong>{pending.length}<small> 项</small></strong></div></div><Link className="legacy-text-link" to="/review">查看复盘 <ChevronRight size={14} /></Link></section></aside></div>
    <Drawer open={entryOpen} onOpenChange={open => !open && close()} title="微任务整理为步骤" className="task-entry-dialog"
      footer={<Button type="submit" form={entryFormId} disabled={workspace.mutation.isPending}><CheckCircle2 size={16} />保存微任务</Button>}>
      <MicrotaskEntry formId={entryFormId} key={entryOpen ? "open" : "closed"} initial={capture || data.drafts.microtask || ""} workspace={workspace} onSaved={() => { setCapture(""); setNotice("拆解步骤已保存"); close(); }} /></Drawer>
    <Drawer open={captureOpen} onOpenChange={open => !open && close()} title="快速捕捉多行清单" description="每行一项，确认时长后保存。"><QuickCapture key={captureOpen ? "capture-open" : "capture-closed"} workspace={workspace} onSaved={() => { setNotice("快速捕捉清单已保存"); close(); }} /></Drawer>
    <Drawer open={creating || Boolean(taskId)} onOpenChange={open => !open && close()} title={creating ? "新建微任务" : "微任务详情"} >{creating ? <TaskEditor key="new" workspace={workspace} onSaved={() => { setNotice("微任务已保存"); close(); }} /> : focused ? <TaskDetail key={focused.id} task={focused} workspace={workspace} onComplete={() => toggle(focused)} onDeleted={close} /> : workspace.tasks.isPending ? <p role="status">正在加载微任务…</p> : workspace.tasks.isError ? <InlineError error={workspace.tasks.error} /> : <EmptyBlock title="未找到这项微任务" description="它可能已删除，或属于另一个账户。" />}</Drawer>
  </div>;
}

function TaskEditor({ task, workspace, onSaved, onCancel }: { task?: Microtask; workspace: Workspace; onSaved: () => void; onCancel?: () => void }) {
  const [base, setBase] = useState(task);
  const [merged, setMerged] = useState(false);
  const [goalId, setGoalId] = useState(task?.goalId ?? "");
  const [title, setTitle] = useState(task?.title ?? ""), [description, setDescription] = useState(task?.description ?? ""), [duration, setDuration] = useState(String(task?.durationMinutes ?? 15)), [priority, setPriority] = useState<Priority>(task?.priority ?? "P1"), [load, setLoad] = useState<Microtask["cognitiveLoad"]>(task?.cognitiveLoad ?? "medium"), [tags, setTags] = useState(task?.tags.join(", ") ?? ""), [error, setError] = useState<Error | null>(null);
  const changed = task && base && task.updatedAt !== base.updatedAt;
  const conflict = changed || (error instanceof ApiError && error.status === 409);
  const cloudChanges = task && base ? [
    task.title !== base.title && "标题 · " + task.title,
    task.description !== base.description && "备注 · " + (task.description || "已清空"),
    task.durationMinutes !== base.durationMinutes && "预估时长 · " + task.durationMinutes + " 分钟",
    task.priority !== base.priority && "优先级 · " + priorityLabels[task.priority],
    task.cognitiveLoad !== base.cognitiveLoad && "脑力负荷 · " + loadLabels[task.cognitiveLoad],
    task.tags.join(", ") !== base.tags.join(", ") && "标签 · " + (task.tags.join(", ") || "已清空"),
    task.goalId !== base.goalId && "关联目标 · " + (task.goalId ? workspace.data.goals.find(g => g.id === task.goalId)?.title ?? "已变更" : "无"),
    task.completed !== base.completed && (task.completed ? "已完成" : "待处理"),
    task.archived !== base.archived && (task.archived ? "已归档" : "已取消归档"),
  ].filter(Boolean) : [];
  function mergeLatest() {
    if (!task || !base || !changed) return;
    if (title === base.title) setTitle(task.title);
    if (description === base.description) setDescription(task.description);
    if (Number(duration) === base.durationMinutes) setDuration(String(task.durationMinutes));
    if (priority === base.priority) setPriority(task.priority);
    if (load === base.cognitiveLoad) setLoad(task.cognitiveLoad);
    if (tags === base.tags.join(", ")) setTags(task.tags.join(", "));
    if (goalId === (base.goalId ?? "")) setGoalId(task.goalId ?? "");
    setBase(task);
    setMerged(true);
    setError(null);
    workspace.mutation.reset();
  }
  async function submit(event: FormEvent) {
    event.preventDefault(); if (workspace.mutation.isPending || conflict) return; setError(null);
    try {
      const next = microtaskInput({ title, description: description.trim(), durationMinutes: Number(duration), priority, cognitiveLoad: load, tags: tags.split(/[,，]/).map(tag => tag.trim().replace(/^#/, "")).filter(Boolean) });
      if (task) { const { completed: _completed, archived: _archived, ...body } = next; await workspace.mutation.mutateAsync({ kind: "updateTask", id: task.id, body: { ...body, goalId: goalId || null, expectedUpdatedAt: base?.updatedAt } }); }
      else await workspace.mutation.mutateAsync({ kind: "createTask", body: { ...next, ...(goalId ? { goalId } : {}) } });
      onSaved();
    } catch (cause) { setError(cause as Error); }
  }
  return <form onSubmit={submit} className="legacy-form"><label>任务标题<input value={title} onChange={event => setTitle(event.target.value)} required maxLength={240} placeholder="输入任务标题" /></label><label>备注（选填）<textarea value={description} onChange={event => setDescription(event.target.value)} rows={3} placeholder="详细描述任务内容和预期结果" /></label><div className="legacy-form-grid"><label>预估时长（分钟）<input type="number" min="1" max="1440" step="1" value={duration} onChange={event => setDuration(event.target.value)} required /></label><label>脑力负荷<Select variant="soft" value={load} onValueChange={value => setLoad(value as Microtask["cognitiveLoad"])} options={[{ value: "low", label: "轻松" }, { value: "medium", label: "适中" }, { value: "high", label: "高负荷" }]} /></label></div><fieldset className="legacy-priority"><legend>优先级</legend>{priorities.map(value => <label key={value}><input type="radio" name="task-priority" value={value} checked={priority === value} onChange={() => setPriority(value)} />{priorityLabels[value]}</label>)}</fieldset><label>关联目标<Select variant="soft" value={goalId} onValueChange={value => setGoalId(value)} disabled={workspace.goals.isPending || workspace.goals.isError} options={[{ value: "", label: "不关联目标" }, ...(task?.goalId && !workspace.data.goals.some(goal => goal.id === task.goalId) ? [{ value: String(task.goalId), label: "原关联目标（暂无法读取）" }] : []), ...(workspace.data.goals.map(goal => ({ value: String(goal.id), label: String(goal.title) })))]} /></label><label>标签（逗号分隔）<input value={tags} onChange={event => setTags(event.target.value)} placeholder="输入你自己的标签" /></label>
    {conflict ? <div className="goal-version-notice">
      <p role="alert">云端任务已更新，当前输入已保留。</p>
      {changed && !workspace.tasks.isRefetchError ? <>
        {cloudChanges.map(change => <p key={String(change)} style={{overflowWrap:"anywhere"}}>{change}</p>)}
        <p>合并时保留你编辑过的字段，其余采用云端内容。核对后再保存。</p>
        <Button type="button" variant="outline" disabled={workspace.mutation.isPending || workspace.tasks.isFetching} onClick={mergeLatest}>合并并核对</Button>
      </> : <Button type="button" variant="outline" disabled={workspace.tasks.isFetching} onClick={() => void workspace.tasks.refetch()}>重新获取云端任务</Button>}
    </div> : <>
      {merged && <p role="status">已合并，尚未保存。请核对上方内容。</p>}
      <InlineError error={error ?? workspace.error} />
    </>}
    <div className="legacy-actions"><Button type="submit" disabled={workspace.mutation.isPending || conflict}>{task ? merged ? "确认保存修改" : "保存修改" : "保存"}</Button>{onCancel && <Button variant="outline" onClick={onCancel}>取消</Button>}</div></form>;
}

function QuickCapture({ workspace, onSaved }: { workspace: Workspace; onSaved: () => void }) {
  const [raw, setRaw] = useState(workspace.data.drafts.microtask ?? ""), [preview, setPreview] = useState<Array<{ id: string; title: string; duration: string }>>([]), [error, setError] = useState<Error | null>(null), [priority, setPriority] = useState<Priority>("P1"), [notice, setNotice] = useState("");
  function showPreview() { const lines = raw.split(/\r?\n/).map(line => line.trim()).filter(Boolean); if (!lines.length) { setError(new Error("请先填写至少一行任务")); return; } if (lines.length > 100) { setError(new Error("每次最多捕捉 100 项，请拆分清单")); return; } setPreview(lines.map(title => ({ id: createLocalId(), title, duration: "15" }))); setError(null); }
  async function submit(event: FormEvent) { event.preventDefault(); if (workspace.mutation.isPending) return; setError(null); try { if (!preview.length) throw new Error("请先预览清单"); const tasks = preview.map(step => microtaskInput({ title: step.title, durationMinutes: Number(step.duration), priority, cognitiveLoad: "medium" })); await workspace.mutation.mutateAsync({ kind: "batchTasks", items: tasks }); workspace.update(current => ({ ...current, drafts: { ...current.drafts, microtask: "" } })); onSaved(); } catch (cause) { setError(cause as Error); } }
  return <form className="legacy-form" onSubmit={submit}><CloudBadge /><label>多行快速捕捉<textarea rows={8} value={raw} onChange={event => { setRaw(event.target.value); setPreview([]); setNotice(""); }} placeholder="每行填写一项你想处理的任务" /></label><CapabilityNote>每行创建一项任务，默认 15 分钟，请按实际需要修改。</CapabilityNote><div className="legacy-actions"><Button variant="outline" onClick={showPreview}>预览清单</Button><Button variant="ghost" onClick={() => { if (workspace.update(current => ({ ...current, drafts: { ...current.drafts, microtask: raw } }))) setNotice("草稿已保存 · 仅本机"); }}>保存草稿</Button></div>{preview.length > 0 && <><h3>确认清单 · {preview.length} 项</h3><div className="legacy-entry-steps">{preview.map((step, index) => <div key={step.id}><span>{index + 1}</span><input required aria-label={`捕捉项 ${index + 1} 标题`} value={step.title} onChange={event => setPreview(current => current.map(item => item.id === step.id ? { ...item, title: event.target.value } : item))} /><label><input required aria-label={`捕捉项 ${index + 1} 时长（分钟）`} min="1" max="1440" type="number" value={step.duration} onChange={event => setPreview(current => current.map(item => item.id === step.id ? { ...item, duration: event.target.value } : item))} />分钟</label></div>)}</div><label>优先级<Select variant="soft" value={priority} onValueChange={value => setPriority(value as Priority)} options={priorities.map(value => ({ value: String(value), label: priorityLabels[value] }))} /></label><Button type="submit" disabled={workspace.mutation.isPending}>确认保存</Button></>}<InlineError error={error ?? workspace.error} />{notice && <p role="status" className="notice">{notice}</p>}</form>;
}

function TaskDetail({ task, workspace, onComplete, onDeleted }: { task: Microtask; workspace: Workspace; onComplete: () => void; onDeleted: () => void }) {
  const [editing, setEditing] = useState(false), [deleting, setDeleting] = useState(false);
  if (editing) return <TaskEditor task={task} workspace={workspace} onSaved={() => setEditing(false)} onCancel={() => setEditing(false)} />;
  return <div className="legacy-detail"><div className="legacy-detail-title"><h3>{task.title}</h3><span className="legacy-badge">{task.completed ? "已完成" : "待开始"}</span></div><CloudBadge /><p>{task.description || "暂无描述"}</p><div className="legacy-detail-meta"><div><Clock3 size={20} /><span>预估时长<strong>{task.durationMinutes} 分钟</strong></span></div><div><Zap size={20} /><span>脑力负荷<strong>{loadLabels[task.cognitiveLoad]}</strong></span></div><div><Layers size={20} /><span>优先级<strong>{priorityLabels[task.priority]}</strong></span></div><div><Archive size={20} /><span>来源目标<strong>{workspace.data.goals.find(goal => goal.id === task.goalId)?.title ?? "暂无关联"}</strong></span></div></div><div className="legacy-tag-list">{task.tags.map(tag => <span className="legacy-badge" key={tag}>#{tag}</span>)}</div><div className="legacy-actions"><Button disabled={workspace.mutation.isPending} onClick={onComplete}><CheckCircle2 size={16} />{task.completed ? "恢复待处理" : "标记完成"}</Button><Button variant="outline" onClick={() => setEditing(true)}>编辑</Button><Button variant="danger" aria-label="删除微任务" onClick={() => setDeleting(true)}><Trash2 size={16} /></Button></div>{deleting && <div className="legacy-delete-confirm"><p>删除「{task.title}」？删除后无法恢复。</p><Button variant="danger" disabled={workspace.mutation.isPending} onClick={() => { void workspace.mutation.mutateAsync({ kind: "deleteTask", id: task.id }).then(onDeleted).catch(() => {}); }}>确认删除</Button><Button variant="ghost" onClick={() => setDeleting(false)}>取消</Button></div>}
    {workspace.tasks.isRefetchError && !workspace.mutation.isError ? (
      <div>
        <p role="alert">列表刷新失败，当前显示上次确认的任务状态。</p>
        <Button variant="outline" size="sm" disabled={workspace.tasks.isFetching} onClick={() => void workspace.tasks.refetch()}>
          {workspace.tasks.isFetching ? "正在刷新…" : "重试刷新"}
        </Button>
      </div>
    ) : <InlineError error={workspace.mutation.error ?? workspace.error} />}
  </div>;
}

function MicrotaskEntry({ formId, initial, workspace, onSaved }: { formId: string; initial: string; workspace: Workspace; onSaved: () => void }) {
  const [raw, setRaw] = useState(initial), [steps, setSteps] = useState([{ id: createLocalId(), title: "", duration: "15" }]), [priority, setPriority] = useState<Priority>("P1"), [load, setLoad] = useState<Microtask["cognitiveLoad"]>("medium"), [error, setError] = useState<Error | null>(null), [notice, setNotice] = useState("");
  async function submit(event: FormEvent) { event.preventDefault(); if (workspace.mutation.isPending) return; setError(null); try { if (steps.length > 100) throw new Error("每次最多保存 100 项，请拆分清单"); const tasks = steps.map(step => microtaskInput({ title: step.title, durationMinutes: Number(step.duration), description: raw.trim(), priority, cognitiveLoad: load })); await workspace.mutation.mutateAsync({ kind: "batchTasks", items: tasks }); workspace.update(current => ({ ...current, drafts: { ...current.drafts, microtask: "" } })); onSaved(); } catch (cause) { setError(cause as Error); } }
  async function importFile(file?: File) { if (!file) return; if (file.size > 256_000) { setError(new Error("请选择 256 KB 以内的文本清单")); return; } try { const text = await file.text(); const lines = text.split(/\r?\n/).map(line => line.replace(/^\s*(?:[-*]|\d+[.)])\s+/, "").trim()).filter(Boolean); if (!lines.length) throw new Error("文件中没有可录入的清单项"); if (lines.length > 100) throw new Error("每次最多导入 100 项，请拆分清单"); setRaw(text); setSteps(lines.map(title => ({ id: createLocalId(), title, duration: "15" }))); setError(null); setNotice("已读取清单，请逐项确认时长后保存；尚未创建任务。"); } catch (cause) { setError(cause as Error); } }
  return <form id={formId} className="legacy-form legacy-entry" onSubmit={submit}><CloudBadge /><label>原始任务或清单<textarea rows={2} value={raw} onChange={event => setRaw(event.target.value)} placeholder="粘贴你自己的备注（选填）或清单" /></label><div className="legacy-actions"><Button variant="outline" onClick={() => { if (workspace.update(current => ({ ...current, drafts: { ...current.drafts, microtask: raw } }))) setNotice("草稿已保存 · 仅本机"); }}>保存草稿</Button><label className="legacy-file-control">导入多行清单（.txt / Markdown）<input type="file" accept=".txt,.md,text/plain,text/markdown" onChange={event => void importFile(event.target.files?.[0])} /></label></div><div className="legacy-section-heading"><h3>任务步骤</h3><span className="legacy-muted">{steps.length} 项</span></div><div className="legacy-entry-steps">{steps.map((step, index) => <div key={step.id}><span>{index + 1}</span><label className="sr-only" htmlFor={`step-title-${step.id}`}>步骤 {index + 1} 标题</label><input id={`step-title-${step.id}`} required value={step.title} onChange={event => setSteps(current => current.map(item => item.id === step.id ? { ...item, title: event.target.value } : item))} placeholder="填写具体执行动作" /><label><span className="sr-only">步骤 {index + 1} 时长（分钟）</span><input aria-label={`步骤 ${index + 1} 时长（分钟）`} type="number" min="1" max="1440" required value={step.duration} onChange={event => setSteps(current => current.map(item => item.id === step.id ? { ...item, duration: event.target.value } : item))} />分钟</label><Button variant="ghost" size="icon" aria-label={`移除步骤 ${index + 1}`} disabled={steps.length === 1} onClick={() => setSteps(current => current.filter(item => item.id !== step.id))}><Trash2 size={14} /></Button></div>)}</div><Button variant="outline" disabled={steps.length >= 100 || workspace.mutation.isPending} onClick={() => setSteps(current => [...current, { id: createLocalId(), title: "", duration: "15" }])}><Plus size={14} />添加步骤</Button><div className="legacy-form-grid"><label>优先级<Select variant="soft" value={priority} onValueChange={value => setPriority(value as Priority)} options={priorities.map(value => ({ value: String(value), label: priorityLabels[value] }))} /></label><label>脑力负荷<Select variant="soft" value={load} onValueChange={value => setLoad(value as Microtask["cognitiveLoad"])} options={[{ value: "low", label: "轻松" }, { value: "medium", label: "适中" }, { value: "high", label: "高负荷" }]} /></label></div><InlineError error={error ?? workspace.error} />{notice && <p className="notice" role="status">{notice}</p>}</form>;
}
