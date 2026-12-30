import { AuthModal } from "@/features/auth/auth-page";
import { ApiError } from "@/api/errors";
import { DateTimeField } from "@/components/ui/date-time-field";
import { Select } from "@/components/ui/select";
import { useEffect, useState, type FormEvent } from "react";
import * as m from "motion/react-m";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router-dom";
import { ArrowRight, CalendarPlus, Check, Flag, Layers, Plus, Sparkles, Target } from "@/components/ui/reference-icons";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { InlineError } from "@/components/ui/states";
import { isValidDay, localDate, shiftDay } from "@/lib/datetime";
import { useReviewSummary } from "@/features/review/queries";
import { formatFocusMinutes } from "@/features/review/focus-trend";
import { goalDraftKey, useAuthStore } from "@/stores/auth-store";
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
  const guest = useAuthStore(state=>state.status==="guest");
  const workspace = usePlanningWorkspace(), { data } = workspace;
  const [params, setParams] = useSearchParams(), [view, setView] = useState("compact"), [notice, setNotice] = useState("");
  const navigate = useNavigate(), location = useLocation();
  const fromList = location.state?.goalPanelFromList === true;
  function openPanel(next: Record<string,string>) {
    const switching = params.has("panel") || params.has("goal") || params.has("decompose");
    setParams(next, { replace: switching, state: { goalPanelFromList: !switching || fromList } });
  }
  function closePanel() {
    if (fromList) void navigate(-1);
    else setParams({}, { replace: true });
  }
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
  function toggleStep(goal: Goal, stepId: string) { setNotice(""); void workspace.mutation.mutateAsync({ kind: "updateGoal", id: goal.id, body: { expectedUpdatedAt: goal.updatedAt, steps: goal.steps.map(step => step.id === stepId ? { ...step, completed: !step.completed } : step) } }).catch(() => {}); }
  return <div className="legacy-page legacy-goals"><LegacyHeader eyebrow="Planning • Goals" title="目标" actions={<Button variant="secondary" onClick={() => openPanel({ panel: "new" })}><Plus size={16} />新建目标</Button>}><CloudBadge /></LegacyHeader>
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
        if (!goal.steps.length) return <m.article layout className="legacy-card legacy-goal-card goal-without-steps" key={goal.id}><div className="legacy-goal-topline"><span className={`goal-priority-dot priority-${goal.priority.toLowerCase()}`}>{priorityLabels[goal.priority]}</span>{deadline && <span>{deadline}</span>}</div><div className="legacy-goal-title"><h3>{goal.title}</h3></div>{goal.description && <p>{goal.description}</p>}{focusInfo}<div className="goal-empty-steps-cell"><span className="legacy-badge">待添加步骤</span></div><div className="goal-card-actions"><Button variant="outline" size="sm" onClick={() => openPanel({ decompose: goal.id })}><Sparkles size={14} />智能拆解</Button><Button variant="ghost" size="sm" className="goal-detail-link" onClick={() => openPanel({ goal: goal.id })}>添加步骤<ArrowRight size={14} /></Button></div></m.article>; const next = goal.steps.find(step => !step.completed); return <m.article layout className="legacy-card legacy-goal-card" key={goal.id}><div className="legacy-goal-topline"><span className={`goal-priority-dot priority-${goal.priority.toLowerCase()}`}>{priorityLabels[goal.priority]}</span>{deadline && <span>{deadline}</span>}</div><div className="legacy-goal-title"><h3>{goal.title}</h3></div>{goal.description && <p>{goal.description}</p>}{focusInfo}<div className="legacy-goal-progress"><strong>{percentage}%</strong><progress aria-label={`${goal.title}完成进度`} value={count} max={Math.max(1, goal.steps.length)} /><small>{count} / {goal.steps.length} 步骤已完成</small></div><div className="goal-card-actions"><Button variant="outline" size="sm" onClick={() => openPanel({ decompose: goal.id })}><Sparkles size={14} />智能拆解</Button><Button variant="ghost" size="sm" className="goal-detail-link" onClick={() => openPanel({ goal: goal.id })}>目标详情<ArrowRight size={14} /></Button></div><details className="goal-steps" open={view === "detail" || (data.goals.length === 1 && goal.steps.length <= 2)}>
          <summary>{next ? "下一步 · " + next.title : "全部步骤已完成"}</summary>{goal.steps.length ? <div className="legacy-goal-chain">{goal.steps.map((step, index) => <label className={step.completed ? "completed" : ""} key={step.id}><input type="checkbox" disabled={guest || workspace.mutation.isPending} checked={step.completed} onChange={() => toggleStep(goal, step.id)} /><span className="legacy-chain-node">{step.completed ? <Check size={15} /> : index + 1}</span><span><strong>{step.title}</strong></span></label>)}</div> : <div className="legacy-group-empty">还没有步骤，打开详情即可添加。</div>}<div className="legacy-goal-footer"><Button variant="ghost" size="sm" onClick={() => openPanel({ goal: goal.id })}>编辑步骤<ArrowRight size={14} /></Button></div></details></m.article>; })}</m.div> : workspace.goals.isSuccess ? <section className="legacy-card"><EmptyBlock title="还没有目标" description="写下想完成的事，从第一步开始。"><Button variant="outline" onClick={() => openPanel({ panel: "new" })}><Plus size={15} />创建第一个目标</Button></EmptyBlock></section> : null}
    </section>
    <Drawer fitContent title={selected ? "目标详情" : "新建目标"} description={guest ? selected ? "游客示例仅供查看。" : "登录后可继续编辑此草稿，确认后再保存。" : "保存后可在其他设备继续查看。"} open={panel === "new" || Boolean(goalId)} onOpenChange={open => !open && closePanel()}>{goalId && !selected ? workspace.goals.isPending ? <p role="status">正在加载目标…</p> : workspace.goals.isError ? <InlineError error={workspace.goals.error} /> : <EmptyBlock title="未找到这个目标" description="目标可能已删除，或属于另一个账户。" /> : <GoalEditor timezone={timezone} key={selected?.id ?? "new"} goal={selected} workspace={workspace} onDecompose={selected ? () => openPanel({ decompose: selected.id }) : undefined} onSaved={deleted => { closePanel(); setNotice(deleted ? "目标已删除" : "目标已保存"); }} />}</Drawer>
    <GoalDecomposeDrawer goal={decomposeGoal} open={decomposeOpen} onClose={() => closePanel()} />
  </div>;
}

