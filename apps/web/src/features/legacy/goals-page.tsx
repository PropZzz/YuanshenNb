import { Select } from "@/components/ui/select";
import { useState, type FormEvent } from "react";
import * as m from "motion/react-m";
import { Link, useSearchParams } from "react-router-dom";
import { ArrowRight, CalendarPlus, Check, Flag, GitBranch, Layers, Plus, Target } from "@/components/ui/reference-icons";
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
import { LegacyPlanningImport } from "@/features/planning/legacy-import";
function CloudBadge() { const guest = useAuthStore(state => state.status === "guest"); return <span className="legacy-badge">{guest ? "游客示例 · 只读" : "云端账户"}</span>; }
import { createLocalId } from "./local-id";

export function GoalsPage() {
  const identity = usePlanningIdentity();
  return <GoalsWorkspace key={`${identity.ownerId}:${identity.epoch}`} />;
}
function GoalsWorkspace() {
  const workspace = usePlanningWorkspace(), { data } = workspace;
  const [params, setParams] = useSearchParams(), [view, setView] = useState("detail"), [notice, setNotice] = useState("");
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai"), today = localDate(new Date(), timezone);
  const summary = useReviewSummary(shiftDay(today, -61), today), goalMinutes = summary.data?.focus.minutesByGoalId;
  const invested = goalMinutes ? Object.values(goalMinutes).reduce((sum, minutes) => sum + minutes, 0) : null;
  const goalId = params.get("goal"), selected = data.goals.find(goal => goal.id === goalId), panel = params.get("panel");
  const active = data.goals.filter(goal => !goal.steps.length || goal.steps.some(step => !step.completed));
  const completed = data.goals.flatMap(goal => goal.steps).filter(step => step.completed).length;
  const due = active.filter(goal => goal.deadline && goal.deadline <= today);
  function toggleStep(goal: Goal, stepId: string) { setNotice(""); void workspace.mutation.mutateAsync({ kind: "updateGoal", id: goal.id, body: { steps: goal.steps.map(step => step.id === stepId ? { ...step, completed: !step.completed } : step) } }).catch(() => {}); }
  return <div className="legacy-page legacy-goals"><LegacyHeader eyebrow="Planning • Goals" title="目标与执行分解" titleSuffix="Goals & Milestones" subtitle="将长期里程碑拆为清晰可执行的步骤，逐项记录你的真实进展。" actions={<Button variant="secondary" onClick={() => setParams({ panel: "new" })}><Plus size={16} />新建目标</Button>}><CloudBadge /></LegacyHeader>
    <div className="legacy-metrics-grid"><Metric label="进行中目标（WIP）" value={active.length} unit="个目标" detail="来自当前账户的云端记录" icon={Flag} /><Metric label="已交付里程碑" value={completed} unit="项已闭环" detail="根据你勾选的执行步骤统计" icon={Check} /><Metric label="临近截止预警" value={due.length} unit="个待处理" detail={due.length ? "已到截止日期，请检查进度" : "当前没有已到期的活跃目标"} icon={Target} /><Metric label="认知投入" value={invested === null ? "—" : formatFocusMinutes(invested)} unit="分钟" detail={summary.isError ? "读取失败，请重试；不使用计划时长填充" : "近 62 天 · 仅计关联目标的真实专注片段"} icon={Layers} /></div>
    <section className="legacy-goal-recommendation"><div className="legacy-round-icon"><CalendarPlus size={24} /></div><div><h2>为下一个可执行步骤安排专注时段</h2><p>自动拓扑拆解与目标排期未接入，保存目标不会自动创建日程。请先手动确认步骤，再前往智能日历选择真实空档。</p></div><Link className="button button-secondary" to="/calendar">打开智能日历<ArrowRight size={15} /></Link></section>
    <section><SectionHeading title="活跃战略目标池" detail={`${data.goals.length} 个云端目标`}><div className="legacy-segmented"><button type="button" aria-pressed={view === "detail"} onClick={() => setView("detail")}>详细泳道</button><button type="button" aria-pressed={view === "compact"} onClick={() => setView("compact")}>紧凑矩阵</button></div></SectionHeading>
      <LegacyPlanningImport domain="goals" /><InlineError error={workspace.error ?? summary.error} />{summary.isError && <Button variant="outline" onClick={() => void summary.refetch()}>重试读取认知投入</Button>}{workspace.goals.isPending && <p role="status">正在加载云端目标…</p>}{workspace.goals.isError && <Button variant="outline" onClick={() => void workspace.goals.refetch()}>重试加载目标</Button>}{notice && <p role="status" className="notice">{notice}</p>}
      {data.goals.length ? <m.div layout className={view === "compact" ? "legacy-goal-pool is-compact" : "legacy-goal-pool"}>{data.goals.map(goal => { const count = goal.steps.filter(step => step.completed).length, percentage = goal.steps.length ? Math.round(count / goal.steps.length * 100) : 0; return <m.article layout initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ type: "spring", bounce: 0, visualDuration: 0.26 }} className="legacy-card legacy-goal-card" key={goal.id}><div className="legacy-goal-topline"><span className={`legacy-badge priority-${goal.priority.toLowerCase()}`}>{goal.priority} {goal.priority === "P0" ? "核心" : "目标"}</span><span className="legacy-muted">{goal.deadline ? `截止：${goal.deadline}` : "未设置截止日期"}</span><CloudBadge /></div><div className="legacy-goal-title"><h3>{goal.title}</h3><Button variant="ghost" size="sm" onClick={() => setParams({ goal: goal.id })}>目标详情<ArrowRight size={14} /></Button></div>{goal.description && <p>{goal.description}</p>}<p className="legacy-muted">近 62 天实际专注：{goalMinutes ? `${formatFocusMinutes(goalMinutes[goal.id] ?? 0)} 分钟` : summary.isError ? "暂时无法读取" : "正在读取…"}</p><div className="legacy-goal-progress"><span>整体达成度<strong>{percentage}%</strong></span><progress aria-label={`${goal.title}整体达成度`} value={count} max={Math.max(1, goal.steps.length)} /><small>{count} / {goal.steps.length} 里程碑已完成</small></div><div className="legacy-chain-label"><GitBranch size={16} /><h4>可执行微任务链</h4><span>手动拆解</span></div>{goal.steps.length ? <div className="legacy-goal-chain">{goal.steps.map((step, index) => <label className={step.completed ? "completed" : ""} key={step.id}><input type="checkbox" disabled={workspace.mutation.isPending} checked={step.completed} onChange={() => toggleStep(goal, step.id)} /><span className="legacy-chain-node">{step.completed ? <Check size={15} /> : index + 1}</span><span><small>{step.completed ? "已完成" : "待启动"}</small><strong>{step.title}</strong></span></label>)}</div> : <div className="legacy-group-empty">还没有拆解步骤，打开详情添加你自己的执行链。</div>}<div className="legacy-goal-footer"><span>进度仅由你手动更新</span><Button variant="ghost" size="sm" onClick={() => setParams({ goal: goal.id })}>展开全量任务链<ArrowRight size={14} /></Button></div></m.article>; })}</m.div> : workspace.goals.isSuccess ? <section className="legacy-card"><EmptyBlock title="还没有战略目标" description="新建一个你自己的目标，写下里程碑与截止日期，从第一个明确的小步骤开始。"><Button variant="outline" onClick={() => setParams({ panel: "new" })}><Plus size={15} />创建第一个目标</Button></EmptyBlock></section> : null}
    </section>
    <Drawer title={selected ? "目标架构明细" : "新建目标"} description="目标与里程碑同步到当前账户，其他设备登录后可读取。" open={panel === "new" || Boolean(goalId)} onOpenChange={open => !open && setParams({})}>{goalId && !selected ? workspace.goals.isPending ? <p role="status">正在加载云端目标…</p> : workspace.goals.isError ? <InlineError error={workspace.goals.error} /> : <EmptyBlock title="未找到这个目标" description="目标可能已删除，或属于另一个账户。" /> : <GoalEditor key={selected?.id ?? "new"} goal={selected} workspace={workspace} onSaved={deleted => { setParams({}); setNotice(deleted ? "目标已删除 · 云端" : "目标已保存 · 云端"); }} />}</Drawer>
  </div>;
}

