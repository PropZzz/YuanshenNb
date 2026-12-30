import { useEffect, useRef, useState, type ClipboardEvent, type DragEvent } from "react";
import { useNavigate } from "react-router-dom";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { ApiError } from "@/api/errors";
import { errorMessage } from "@/api/unwrap";
import { useAuthStore } from "@/stores/auth-store";
import { createLocalId } from "@/features/legacy/local-id";
import { localDate } from "@/lib/datetime";
import { CaptureDraftCard, type DraftRow } from "./capture-draft-card";
import { blobBase64, imageAttachment, startRecording, type RecordingSession } from "./media-utils";
import { useCaptureCapabilities, useCreateCapturedSchedule, useParseCapture, type CaptureAttachment } from "./queries";
import "./capture.css";

export function AICaptureModal({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const user = useAuthStore(state => state.user), epoch = useAuthStore(state => state.sessionEpoch);
  if (!open || !user) return null;
  return <CaptureSession key={`${user.id}:${epoch}`} onOpenChange={onOpenChange} timezone={user.timezone} />;
}

function CaptureSession({ onOpenChange, timezone }: { onOpenChange: (open: boolean) => void; timezone: string }) {
  const navigate = useNavigate(), capabilities = useCaptureCapabilities(), parse = useParseCapture(), create = useCreateCapturedSchedule();
  const [text, setText] = useState(""), [attachments, setAttachments] = useState<CaptureAttachment[]>([]), [rows, setRows] = useState<DraftRow[]>([]);
  const [warnings, setWarnings] = useState<string[]>([]), [transcript, setTranscript] = useState(""), [error, setError] = useState("");
  const [recording, setRecording] = useState(false), [mediaBusy, setMediaBusy] = useState(false), [saving, setSaving] = useState(false), [seconds, setSeconds] = useState(0);
  const [discard, setDiscard] = useState(false);
  const microphone = useRef<RecordingSession | null>(null), fileInput = useRef<HTMLInputElement>(null), mounted = useRef(true), captureEpoch = useRef(0);
  const busy = parse.isPending || saving || mediaBusy, enabled = capabilities.data?.enabled === true;
  const pendingRows = rows.filter(row => row.status !== "saved" && row.status !== "uncertain");
  const selected = pendingRows.filter(row => row.selected && row.draft.suggestedAction !== "trigger_rescue");
  const needsReview = selected.some(row => row.changed || (row.draft.suggestedAction === "confirm_overlap" && !row.draft.allowOverlap));

  useEffect(() => { mounted.current = true; return () => { mounted.current = false; captureEpoch.current++; microphone.current?.cancel(); }; }, []);
  useEffect(() => {
    if (!recording) return;
    const timer = window.setInterval(() => setSeconds(previous => Math.min(previous + 1, 60)), 1000);
    return () => window.clearInterval(timer);
  }, [recording]);

  function close() {
    if (busy) return;
    if (text.trim() || attachments.length || pendingRows.length || recording) { setDiscard(true); return; }
    onOpenChange(false);
  }
  async function addImages(files: File[]) {
    if (!enabled || !capabilities.data?.supportsImage || busy || recording) return;
    if (files.length + attachments.length > (capabilities.data.maxAttachments ?? 3)) { setError("最多添加 3 个附件，请移除部分附件后重试"); return; }
    setMediaBusy(true); setError("");
    try { const prepared = await Promise.all(files.map(imageAttachment)); if (mounted.current) setAttachments(previous => [...previous, ...prepared]); }
    catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
    finally { if (mounted.current) setMediaBusy(false); }
  }
  function paste(event: ClipboardEvent) {
    const files = Array.from(event.clipboardData.items ?? []).filter(item => item.kind === "file").map(item => item.getAsFile()).filter((file): file is File => Boolean(file));
    if (files.length) { event.preventDefault(); void addImages(files); }
  }
  function drop(event: DragEvent) { event.preventDefault(); void addImages(Array.from(event.dataTransfer.files)); }
  async function record() {
    if (microphone.current) { microphone.current.stop(); return; }
    if (!enabled || !capabilities.data?.supportsAudio || attachments.length >= 3 || busy) return;
    setError(""); setMediaBusy(true); const attempt = ++captureEpoch.current;
    try {
      const session = await startRecording();
      if (!mounted.current || attempt !== captureEpoch.current) { session.result.catch(() => {}); session.cancel(); return; }
      microphone.current = session; setRecording(true); setSeconds(0); setMediaBusy(false);
      const audio = await session.result;
      if (!mounted.current || attempt !== captureEpoch.current) return;
      setRecording(false); setMediaBusy(true);
      const dataBase64 = await blobBase64(audio);
      if (mounted.current && attempt === captureEpoch.current) setAttachments(previous => [...previous, { kind: "audio", mimeType: "audio/wav", dataBase64 }]);
    } catch (cause) { if (mounted.current && attempt === captureEpoch.current) setError(errorMessage(cause)); }
    finally { if (mounted.current && attempt === captureEpoch.current) { microphone.current = null; setRecording(false); setMediaBusy(false); } }
  }
  async function parseInput() {
    if (busy || recording || !enabled) return;
    setError("");
    try {
      const result = await parse.mutateAsync({ text, attachments, clientNow: new Date().toISOString(), timezone, previousDrafts: pendingRows.map(row => row.draft) });
      if (!mounted.current) return;
      setRows(previous => [...previous.filter(row => row.status === "saved" || row.status === "uncertain"), ...result.drafts.map(draft => ({ id: createLocalId(), draft, selected: draft.suggestedAction !== "trigger_rescue", changed: false }))]);
      setWarnings(result.warnings); setTranscript(result.transcript); setText(""); setAttachments([]);
    } catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
  }
  const submitting = useRef(false);
  async function confirm(retry?: DraftRow) {
    if (submitting.current || busy || recording) return;
    if (retry ? retry.status !== "uncertain" : !selected.length || needsReview) return;
    submitting.current = true;
    setError(""); setSaving(true);
    try {
      for (const row of retry ? [retry] : selected) {
        if (!mounted.current) break;
        if (!row.draft.title.trim() || Date.parse(row.draft.endAt) <= Date.parse(row.draft.startAt)) throw new Error("请核对标题和起止时间");
        const { missingFields: _missing, conflicts: _conflicts, energyAdvice: _energy, suggestedAction: _action, rescuePrefill: _rescue, ...body } = row.draft;
        try {
          await create.mutateAsync({body,key:row.id});
          if (!mounted.current) break;
          setRows(previous => previous.map(current => current.id === row.id ? { ...current, status: "saved", message: undefined, selected: false } : current));
        } catch (cause) {
          if (!mounted.current) break;
          const uncertain = !(cause instanceof ApiError) || cause.status >= 500;
          setRows(previous => previous.map(current => current.id === row.id ? { ...current, status: uncertain ? "uncertain" : "failed", selected: false, message: uncertain ? "保存结果尚未确认。可单独重试此项，其他草稿不会提交。" : errorMessage(cause) } : current));
          if (cause instanceof ApiError && cause.status === 409) setError("日程已变化，请点击“更新草稿”重新核对冲突，或进入救援重排。");
          break;
        }
      }
    } catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
    finally { submitting.current = false; if (mounted.current) setSaving(false); }
  }
  function rescue(row: DraftRow) {
    const prefill = row.draft.rescuePrefill, task = prefill?.urgentTask;
    if (!prefill || !task || row.changed) { setError("请先调整草稿的时长或截止时间，并更新草稿后进入救援。"); return; }
    const params = new URLSearchParams({ rescue: "1", day: prefill?.day ?? localDate(row.draft.startAt, timezone), trigger: prefill?.triggerReason ?? "urgent_task" });
    if (task) { params.set("title", task.title); params.set("duration", String(task.durationMinutes)); params.set("load", task.cognitiveLoad); params.set("deadline", task.deadlineAt); if (task.notes) params.set("notes", task.notes); }
    onOpenChange(false); navigate(`/calendar?${params}`);
  }
  return <>
    <Dialog open onOpenChange={next => { if (!next) close(); }} title="AI 快速录入" description={`说一句、粘贴截图或录一段语音，核对草稿后再加入日历。时间按 ${timezone} 显示。`} className="capture-modal" wide footer={<>
      <Button variant="ghost" disabled={busy || recording} onClick={() => { onOpenChange(false); navigate("/calendar?new=1"); }}>手动新建日程</Button>
      <Button disabled={!selected.length || busy || recording || needsReview} pending={saving} onClick={() => void confirm()}>确认录入 {selected.length} 项</Button>
    </>}>
      <div className="capture-input" onPaste={paste} onDragOver={event => event.preventDefault()} onDrop={drop}>
        {capabilities.isPending ? <p role="status">正在检查 AI 录入能力…</p> : capabilities.isError ? <p className="capture-advice" role="alert">无法检查 AI 能力，请重试或手动录入。<Button variant="ghost" onClick={() => void capabilities.refetch()}>重试</Button></p> : !enabled ? <p className="capture-advice">AI 快录未启用，仍可手动新建日程。</p> : <p className="capture-muted">{capabilities.data?.supportsImage ? "支持文字、图片" : "支持文字"}{capabilities.data?.supportsAudio ? "和语音" : ""} · 最多 3 个附件 · 录音最长 60 秒</p>}
        <label htmlFor="capture-text">{pendingRows.length ? "继续补充指令修正草稿" : "想安排什么？"}</label>
        <textarea id="capture-text" aria-label="录入内容" value={text} onChange={event => setText(event.target.value)} maxLength={12000} disabled={busy || recording || !enabled} placeholder={pendingRows.length ? "例如：第二项改到下午三点，留出一小时" : "例如：明早九点和设计同学开会，下午整理项目报告"} rows={3} />
        <div className="capture-input-actions">
          <div className="capture-media-actions">
            <Button variant="secondary" disabled={!enabled || !capabilities.data?.supportsImage || busy || recording || attachments.length >= 3} onClick={() => fileInput.current?.click()}><SemanticIcon name="image" />选图</Button>
            <Button variant={recording ? "danger" : "secondary"} disabled={!enabled || !capabilities.data?.supportsAudio || busy || (!recording && attachments.length >= 3)} onClick={() => void record()}><SemanticIcon name="mic" />{recording ? `停止录音 ${seconds}s` : "录音"}</Button>
          </div>
          <Button pending={parse.isPending} disabled={!enabled || !capabilities.data?.supportsText || busy || recording || (!text.trim() && !attachments.length && !pendingRows.some(row => row.changed))} onClick={() => void parseInput()}>{pendingRows.length ? "更新草稿" : "解析为草稿"}</Button>
        </div>
        <input ref={fileInput} type="file" accept="image/jpeg,image/png,image/webp" multiple hidden onChange={event => { void addImages(Array.from(event.target.files ?? [])); event.target.value = ""; }} />
        {attachments.length > 0 && <ul className="capture-attachments">{attachments.map((attachment, index) => <li key={index}><span>{attachment.kind === "image" ? "图片" : "语音"} {index + 1}</span><button type="button" aria-label={`移除附件 ${index + 1}`} disabled={busy || recording} onClick={() => setAttachments(previous => previous.filter((_, i) => i !== index))}><SemanticIcon name="close" /></button></li>)}</ul>}
        <p className="capture-privacy">附件仅用于本次 AI 解析，服务端不保存。只有确认后才会创建日程。</p>
      </div>
      {error && <p role="alert" className="capture-error">{error}</p>}
      {warnings.map((warning, index) => <p className="capture-advice" key={index}>{warning}</p>)}
      {transcript && <details className="capture-transcript"><summary>查看识别原文</summary><p>{transcript}</p></details>}
      {rows.length > 0 && <div className="capture-drafts" aria-live="polite">{rows.map((row, index) => <CaptureDraftCard key={row.id} row={row} index={index} timezone={timezone} busy={busy || recording} onChange={next => setRows(previous => previous.map(current => current.id === row.id ? next : current))} onRetry={() => void confirm(row)} onRescue={() => rescue(row)} onError={cause => setError(errorMessage(cause))} />)}</div>}
    </Dialog>
    <Dialog open={discard} onOpenChange={setDiscard} title="关闭快速录入？" description="未确认的草稿和附件将被清除，已录入日历的条目会保留。" footer={<><Button variant="secondary" onClick={() => setDiscard(false)}>继续编辑</Button><Button variant="danger" onClick={() => { microphone.current?.cancel(); onOpenChange(false); }}>放弃未保存内容</Button></>}><p>你可以继续编辑，或放弃本次未保存的内容。</p></Dialog>
  </>;
}