type GoalAttempt = {key:string; input:string; ids:string[]};
type NewGoalDraft = { title: string; description: string; deadline: string; priority: Priority; steps: string };
// The query provider remounts on login. Only transfer a new, explicitly
// submitted guest draft to the matching owner and route, never a sample goal.
let guestGoal: {ownerId:string; path:string; epoch:number; fields:NewGoalDraft} | undefined;
function readGoalDraft(ownerId: string): (NewGoalDraft & { savedAt: number; attempt?: GoalAttempt }) | undefined {
  try {
    const draft = JSON.parse(sessionStorage.getItem(goalDraftKey) ?? "null");
    if (draft?.ownerId === ownerId && Number.isFinite(draft.savedAt) && draft.savedAt <= Date.now() &&
        Date.now() - draft.savedAt < 86400000 && typeof draft.title === "string" &&
        typeof draft.description === "string" && typeof draft.steps === "string" &&
        (draft.deadline === "" || (typeof draft.deadline === "string" && isValidDay(draft.deadline))) &&
        ["P0","P1","P2","P3"].includes(draft.priority)) {
      const a = draft.attempt;
      if (a && (typeof a.key !== "string" || !/^[a-z0-9-]{1,128}$/i.test(a.key) || typeof a.input !== "string" ||
          !Array.isArray(a.ids) || !a.ids.every((id:unknown)=>typeof id === "string"))) delete draft.attempt;
      return draft;
    }
  } catch { /* Input stays available when tab storage is blocked. */ }
}

