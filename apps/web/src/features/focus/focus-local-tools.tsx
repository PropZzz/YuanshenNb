import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router-dom";
import { AlertTriangle, Leaf, Moon, Sun } from "@/components/ui/reference-icons";
import { Button } from "@/components/ui/button";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { InlineError } from "@/components/ui/states";
import { localTime } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { useCloudMoodJournal } from "@/features/energy/mood-queries";
import { useMicrotasks } from "@/features/planning/queries";
import { useWorkspaces } from "@/features/team/queries";
import { startSoundscape, type SoundscapeKind, type SoundscapePlayback } from "./soundscape-engine";
import "./focus-tools.css";

function Symbol({ children }: { children: string }) { return <SemanticIcon name={children} />; }
function localId() { return typeof globalThis.crypto?.randomUUID === "function" ? globalThis.crypto.randomUUID() : `focus-${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`; }
type Step = { id: string; text: string; done: boolean; at: string; completedAt?: string };
type Note = { id: string; text: string; at: string; taskId?: string };
function validBase(value: unknown): value is Note {
  if (!value || typeof value !== "object") return false;
  const item = value as Partial<Note>;
  return typeof item.id === "string" && typeof item.text === "string" && typeof item.at === "string" && Number.isFinite(Date.parse(item.at));
}
function validStep(value: unknown): value is Step { return validBase(value) && typeof (value as Partial<Step>).done === "boolean"; }
function useLocalList<T>(key: string, validate: (value: unknown) => value is T, limit: number) {
  const [state, setState] = useState<{ key: string; items: T[] }>({ key, items: [] }), [error, setError] = useState<unknown>(null);
  const items = state.key === key ? state.items : [];
  useEffect(() => {
    try { const data: unknown = JSON.parse(localStorage.getItem(key) ?? "[]"); setState({ key, items: Array.isArray(data) ? data.filter(validate).slice(0, limit) : [] }); setError(null); }
    catch { setState({ key, items: [] }); setError(new Error("无法读取这台设备上的记录，请检查设备设置。")); }
  }, [key, validate, limit]);
  function save(next: T[]) {
    try { const bounded = next.slice(0, limit); localStorage.setItem(key, JSON.stringify(bounded)); setState({ key, items: bounded }); setError(null); return true; }
    catch { setError(new Error("暂时无法保存到这台设备，请检查设备设置后重试。")); return false; }
  }
  return { items, save, error };
}

