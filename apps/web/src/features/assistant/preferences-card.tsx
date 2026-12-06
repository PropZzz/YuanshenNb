import { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import type { ApiComponents } from "@/api/client";
import { errorMessage } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { useAssistantIdentity, useAssistantPreferences, useSaveAssistantPreferences } from "./queries";

const examples = ["午休 12:30–14:00 不排会", "21:00 后不排高脑力任务", "任务间至少留 15 分钟缓冲"];
export function AssistantPreferencesCard() {
  const preferences = useAssistantPreferences();
  const identity = useAssistantIdentity();
  return <section className="assistant-preferences" aria-label="我的排程习惯"><h3>我的排程习惯</h3>
    <p className="assistant-muted">让助手记住你的作息。偏好用于生成建议，每次安排仍会核对真实日程，由你确认后保存。</p>
    {preferences.isPending && <p role="status">正在读取排程偏好…</p>}
    {preferences.isError && <><p role="alert" className="assistant-error">{errorMessage(preferences.error)}</p><Button variant="outline" onClick={() => void preferences.refetch()}>重新读取排程偏好</Button></>}
    {preferences.data && <PreferenceEditor key={`${identity.ownerId}:${identity.epoch}`} initial={preferences.data} />}
  </section>;
}
function PreferenceEditor({ initial }: { initial: ApiComponents["AssistantPreferencesDTO"] }) {
  const [habits, setHabits] = useState(initial.schedulingHabits), [voice, setVoice] = useState(initial.voiceAutoSend), [draft, setDraft] = useState(""), [validation, setValidation] = useState("");
  const save = useSaveAssistantPreferences();
  const [dirty, setDirty] = useState(false), [remoteChanged, setRemoteChanged] = useState(false), [notice, setNotice] = useState("");
  const signature = JSON.stringify(initial), previous = useRef(signature);
  useEffect(() => {
    if (previous.current === signature) return;
    if (dirty) { setRemoteChanged(true); return; }
    previous.current = signature; setHabits(initial.schedulingHabits); setVoice(initial.voiceAutoSend); setRemoteChanged(false);
  }, [signature, dirty, initial]);
  function add(value: string) {
    const text = value.trim();
    if (!text || Array.from(text).length > 80) { setValidation("每条习惯请写 1–80 个字"); return; }
    if (habits.length >= 8) { setValidation("最多保存 8 条习惯，先删掉一条再添加"); return; }
    if (!habits.includes(text)) { setHabits(current => [...current, text]); setDirty(true); setNotice(""); }
    setDraft(""); setValidation("");
  }
  return <div className="assistant-preference-editor">
    <div className="assistant-habit-examples">{examples.map(example => <Button variant="outline" size="sm" key={example} disabled={save.isPending || habits.includes(example) || habits.length >= 8} onClick={() => add(example)}>{example}</Button>)}</div>
    <ul className="assistant-habits">{habits.map((habit, index) => <li key={`${habit}:${index}`}><span>{habit}</span><Button variant="ghost" size="icon" aria-label={`删除习惯 ${habit}`} disabled={save.isPending} onClick={() => { setHabits(current => current.filter((_, i) => i !== index)); setDirty(true); setNotice(""); }}><X size={14} /></Button></li>)}</ul>
    <form className="assistant-habit-add" onSubmit={event => { event.preventDefault(); add(draft); }}><label className="field">添加排程习惯<input value={draft} disabled={save.isPending || habits.length >= 8} placeholder="例如：周五下午留给复盘" onChange={event => setDraft(event.target.value)} /></label><Button type="submit" variant="outline" size="sm" disabled={save.isPending || habits.length >= 8 || !draft.trim()}>添加习惯</Button><small className="assistant-muted">{habits.length}/8 条 · 每条最多 80 字</small></form>
    <label className="assistant-voice-setting"><input aria-label="语音录完自动发送" type="checkbox" checked={voice} disabled={save.isPending} onChange={event => { setVoice(event.target.checked); setDirty(true); setNotice(""); }} /><span>语音录完自动发送<small>停止录音后直接发送到当前对话，Web 与 Android 同步。</small></span></label>
    {remoteChanged && <div><p role="status" className="assistant-muted">另一端更新了偏好，已保留你当前的编辑。</p><Button variant="ghost" size="sm" disabled={save.isPending} onClick={() => { previous.current = signature; setHabits(initial.schedulingHabits); setVoice(initial.voiceAutoSend); setDirty(false); setRemoteChanged(false); }}>使用云端偏好</Button></div>}
    {validation && <p role="alert" className="assistant-error">{validation}</p>}
    {save.error && <p role="alert" className="assistant-error">{errorMessage(save.error)}</p>}
    {notice && <p role="status" className="assistant-muted">{notice}</p>}
    <Button size="sm" variant="secondary" pending={save.isPending} onClick={() => save.mutate({ schedulingHabits: habits, voiceAutoSend: voice }, { onSuccess: result => { previous.current = JSON.stringify(result); setDirty(false); setRemoteChanged(false); setNotice("排程偏好已保存"); } })}>保存排程偏好</Button>
  </div>;
}