function GoalEditor({ goal, workspace, onSaved }: { goal?: Goal; workspace: ReturnType<typeof usePlanningWorkspace>; onSaved: (deleted?: boolean) => void }) {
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
  return <form onSubmit={submit} className="legacy-form"><CloudBadge /><label>目标名称<input value={title} onChange={event => setTitle(event.target.value)} maxLength={240} required placeholder="填写你想交付的成果" /></label><label>战略对齐与目标说明<textarea value={description} onChange={event => setDescription(event.target.value)} rows={3} /></label><div className="legacy-form-grid"><label>截止日期<input type="date" value={deadline} onChange={event => setDeadline(event.target.value)} /></label><label>优先级<Select variant="soft" value={priority} onValueChange={value => setPriority(value as Priority)} options={["P0", "P1", "P2", "P3"].map(value => ({ value: String(value), label: String(value) }))} /></label></div><label>里程碑清单（每行一项）<textarea value={steps} onChange={event => setSteps(event.target.value)} rows={7} placeholder="逐行填写你确认的可执行步骤" /></label><CapabilityNote>修改步骤文字会将该步骤恢复为未完成。现有未修改步骤的完成状态会保留。</CapabilityNote><InlineError error={error ?? workspace.error} /><div className="legacy-actions"><Button type="submit" disabled={workspace.mutation.isPending}>保存目标到云端</Button>{goal && <Button variant="danger" onClick={() => setConfirmDelete(true)}>删除目标</Button>}</div>{confirmDelete && <div className="legacy-delete-confirm"><p>删除「{goal?.title}」及其里程碑？该云端目标及其里程碑删除后不能恢复。</p><Button variant="danger" disabled={workspace.mutation.isPending} onClick={() => void remove()}>确认删除目标</Button><Button variant="ghost" onClick={() => setConfirmDelete(false)}>取消</Button></div>}</form>;
}