export function FocusSteps({ ownerId, taskId, timezone }: { ownerId: string; taskId?: string; timezone: string }) {
  const steps = useLocalList(`shixu:focus-steps:${ownerId}:${taskId ?? "unselected"}`, validStep, 100);
  const notes = useLocalList(`shixu:focus-notes:${ownerId}`, validBase, 200);
  const [adding, setAdding] = useState(false), [text, setText] = useState(""), [note, setNote] = useState(""), [saved, setSaved] = useState(false);
  useEffect(() => { setAdding(false); setText(""); setNote(""); setSaved(false); }, [ownerId, taskId]);
  function add(event: FormEvent) {
    event.preventDefault(); if (!taskId || !ownerId || !text.trim()) return;
    if (steps.save([...steps.items, { id: localId(), text: text.trim().slice(0, 200), done: false, at: new Date().toISOString() }])) { setText(""); setAdding(false); }
  }
  function capture(event: FormEvent) {
    event.preventDefault(); if (!ownerId || !note.trim()) return;
    if (notes.save([{ id: localId(), text: note.trim().slice(0, 1000), at: new Date().toISOString(), taskId }, ...notes.items])) { setNote(""); setSaved(true); }
  }
  return <section className="surface-card focus-local-steps" data-compact={steps.items.length <= 2} data-unbound={!taskId} aria-label="子任务与随手记">{taskId && <header><div><h2>子任务</h2><span>{steps.items.filter(step => step.done).length} / {steps.items.length} 已完成</span></div><Button variant="ghost" size="sm" disabled={!taskId || steps.items.length >= 100} onClick={() => setAdding(value => !value)}><Symbol>add</Symbol>添加子任务</Button></header>}
    <p className="focus-local-scope">{taskId ? "子任务与随手记" : "随手记"}仅保存在这台设备，不会同步到账户。</p>
    {adding && <form className="focus-add-step" onSubmit={add}><label className="sr-only" htmlFor="focus-step-input">子任务内容</label><input id="focus-step-input" value={text} onChange={event => setText(event.target.value)} maxLength={200} required placeholder="写下一个具体的小步骤" autoFocus /><Button type="submit" size="sm" variant="secondary">保存</Button></form>}
    {taskId && <details open className="focus-steps-disclosure"><summary>子任务列表</summary><div className="focus-step-list">{steps.items.length ? steps.items.map(step => <label className={`focus-step ${step.done ? "completed" : ""}`} key={step.id}><input type="checkbox" aria-label={step.text} checked={step.done} onChange={() => steps.save(steps.items.map(item => item.id === step.id ? { ...item, done: !item.done, completedAt: !item.done ? new Date().toISOString() : undefined } : item))} /><span className="focus-step-indicator"><Symbol>{step.done ? "check_circle" : "radio_button_unchecked"}</Symbol></span><span><strong>{step.text}</strong><small>{step.done && step.completedAt ? `${localTime(step.completedAt, timezone)} 完成` : "待完成"}</small></span></label>) : <p className="focus-steps-empty">把任务拆成一个个容易完成的小步骤。</p>}</div></details>}
    <InlineError error={steps.error} />
    <form className="focus-fleeting-form" onSubmit={capture}><Symbol>lightbulb</Symbol><label className="sr-only" htmlFor="focus-note-input">随手记</label><input id="focus-note-input" value={note} onChange={event => { setNote(event.target.value); setSaved(false); }} maxLength={1000} autoComplete="off" placeholder="记下想到的事，按回车保存…" disabled={!ownerId} /><Button type="submit" size="sm" variant="ghost" disabled={!ownerId || !note.trim()}>保存</Button></form>
    <InlineError error={notes.error} />{saved && <p role="status" className="focus-local-scope">已保存在这台设备上，计时不会中断。</p>}
    {notes.items.length > 0 && <details className="focus-saved-notes"><summary>闪念备忘 · {notes.items.length} 条</summary><ul>{notes.items.map(item => <li key={item.id}><p>{item.text}</p><time dateTime={item.at}>{localTime(item.at, timezone)} · 仅此设备可见</time><button type="button" aria-label={`删除闪念 ${item.text}`} onClick={() => notes.save(notes.items.filter(note => note.id !== item.id))}><Symbol>close</Symbol></button></li>)}</ul></details>}
  </section>;
}

const soundscapes: { kind: SoundscapeKind; title: string; icon: string; description: string }[] = [
  { kind: "rain", title: "森林细雨", icon: "rainy", description: "轻柔的细雨声" },
  { kind: "cafe", title: "咖啡馆", icon: "local_cafe", description: "轻松的环境声" },
  { kind: "ocean", title: "海浪", icon: "waves", description: "缓慢起伏的海浪声" },
  { kind: "brown", title: "低沉背景音", icon: "graphic_eq", description: "平稳柔和的低音" },
];
export function FocusSoundscape({ ownerId }: { ownerId: string }) {
  const [playing, setPlaying] = useState<SoundscapeKind>(), [pending, setPending] = useState<SoundscapeKind>(), [volume, setVolume] = useState(65), [error, setError] = useState<unknown>(null);
  const playback = useRef<SoundscapePlayback | undefined>(undefined), generation = useRef(0);
  useEffect(() => { setPlaying(undefined); setPending(undefined); setError(null); return () => { generation.current++; playback.current?.stop(); playback.current = undefined; }; }, [ownerId]);
  useEffect(() => { playback.current?.setVolume(volume / 100); }, [volume]);
  function stop() { generation.current++; playback.current?.stop(); playback.current = undefined; setPlaying(undefined); setPending(undefined); }
  async function toggle(kind: SoundscapeKind) {
    const wasPlaying = playing === kind; stop(); setError(null); if (wasPlaying) return;
    const turn = ++generation.current; setPending(kind);
    try { const next = await startSoundscape(kind, volume / 100); if (generation.current !== turn) { next.stop(); return; } playback.current = next; setPlaying(kind); }
    catch (failure) { if (generation.current === turn) setError(failure); }
    finally { if (generation.current === turn) setPending(undefined); }
  }
  return <section className="surface-card focus-soundscape" aria-label="背景音"><header><h2><Symbol>headphones</Symbol>背景音</h2><label><Symbol>volume_up</Symbol><input aria-label="音量" type="range" min={0} max={100} value={volume} onChange={event => setVolume(Number(event.target.value))} /><output>{volume}%</output></label></header><div className="focus-sound-options">{soundscapes.map(item => <button key={item.kind} type="button" className={playing === item.kind ? "playing" : ""} aria-pressed={playing === item.kind} disabled={!!pending} onClick={() => void toggle(item.kind)}><Symbol>{item.icon}</Symbol><span><strong>{item.title}</strong><small>{pending === item.kind ? "正在打开…" : playing === item.kind ? `播放中 · ${volume}% · 点按停止` : item.description}</small></span></button>)}</div><div className="focus-sound-status"><p>背景音只在此设备播放，离开页面后会停止。</p>{playing && <Button variant="ghost" size="sm" onClick={stop}>停止播放</Button>}</div><InlineError error={error} /></section>;
}