function GoalEditor({ timezone, goal, workspace, onDecompose, onSaved }: { timezone: string; goal?: Goal; workspace: ReturnType<typeof usePlanningWorkspace>; onDecompose?: () => void; onSaved: (deleted?: boolean) => void }) {
  const {ownerId, epoch} = usePlanningIdentity();
  const guest = useAuthStore(state=>state.status==="guest");
  const canDraft = !goal && useAuthStore.getState().status === "authenticated";
  const [login,setLogin] = useState<"login"|"register"|null>(null);
  const [transfer] = useState(()=>canDraft && guestGoal?.ownerId===ownerId &&
    guestGoal.epoch===epoch && guestGoal.path===location.href ? guestGoal : undefined);
  useEffect(()=>{ if (transfer && guestGoal===transfer) guestGoal=undefined; },[transfer]);
  const [draft] = useState(() => canDraft ? readGoalDraft(ownerId) : undefined);
  const [title, setTitle] = useState(goal?.title ?? transfer?.fields.title ?? draft?.title ?? "");
  const [description, setDescription] = useState(goal?.description ?? transfer?.fields.description ?? draft?.description ?? "");
  const [deadline, setDeadline] = useState(goal?.deadline ?? transfer?.fields.deadline ?? draft?.deadline ?? "");
  const [priority, setPriority] = useState<Priority>(goal?.priority ?? transfer?.fields.priority ?? draft?.priority ?? "P1");
  const [steps, setSteps] = useState(goal?.steps.map(step => step.title).join("\n") ?? transfer?.fields.steps ?? draft?.steps ?? "");
  const [error, setError] = useState<Error | null>(null), [confirmDelete, setConfirmDelete] = useState(false);
  const [attempt,setAttempt] = useState(transfer ? undefined : draft?.attempt);
  const input = JSON.stringify([title.trim(),description.trim(),deadline,priority,steps.split(/\r?\n/).map(s=>s.trim()).filter(Boolean)]);
  const modifiedAttempt = !!attempt && attempt.input !== input;
  const [draftError, setDraftError] = useState(false);
  const hasInput = Boolean(title || description || deadline || steps || priority !== "P1");
  useEffect(() => {
    if (!canDraft || useAuthStore.getState().sessionEpoch !== epoch) return;
    try {
      if (!hasInput) sessionStorage.removeItem(goalDraftKey);
      else {
        const value = {title, description, deadline, priority, steps};
        const unchanged = draft && Object.entries(value).every(([k,v])=>draft[k as keyof NewGoalDraft] === v);
        const savedAt = unchanged ? draft.savedAt : Date.now();
        sessionStorage.setItem(goalDraftKey, JSON.stringify({...value, ownerId, savedAt, attempt}));
      }
      setDraftError(false);
    } catch { setDraftError(true); }
  }, [canDraft, ownerId, epoch, hasInput, draft, attempt, title, description, deadline, priority, steps]);
  const [base, setBase] = useState(goal);
  const changed = goal && base && goal.updatedAt !== base.updatedAt;
  const stepText = (value: Goal) => value.steps.map(step => step.title).join("\n");
  function loadLatest() {
    if (!goal || !base) return;
    // Keep local edits in fields the other device did not change.
    if (goal.title !== base.title) setTitle(goal.title);
    if (goal.description !== base.description) setDescription(goal.description);
    if (goal.priority !== base.priority) setPriority(goal.priority);
    if (goal.deadline !== base.deadline) setDeadline(goal.deadline ?? "");
    if (stepText(goal) !== stepText(base)) setSteps(stepText(goal));
    setBase(goal);
    setConfirmDelete(false);
    setError(null);
    workspace.mutation.reset();
  }
  async function submit(event: FormEvent) {
    event.preventDefault(); if (changed || modifiedAttempt || workspace.mutation.isPending) return; setError(null);
    if (!title.trim()) { setError(new Error("请填写目标名称")); return; }
    if (guest) { if (!goal) setLogin("login"); return; }
    const retained = new Set<string>();
    const next: CreateGoal = { title: title.trim(), description: description.trim(), priority, ...(deadline ? { deadline } : {}), steps: steps.split(/\r?\n/).map(line => line.trim()).filter(Boolean).map((line,index) => { const existing = goal?.steps.find(step => step.title === line && !retained.has(step.id)); if (existing) retained.add(existing.id); return existing ?? { id: attempt?.ids[index] ?? createLocalId(), title: line, completed: false }; }) };
    const request = attempt ?? {key:createLocalId(), input, ids:next.steps?.map(step=>step.id) ?? []};
    if (canDraft && !attempt) {
      setAttempt(request);
      try {
        sessionStorage.setItem(goalDraftKey, JSON.stringify({ownerId,savedAt:Date.now(),title,description,deadline,steps,priority,attempt:request}));
      } catch { setDraftError(true); }
    }
    try { await workspace.mutation.mutateAsync(goal ? { kind: "updateGoal", id: goal.id, body: { ...next, expectedUpdatedAt: base?.updatedAt, deadline: deadline || null } } : { kind: "createGoal", key:request.key, body: next });
      if (canDraft && useAuthStore.getState().sessionEpoch === epoch) {
        try { sessionStorage.removeItem(goalDraftKey); } catch { /* Cloud save already succeeded. */ }
      }
      onSaved(); }
    catch (cause) {
      if (cause instanceof ApiError && cause.status === 422) setAttempt(undefined);
      setError(cause as Error);
    }
  }
  async function remove() { if (!goal || changed || workspace.mutation.isPending) return; setError(null); try { await workspace.mutation.mutateAsync({ kind: "deleteGoal", id: goal.id }); onSaved(true); } catch (cause) { setError(cause as Error); } }
  return <><form onSubmit={submit} className="legacy-form goal-editor" aria-busy={workspace.mutation.isPending}>{canDraft && hasInput && !workspace.mutation.isPending && !modifiedAttempt && <small className="legacy-muted" role="status">{draftError ? "无法暂存草稿，请在离开前保存目标。" : transfer && !attempt ? "已恢复预览时填写的目标，请核对后保存。" : attempt ? "已恢复草稿。上次保存结果待确认，原样重试不会重复创建。" : draft ? "已恢复草稿。" : "草稿仅在此标签页保留 24 小时。"}</small>}<fieldset className="goal-fields" disabled={workspace.mutation.isPending || (guest && !!goal)}><label>目标名称<input value={title} onChange={event => setTitle(event.target.value)} maxLength={240} required placeholder="填写你想完成的事" /></label><label>目标说明（选填）<textarea value={description} onChange={event => setDescription(event.target.value)} rows={3} /></label><div className="legacy-form-grid"><DateTimeField type="date" label="截止日期" timezone={timezone} value={deadline} onChange={setDeadline} /><label>优先级<Select variant="soft" value={priority} onValueChange={value => setPriority(value as Priority)} options={(["P0", "P1", "P2", "P3"] as Priority[]).map(value => ({ value, label: priorityLabels[value] }))} /></label></div><label>执行步骤（每行一项）<textarea value={steps} onChange={event => setSteps(event.target.value)} rows={3} placeholder="逐行填写你确认的可执行步骤" /></label></fieldset>{goal && !guest && <CapabilityNote>修改步骤文字会将该步骤恢复为未完成。现有未修改步骤的完成状态会保留。</CapabilityNote>}{modifiedAttempt ? <div className="goal-version-notice">
    <p role="alert">内容已修改。请先核对上次是否保存成功，避免重复创建。</p>
    <Button variant="outline" disabled={workspace.mutation.isPending} onClick={()=>{setAttempt(undefined);setError(null);workspace.mutation.reset();}}>将修改作为新目标</Button>
  </div> : changed ? <div className="goal-version-notice">
    <p role="alert">云端目标已更新，当前输入仍保留。载入后，云端改过的字段会替换本机对应内容，其他输入保留。</p>
    <Button variant="outline" disabled={workspace.mutation.isPending} onClick={loadLatest}>载入云端版本</Button>
  </div> : <InlineError error={error ?? workspace.error} />}<div className={goal ? "legacy-actions" : "form-actions"}>{!(guest && goal) && <Button type="submit" disabled={modifiedAttempt || changed || workspace.mutation.isPending}>{workspace.mutation.isPending ? "正在保存…" : guest ? "登录后保存" : "保存目标"}</Button>}{goal && onDecompose && <Button variant="outline" onClick={onDecompose}><Sparkles size={14} />智能拆解</Button>}{goal && !guest && <Button variant="danger" disabled={changed || workspace.mutation.isPending} onClick={() => setConfirmDelete(true)}>删除目标</Button>}</div>{confirmDelete && !changed && <div className="legacy-delete-confirm"><p>删除「{goal?.title}」及其步骤？删除后无法恢复。</p><Button variant="danger" disabled={workspace.mutation.isPending} onClick={() => void remove()}>确认删除目标</Button><Button variant="ghost" onClick={() => setConfirmDelete(false)}>取消</Button></div>}</form>
    {login && <AuthModal open mode={login} blocking={false} onModeChange={setLogin} onClose={()=>setLogin(null)}
      beforeSessionChange={id=>{
        if (!guest || goal) return;
        const next = {ownerId:id,epoch:epoch+1,path:location.href,fields:{title,description,deadline,priority,steps}};
        guestGoal=next;
        window.setTimeout(()=>{ if(guestGoal===next) guestGoal=undefined; },10000);
      }}/>}
  </>;
}
