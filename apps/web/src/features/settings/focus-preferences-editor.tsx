import { useState } from "react";
import { Button } from "@/components/ui/button";
import { InlineError } from "@/components/ui/states";
import { usePreferencesEditor } from "./user-preferences";
import "./preferences.css";

const numericFields = [
  { field: "focusLeadNoticeMinutes", label: "提前提示时长（分钟）", min: 1, max: 30 },
  { field: "defaultFocusMinutes", label: "默认专注时长（分钟）", min: 15, max: 90 },
  { field: "shortBreakMinutes", label: "短休息时长（分钟）", min: 1, max: 30 },
  { field: "longBreakMinutes", label: "长休息时长（分钟）", min: 5, max: 60 },
  { field: "longBreakInterval", label: "长休息间隔（轮）", min: 2, max: 8 },
] as const;

export function FocusPreferencesEditor() {
  const editor = usePreferencesEditor(), [saved, setSaved] = useState(false);
  const disabled = editor.isLoading || editor.isPending || (!editor.data && editor.isError);
  return <form className="focus-preferences-editor" onSubmit={event => { event.preventDefault(); setSaved(false); void editor.save().then(() => setSaved(true)).catch(() => undefined); }}>
    <div className="focus-preferences-fields">{numericFields.map(({ field, label, min, max }) => <div key={field} className={field === "defaultFocusMinutes" ? "focus-preferences-duration" : undefined}><label><span>{label}</span><input type="number" aria-label={label} min={min} max={max} step={1} required disabled={disabled} value={Number.isNaN(editor.draft[field]) ? "" : editor.draft[field]} onChange={event => { setSaved(false); editor.setDraft({ ...editor.draft, [field]: event.target.value === "" ? NaN : Number(event.target.value) }); }} /><small>{min}–{max}{field === "longBreakInterval" ? " 轮" : " 分钟"}</small></label>{field === "defaultFocusMinutes" && <input className="focus-preferences-slider" type="range" aria-label="默认专注时长滑块" min={min} max={max} step={1} disabled={disabled} value={Number.isFinite(editor.draft.defaultFocusMinutes) ? editor.draft.defaultFocusMinutes : 25} onChange={event => { setSaved(false); editor.setDraft({ ...editor.draft, defaultFocusMinutes: Number(event.target.value) }); }} />}</div>)}</div>
    <label className="preference-switch-row preference-active-row"><span><strong>日程到点自动开始专注</strong><small>应用打开时生效；恢复缓冲除外，会议可跳过。关闭后仍提前提示。日程自身提醒时长优先，为 0 时使用以上配置。</small></span><input type="checkbox" aria-label="日程到点自动开始专注" checked={editor.draft.autoStartScheduledFocus} disabled={disabled} onChange={event => { setSaved(false); editor.setDraft({ ...editor.draft, autoStartScheduledFocus: event.target.checked }); }} /></label>
    <label className="preference-switch-row preference-active-row"><span><strong>休息结束后自动开始下一轮专注</strong><small>仅在当前页面的休息倒计时结束后生效</small></span><input type="checkbox" aria-label="休息结束后自动开始下一轮专注" checked={editor.draft.autoStartNextFocus} disabled={disabled} onChange={event => { setSaved(false); editor.setDraft({ ...editor.draft, autoStartNextFocus: event.target.checked }); }} /></label>
    <label className="preference-switch-row preference-active-row"><span><strong>专注时段免打扰</strong><small>专注运行时静默普通工作台提示，保留过载保护提醒</small></span><input type="checkbox" aria-label="专注时段免打扰" checked={editor.draft.quietDuringFocus} disabled={disabled} onChange={event => { setSaved(false); editor.setDraft({ ...editor.draft, quietDuringFocus: event.target.checked }); }} /></label>
    <InlineError error={editor.error} />
    <div className="focus-preferences-actions"><Button type="submit" variant="secondary" pending={editor.isPending} disabled={disabled || !editor.dirty}>保存专注偏好</Button>{saved && !editor.dirty && <span role="status">专注偏好已保存</span>}</div>
  </form>;
}