const feelings = [
  { label: "极佳", value: "Focused", icon: Sun },
  { label: "平静", value: "Serene", icon: Leaf },
  { label: "疲惫", value: "Fatigued", icon: Moon },
  { label: "过载", value: "Exhausted", icon: AlertTriangle },
] as const;
export function QuickFeelingFeedback({ ownerId }: { ownerId: string }) {
  const journal = useCloudMoodJournal(), navigate = useNavigate(), guest = useAuthStore(state => state.status === "guest");
  return <div className="focus-quick-feelings"><p>记录当前感受 <span>{guest ? "示例 · 只读" : ""}</span></p><div>{feelings.map(({ label, value, icon: Icon }) => <button type="button" key={value} disabled={!ownerId || journal.isSaving} onClick={async () => { if (await journal.record(value, `专注页快速反馈：${label}`)) navigate("/energy"); }}><Icon size={14} strokeWidth={1.75} aria-hidden="true" /><span>{label}</span></button>)}</div><small>{guest ? "登录后可记录感受。" : "心情记录会帮助估算今天的精力。"}</small><InlineError error={journal.createError} /></div>;
}
export function FocusMicrotaskCard() {
  const query = useMicrotasks(), guest = useAuthStore(state => state.status === "guest");
  const candidates = (query.data?.items ?? [])
    .filter(task => !task.completed && !task.archived)
    .sort((a, b) => Number(a.durationMinutes > 15) - Number(b.durationMinutes > 15) || a.durationMinutes - b.durationMinutes)
    .slice(0, 2);
  return <section className="surface-card focus-support-card"><header><Symbol>checklist</Symbol><h2>可安排的小任务</h2><span>{guest ? "示例 · 只读" : candidates.length ? "待办" : "自主选择"}</span></header><p>挑一件轻松的小事，安排到空闲时间。</p>{query.isPending ? <p role="status">正在读取待办…</p> : query.isError ? <><InlineError error={query.error} /><Button variant="ghost" onClick={() => void query.refetch()}>重新加载</Button></> : candidates.length ? <div className="focus-support-list">{candidates.map(task => { const query = new URLSearchParams({ new: "1", title: task.title, duration: String(Math.max(5, Math.min(480, task.durationMinutes))) }); return <div className="focus-support-item" key={task.id}><div><strong>{task.title}</strong><small>{task.durationMinutes} 分钟 · {task.priority} · {guest ? "示例" : "待办"}</small></div><Link to={`/calendar?${query.toString()}`} className="focus-support-action" aria-label={`将 ${task.title} 排入日历`}><Symbol>add_task</Symbol></Link></div>; })}</div> : <div className="focus-support-empty"><Symbol>hourglass_empty</Symbol><span>当前没有待安排的小任务。</span></div>}<Link to="/microtasks" className="button button-ghost"><Symbol>add_task</Symbol>查看小任务<Symbol>arrow_forward</Symbol></Link></section>;
}
export function FocusTeamCard() {
  const guest = useAuthStore(state => state.status === "guest");
  const workspaces = useWorkspaces();
  const list = Array.isArray(workspaces.data?.workspaces) ? workspaces.data.workspaces : [];
  const primary = list[0];
  return <section className="surface-card focus-support-card"><header><Symbol>groups</Symbol><h2>团队安排</h2><span>{guest ? "示例工作区" : primary ? "当前工作区" : "团队入口"}</span></header>{primary ? <div className="focus-support-empty"><Symbol>groups</Symbol><span>当前工作区：{primary.name}，共 {primary.memberCount} 位成员。在线状态尚未开放。</span></div> : <div className="focus-support-empty"><Symbol>spatial_audio_off</Symbol><span>目前没有可显示的在线状态。</span></div>}<p>团队页可以查看成员共享的安排。</p><Link to="/team" className="button button-ghost"><Symbol>groups</Symbol>查看团队</Link></section>;
}
