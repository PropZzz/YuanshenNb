import { DateTimeField } from "@/components/ui/date-time-field";
import { Select } from "@/components/ui/select";
import { useState, type FormEvent } from "react";
import * as m from "motion/react-m";
import { Link, useSearchParams } from "react-router-dom";
import { ArrowRight, CalendarPlus, Check, Flag, Layers, Plus, Sparkles, Target } from "@/components/ui/reference-icons";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { InlineError } from "@/components/ui/states";
import { localDate, shiftDay } from "@/lib/datetime";
import { useReviewSummary } from "@/features/review/queries";
import { formatFocusMinutes } from "@/features/review/focus-trend";
import { useAuthStore } from "@/stores/auth-store";
import { CapabilityNote, EmptyBlock, LegacyHeader, Metric, SectionHeading } from "./legacy-shared";
import { usePlanningWorkspace } from "@/features/planning/workspace";
import { usePlanningIdentity, type Priority, type Goal, type CreateGoal } from "@/features/planning/queries";
import { priorityLabels } from "@/features/planning/labels";
import { GoalDecomposeDrawer } from "@/features/planning/goal-decompose-drawer";
import { LegacyPlanningImport } from "@/features/planning/legacy-import";
function CloudBadge() { const guest = useAuthStore(state => state.status === "guest"); return guest ? <span className="legacy-badge">游客示例 · 只读</span> : null; }
import { createLocalId } from "./local-id";

