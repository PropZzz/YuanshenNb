import { Select } from "@/components/ui/select";
import { useId } from "react";
import { Button } from "@/components/ui/button";
import { DateTimeField } from "@/components/ui/date-time-field";
import { categoryLabels, loadLabels } from "@/features/calendar/queries";
import { freshnessLabels } from "@/features/energy/queries";
import { localDate, localDateTimeToISO, localInput, localTime } from "@/lib/datetime";
import type { CaptureDraft } from "./queries";

export type DraftRow = {
  id: string; draft: CaptureDraft; selected: boolean; changed: boolean;
  status?: "saved" | "failed" | "uncertain"; message?: string;
};

export function CaptureDraftCard({ row, index, timezone, busy, onChange, onRetry, onRescue, onError }: {
  row: DraftRow; index: number; timezone: string; busy: boolean;
  onChange: (row: DraftRow) => void; onRetry?: () => void; onRescue: () => void; onError: (error: unknown) => void;
}) {
  const { draft, status } = row, id = useId();
  const disabled = busy || status === "saved" || status === "uncertain";
  const rescue = draft.suggestedAction === "trigger_rescue";
  function edit(patch: Partial<CaptureDraft>) { onChange({ ...row, draft: { ...draft, ...patch }, changed: true, status: undefined, message: undefined }); }
  function time(field: "startAt" | "endAt", value: string) {
    try { edit({ [field]: localDateTimeToISO(value, timezone) }); } catch (error) { onError(error); }
  }
  return <article className="capture-draft" aria-label={`草稿 ${index + 1}`}>
    <div className="capture-draft-heading">
      <label className="capture-selection"><input type="checkbox" aria-label={`选择草稿 ${index + 1}`} checked={row.selected} disabled={disabled || rescue} onChange={event => onChange({ ...row, selected: event.target.checked })} /><span>草稿 {index + 1}</span></label>
      {status === "saved" ? <span className="capture-state">已录入日历</span> : <span className="capture-muted">待你确认</span>}
    </div>
    <fieldset disabled={disabled} className="capture-fields">
      <label htmlFor={`${id}-title`}>标题<input id={`${id}-title`} value={draft.title} maxLength={200} onChange={event => edit({ title: event.target.value })} /></label>
      <div className="capture-field-pair">
        <DateTimeField label="开始时间" timezone={timezone} value={localInput(draft.startAt, timezone)} disabled={disabled} onChange={value => time("startAt", value)} />
        <DateTimeField label="结束时间" timezone={timezone} value={localInput(draft.endAt, timezone)} disabled={disabled} onChange={value => time("endAt", value)} />
      </div>
      <div className="capture-field-trio">
        <label>分类<Select variant="default" value={draft.category} onValueChange={value => edit({ category: value as CaptureDraft["category"] })} options={Object.entries(categoryLabels).map(([value, label]) => ({ value: String(value), label: String(label) }))} /></label>
        <label>认知负荷<Select variant="default" value={draft.cognitiveLoad} onValueChange={value => edit({ cognitiveLoad: value as CaptureDraft["cognitiveLoad"] })} options={Object.entries(loadLabels).map(([value, label]) => ({ value: String(value), label: String(label) }))} /></label>
        <label>灵活度<Select variant="default" value={draft.flexibility} onValueChange={value => edit({ flexibility: value as CaptureDraft["flexibility"] })} options={[{ value: "flexible", label: "可调整" }, { value: "hard_locked", label: "硬锁定" }, { value: "focus_shield", label: "专注保护" }]} /></label>
      </div>
      <DateTimeField label="截止时间（可选）" timezone={timezone} value={draft.deadlineAt ? localInput(draft.deadlineAt, timezone) : ""} disabled={disabled} onChange={value => { if (!value) edit({ deadlineAt: undefined }); else { try { edit({ deadlineAt: localDateTimeToISO(value, timezone) }); } catch (error) { onError(error); } } }} />
    </fieldset>
    {draft.missingFields.length > 0 && <p className="capture-advice capture-assumed">请核对自动补齐：{draft.missingFields.map(field => ({ title: "标题", category: "分类", cognitiveLoad: "负荷", flexibility: "灵活度", startAt: "开始时间", endAt: "结束时间", deadlineAt: "截止时间", presentation: "显示属性", reminderMinutes: "提醒", notes: "备注" }[field] ?? field)).join("、")}</p>}
    {draft.energyAdvice && <p className="capture-advice" data-tier={draft.energyAdvice.tier}>预计精力 {draft.energyAdvice.predictedScore} · {freshnessLabels[draft.energyAdvice.dataFreshness]}<br />{draft.energyAdvice.summary}</p>}
    {draft.conflicts.length > 0 && <div className="capture-conflicts"><strong>与现有日程重叠</strong><ul>{draft.conflicts.map(conflict => <li key={conflict.itemId}>{conflict.title} · {localDate(conflict.startAt, timezone)} {localTime(conflict.startAt, timezone)}–{localTime(conflict.endAt, timezone)} {conflict.isHardConflict ? "（硬冲突）" : "（可调整）"}</li>)}</ul></div>}
    {row.changed && <p className="capture-advice">草稿已修改，请点击“更新草稿”重新核对冲突与精力建议。</p>}
    {rescue && <div className="capture-rescue"><p>{draft.rescuePrefill ? "需要重排日程，请先预览救援方案再确认。" : "当前时长或截止时间不符合救援要求。请调整为 15–480 分钟，并设置未来截止时间后更新草稿。"}</p><Button variant="secondary" disabled={busy || row.changed || !draft.rescuePrefill} onClick={onRescue}>进入救援重排</Button></div>}
    {draft.suggestedAction === "confirm_overlap" && !disabled && <label className="capture-overlap"><input type="checkbox" checked={Boolean(draft.allowOverlap)} onChange={event => onChange({ ...row, draft: { ...draft, allowOverlap: event.target.checked } })} />我已核对，允许与上述日程重叠</label>}
    {row.message && <p role={status === "failed" || status === "uncertain" ? "alert" : undefined} className="capture-result">{row.message}</p>}
    {status === "uncertain" && onRetry && <Button variant="outline" disabled={busy} onClick={onRetry} aria-label={`重试保存第 ${index + 1} 项`}>重试保存此项</Button>}
  </article>;
}