export function GoalsPage() {
  const identity = usePlanningIdentity();
  return <GoalsWorkspace key={`${identity.ownerId}:${identity.epoch}`} />;
}
function GoalsWorkspace() {
  const workspace = usePlanningWorkspace(), { data } = workspace;
  const [params, setParams] = useSearchParams(), [view, setView] = useState("compact"), [notice, setNotice] = useState("");
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai"), today = localDate(new Date(), timezone);
  const summary = useReviewSummary(shiftDay(today, -61), today), goalMinutes = summary.data?.focus.minutesByGoalId;
  const invested = goalMinutes ? Object.values(goalMinutes).reduce((sum, minutes) => sum + minutes, 0) : null;
  const goalId = params.get("goal"), selected = data.goals.find(goal => goal.id === goalId), panel = params.get("panel");
  const decomposeParam = params.get("decompose");
  const decomposeGoal = decomposeParam ? data.goals.find(goal => goal.id === decomposeParam) : panel === "decompose" ? data.goals[0] : undefined;
  const decomposeOpen = Boolean(decomposeParam) || (panel === "decompose" && Boolean(decomposeGoal));
  const goalsReady = !!workspace.goals.data;
  const goalsStatus = workspace.goals.isError ? "目标读取失败" : "正在读取目标…";
  const active = data.goals.filter(goal => !goal.steps.length || goal.steps.some(step => !step.completed));
  const completed = data.goals.flatMap(goal => goal.steps).filter(step => step.completed).length;
  const due = active.filter(goal => goal.deadline && goal.deadline <= today);
  function toggleStep(goal: Goal, stepId: string) { setNotice(""); void workspace.mutation.mutateAsync({ kind: "updateGoal", id: goal.id, body: { steps: goal.steps.map(step => step.id === stepId ? { ...step, completed: !step.completed } : step) } }).catch(() => {}); }
  return <div className="legacy-page legacy-goals"><LegacyHeader eyebrow="Planning • Goals" title="目标" actions={<Button variant="secondary" onClick={() => setParams({ panel: "new" })}><Plus size={16} />新建目标</Button>}><CloudBadge /></LegacyHeader>
    <div className="legacy-metrics-grid"><Metric label="进行中目标" value={goalsReady ? active.length : "—"} unit="个目标" icon={Flag} /><Metric label="已完成步骤" value={goalsReady ? completed : "—"} unit="项" icon={Check} /><Metric label="已到截止日" value={goalsReady ? due.length : "—"} unit="个待处理" detail={!goalsReady ? goalsStatus : due.length ? "已到截止日期，请检查进度" : "当前没有已到期的活跃目标"} icon={Target} /><Metric label="实际专注" value={invested === null ? "—" : formatFocusMinutes(invested)} unit="分钟" detail={summary.isError ? "读取失败，请重试" : "近 62 天 · 已关联目标"} icon={Layers} /></div>
    <div className="goal-tools"><details className="goals-statistics-details"><summary>统计说明</summary><p>步骤确定后，前往日历选择时间。实际专注统计近 62 天已关联这些目标的记录。已到截止日的目标仍可继续编辑和安排。{due.length > 0 && ` 当前有 ${due.length} 个目标需要检查进度。`}</p></details><Link to="/calendar"><CalendarPlus size={16}/>打开智能日历</Link></div>
    <section><SectionHeading title="我的目标" detail={goalsReady ? `${data.goals.length} 个目标` : goalsStatus}><div className="legacy-segmented" role="group" aria-label="目标显示方式"><button type="button" aria-pressed={view === "detail"} onClick={() => setView("detail")}>详细</button><button type="button" aria-pressed={view === "compact"} onClick={() => setView("compact")}>紧凑</button></div></SectionHeading>
      <LegacyPlanningImport domain="goals" /><InlineError error={workspace.error ?? summary.error} />{summary.isError && <Button variant="outline" onClick={() => void summary.refetch()}>重试读取实际专注</Button>}{workspace.goals.isPending && <p role="status">正在加载目标…</p>}{workspace.goals.isError && <Button variant="outline" onClick={() => void workspace.goals.refetch()}>重试加载目标</Button>}{notice && <p role="status" className="notice">{notice}</p>}
      {data.goals.length ? <m.div layout className={view === "compact" ? "legacy-goal-pool is-compact" : "legacy-goal-pool"}>{data.goals.map(goal => { const count = goal.steps.filter(step => step.completed).length, percentage = goal.steps.length ? Math.round(count / goal.steps.length * 100) : 0;
        const detailed = view === "detail";
        const deadline = goal.deadline ? "截止：" + goal.deadline : detailed ? "未设置截止日期" : "";
        const minutes = goalMinutes?.[goal.id] ?? 0;
        const focusText = !goalMinutes ? (summary.isError ? "暂时无法读取" : "正在读取…") : formatFocusMinutes(minutes) + " 分钟";
        const focusInfo = detailed || minutes > 0 ? <small>{detailed ? "近 62 天实际专注：" : "专注 "}{focusText}</small> : null;
        if (!goal.steps.length) return <m.article layout className="legacy-card legacy-goal-card goal-without-steps" key={goal.id}><div className="legacy-goal-topline"><span className={`goal-priority-dot priority-${goal.priority.toLowerCase()}`}>{priorityLabels[goal.priority]}</span>{deadline && <span>{deadline}</span>}</div><div className="legacy-goal-title"><h3>{goal.title}</h3></div>{goal.description && <p>{goal.description}</p>}{focusInfo}<div className="goal-empty-steps-cell"><span className="legacy-badge">待添加步骤</span></div><div className="goal-card-actions"><Button variant="outline" size="sm" onClick={() => setParams({ decompose: goal.id })}><Sparkles size={14} />智能拆解</Button><Button variant="ghost" size="sm" className="goal-detail-link" onClick={() => setParams({ goal: goal.id })}>添加步骤<ArrowRight size={14} /></Button></div></m.article>; const next = goal.steps.find(step => !step.completed); return <m.article layout className="legacy-card legacy-goal-card" key={goal.id}><div className="legacy-goal-topline"><span className={`goal-priority-dot priority-${goal.priority.toLowerCase()}`}>{priorityLabels[goal.priority]}</span>{deadline && <span>{deadline}</span>}</div><div className="legacy-goal-title"><h3>{goal.title}</h3></div>{goal.description && <p>{goal.description}</p>}{focusInfo}<div className="legacy-goal-progress"><strong>{percentage}%</strong><progress aria-label={`${goal.title}完成进度`} value={count} max={Math.max(1, goal.steps.length)} /><small>{count} / {goal.steps.length} 步骤已完成</small></div><div className="goal-card-actions"><Button variant="outline" size="sm" onClick={() => setParams({ decompose: goal.id })}><Sparkles size={14} />智能拆解</Button><Button variant="ghost" size="sm" className="goal-detail-link" onClick={() => setParams({ goal: goal.id })}>目标详情<ArrowRight size={14} /></Button></div><details className="goal-steps" open={view === "detail" || (data.goals.length === 1 && goal.steps.length <= 2)}>
          <summary>{next ? "下一步 · " + next.title : "全部步骤已完成"}</summary>{goal.steps.length ? <div className="legacy-goal-chain">{goal.steps.map((step, index) => <label className={step.completed ? "completed" : ""} key={step.id}><input type="checkbox" disabled={workspace.mutation.isPending} checked={step.completed} onChange={() => toggleStep(goal, step.id)} /><span className="legacy-chain-node">{step.completed ? <Check size={15} /> : index + 1}</span><span><strong>{step.title}</strong></span></label>)}</div> : <div className="legacy-group-empty">还没有步骤，打开详情即可添加。</div>}<div className="legacy-goal-footer"><Button variant="ghost" size="sm" onClick={() => setParams({ goal: goal.id })}>编辑步骤<ArrowRight size={14} /></Button></div></details></m.article>; })}</m.div> : workspace.goals.isSuccess ? <section className="legacy-card"><EmptyBlock title="还没有目标" description="写下想完成的事，从第一步开始。"><Button variant="outline" onClick={() => setParams({ panel: "new" })}><Plus size={15} />创建第一个目标</Button></EmptyBlock></section> : null}
    </section>
    <Drawer fitContent title={selected ? "目标详情" : "新建目标"} description="保存后可在其他设备继续查看。" open={panel === "new" || Boolean(goalId)} onOpenChange={open => !open && setParams({})}>{goalId && !selected ? workspace.goals.isPending ? <p role="status">正在加载目标…</p> : workspace.goals.isError ? <InlineError error={workspace.goals.error} /> : <EmptyBlock title="未找到这个目标" description="目标可能已删除，或属于另一个账户。" /> : <GoalEditor timezone={timezone} key={selected?.id ?? "new"} goal={selected} workspace={workspace} onDecompose={selected ? () => setParams({ decompose: selected.id }) : undefined} onSaved={deleted => { setParams({}); setNotice(deleted ? "目标已删除" : "目标已保存"); }} />}</Drawer>
    <GoalDecomposeDrawer goal={decomposeGoal} open={decomposeOpen} onClose={() => setParams({})} />
  </div>;
}

function GoalEditor({ timezone, goal, workspace, onDecompose, onSaved }: { timezone: string; goal?: Goal; workspace: ReturnType<typeof usePlanningWorkspace>; onDecompose?: () => void; onSaved: (deleted?: boolean) => void }) {
  const [title, setTitle] = useState(goal?.title ?? ""), [description, setDescription] = useState(goal?.description ?? ""), [deadline, setDeadline] = useState(goal?.deadline ?? ""), [priority, setPriority] = useState<Priority>(goal?.priority ?? "P1"), [steps, setSteps] = useState(goal?.steps.map(step => step.title).join("\n") ?? ""), [error, setError] = useState<Error | null>(null), [confirmDelete, setConfirmDelete] = useState(false);
  async function submit(event: FormEvent) {
    event.preventDefault(); if (workspace.mutation.isPending) return; setError(null);
    if (!title.trim()) { setError(new Error("请填写目标名称")); return; }
    const retained = new Set<string>();
    const next: CreateGoal = { title: title.trim(), description: description.trim(), priority, ...(deadline ? { deadline } : {}), steps: steps.split(/\r?\n/).map(line => line.trim()).filter(Boolean).map(line => { const existing = goal?.steps.find(step => step.title === line && !retained.has(step.id)); if (existing) retained.add(existing.id); return existing ?? { id: createLocalId(), title: line, completed: false }; }) };
    try { await workspace.mutation.mutateAsync(goal ? { kind: "updateGoal", id: goal.id, body: { ...next, deadline: deadline || null } } : { kind: "createGoal", body: next }); onSaved(); }
    catch (cause) { setError(cause as Error); }
  }
  async function remove() { if (!goal || workspace.mutation.isPending) return; setError(null); try { await workspace.mutation.mutateAsync({ kind: "deleteGoal", id: goal.id }); onSaved(true); } catch (cause) { setError(cause as Error); } }
  return <form onSubmit={submit} className="legacy-form"><label>目标名称<input value={title} onChange={event => setTitle(event.target.value)} maxLength={240} required placeholder="填写你想完成的事" /></label><label>目标说明（选填）<textarea value={description} onChange={event => setDescription(event.target.value)} rows={3} /></label><div className="legacy-form-grid"><DateTimeField type="date" label="截止日期" timezone={timezone} value={deadline} onChange={setDeadline} /><label>优先级<Select variant="soft" value={priority} onValueChange={value => setPriority(value as Priority)} options={(["P0", "P1", "P2", "P3"] as Priority[]).map(value => ({ value, label: priorityLabels[value] }))} /></label></div><label>执行步骤（每行一项）<textarea value={steps} onChange={event => setSteps(event.target.value)} rows={3} placeholder="逐行填写你确认的可执行步骤" /></label>{goal && <CapabilityNote>修改步骤文字会将该步骤恢复为未完成。现有未修改步骤的完成状态会保留。</CapabilityNote>}<InlineError error={error ?? workspace.error} /><div className="legacy-actions"><Button type="submit" disabled={workspace.mutation.isPending}>保存目标</Button>{goal && onDecompose && <Button variant="outline" onClick={onDecompose}><Sparkles size={14} />智能拆解</Button>}{goal && <Button variant="danger" onClick={() => setConfirmDelete(true)}>删除目标</Button>}</div>{confirmDelete && <div className="legacy-delete-confirm"><p>删除「{goal?.title}」及其步骤？删除后无法恢复。</p><Button variant="danger" disabled={workspace.mutation.isPending} onClick={() => void remove()}>确认删除目标</Button><Button variant="ghost" onClick={() => setConfirmDelete(false)}>取消</Button></div>}</form>;
}
