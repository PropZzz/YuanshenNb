import { useEffect, useRef, useState, type ClipboardEvent, type DragEvent } from "react";
import { useNavigate } from "react-router-dom";
import { errorMessage } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { Check, Circle, MoreHorizontal, Plus, Square, Trash2, X } from "lucide-react";
import { useAuthStore } from "@/stores/auth-store";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import type { ApiComponents } from "@/api/client";
import { blobBase64, imageAttachment, startRecording, type RecordingSession } from "@/features/capture/media-utils";
import { useCaptureCapabilities } from "@/features/capture/queries";
import { AICaptureModal } from "@/features/capture/ai-capture-modal";
import { useAssistantMessages, useAssistantSessions, useAssistantTurns, type Message } from "./queries";
import { AIProviderDialog } from "./provider-center";
import { ProposalGroup } from "./proposal-group";
import { AssistantSurface } from "./assistant-surface";
import { AssistantMarkdown } from "./assistant-markdown";
import { AttachmentPreviews, type AssistantMedia } from "./attachment-preview";
import type { AssistantStreamEvent } from "./assistant-stream";
import "./assistant.css";

const quickQuestions = ["看看我今天精力适合做什么", "把高优微任务排进今天精力高峰", "复盘我最近 7 天专注与排程表现", "今天突发任务，帮我重排"];
const toolLabels: Record<string, string> = { list_schedules: "查询日程", get_energy_context: "查看精力", list_workspaces: "读取团队", find_team_golden_windows: "寻找团队空档", compute_rescue_options: "计算救援方案", propose_actions: "生成待确认提案", list_planning_backlog: "读取目标与微任务", get_review_summary: "读取复盘统计" };
type LiveTool = { name: string; label: string; trace?: ApiComponents["AssistantToolTrace"] };
const emptyStream = () => ({ transcript: "", content: "", tools: [] as LiveTool[] });

export function AssistantModal({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const user = useAuthStore(state => state.user), epoch = useAuthStore(state => state.sessionEpoch);
  if (!open || !user) return null;
  return <AssistantWorkspace key={`${user.id}:${epoch}`} timezone={user.timezone} onClose={() => onOpenChange(false)} />;
}
function AssistantWorkspace({ timezone, onClose }: { timezone: string; onClose: () => void }) {
  const navigate = useNavigate(), capabilities = useCaptureCapabilities(), sessions = useAssistantSessions(), turns = useAssistantTurns();
  const [selectedId, setSelectedId] = useState<string>(), [text, setText] = useState(""), [attachments, setAttachments] = useState<AssistantMedia[]>([]);
  const [error, setError] = useState(""), [settings, setSettings] = useState(false), [discard, setDiscard] = useState(false), [deleting, setDeleting] = useState(false);
  const [legacy, setLegacy] = useState(false);
  const [more, setMore] = useState(false), [dragging, setDragging] = useState(false);
  const [pendingTurn, setPendingTurn] = useState<{ text: string; attachments: AssistantMedia[] }>();
  const [live, setLive] = useState(emptyStream), [needsHistoryCheck, setNeedsHistoryCheck] = useState(false);
  const [sentMedia, setSentMedia] = useState<Record<string, AssistantMedia[]>>({});
  const [recording, setRecording] = useState(false), [mediaBusy, setMediaBusy] = useState(false), [seconds, setSeconds] = useState(0);
  const id = selectedId ?? sessions.data?.items?.[0]?.id ?? "", messages = useAssistantMessages(id);
  const microphone = useRef<RecordingSession | null>(null), fileInput = useRef<HTMLInputElement>(null), mounted = useRef(true), mediaEpoch = useRef(0), bottom = useRef<HTMLDivElement>(null);
  const inFlight = useRef(false), dragDepth = useRef(0), activeTurn = useRef<AbortController | null>(null);
  const uiContext = useAssistantBridgeStore(state => state.uiContext), launchRequest = useAssistantBridgeStore(state => state.launchRequest);
  const busy = !!pendingTurn || turns.stream.isPending || turns.send.isPending || turns.create.isPending || turns.remove.isPending || mediaBusy, enabled = capabilities.data?.enabled === true;
  const history = messages.data?.items ?? [];
  useEffect(() => {
    if (busy || !sessions.isSuccess || sessions.isFetching) return;
    const items = sessions.data.items;
    // Keep an explicit selection so another device's newer session cannot move
    // the composer or in-flight reply to a different conversation.
    if (!selectedId || !items.some(session => session.id === selectedId)) setSelectedId(items[0]?.id);
  }, [busy, sessions.isSuccess, sessions.isFetching, sessions.data, selectedId]);
  const contextDay = uiContext.focusedDay && /^\d{4}-\d{2}-\d{2}$/.test(uiContext.focusedDay) ? new Intl.DateTimeFormat("zh-CN", { month: "long", day: "numeric", timeZone: "UTC" }).format(new Date(`${uiContext.focusedDay}T12:00:00Z`)) : "";
  const contextLabel = [contextDay, uiContext.selectedItemTitle || (uiContext.selectedItemId ? "所选日程" : "")].filter(Boolean).join(" · ");
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; mediaEpoch.current++; microphone.current?.cancel(); activeTurn.current?.abort(); useAssistantBridgeStore.getState().clearGhostPreview(); }; }, []);
  useEffect(() => { if (!recording) return; const timer = window.setInterval(() => setSeconds(value => Math.min(value + 1, 60)), 1000); return () => window.clearInterval(timer); }, [recording]);
  useEffect(() => { bottom.current?.scrollIntoView?.({ block: "end", behavior: window.matchMedia?.("(prefers-reduced-motion: reduce)").matches || pendingTurn ? "instant" : "smooth" }); }, [history.length, id, !!pendingTurn, live]);
  useEffect(() => {
    if (!launchRequest || busy || inFlight.current) return;
    setText(launchRequest.prompt);
    if (launchRequest.autoSend && (capabilities.isPending || sessions.isPending)) return;
    if (launchRequest.focusDay) useAssistantBridgeStore.getState().syncContext({ focusedDay: launchRequest.focusDay });
    useAssistantBridgeStore.getState().consumeLaunch(launchRequest.id);
    if (launchRequest.autoSend && enabled) void send(launchRequest.prompt);
  }, [launchRequest, busy, enabled, capabilities.isPending, sessions.isPending]);
  async function newSession() {
    if (busy || recording) return;
    try { const session = await turns.create.mutateAsync(); if (mounted.current) { setSelectedId(session.id); setDeleting(false); } }
    catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
  }
  async function send(value = text) {
    if (!enabled || busy || inFlight.current || recording || !value.trim() && !attachments.length) return;
    inFlight.current = true;
    const pending = { text: value, attachments }, controller = new AbortController(); activeTurn.current = controller;
    const context = { ...useAssistantBridgeStore.getState().uiContext };
    setError(""); setNeedsHistoryCheck(false); setLive(emptyStream()); setPendingTurn(pending); setText(""); setAttachments([]);
    try {
      let sessionId = id;
      if (!sessionId) { const session = await turns.create.mutateAsync(); sessionId = session.id; if (!mounted.current) return; setSelectedId(sessionId); }
      controller.signal.throwIfAborted();
      const result = await turns.stream.mutateAsync({ id: sessionId, body: { text: value.trim(), attachments: attachments.map(({ kind, mimeType, dataBase64 }) => ({ kind, mimeType, dataBase64 })), clientNow: new Date().toISOString(), timezone, ...(Object.keys(context).length ? { uiContext: context } : {}) }, signal: controller.signal, onEvent: receiveEvent });
      if (mounted.current && attachments.length) setSentMedia(previous => ({ ...previous, [result.userMessage.id]: attachments }));
    } catch (cause) { if (mounted.current) { setText(pending.text); setAttachments(pending.attachments); setNeedsHistoryCheck(true); setError(controller.signal.aborted ? "已停止生成。请刷新历史核对本轮状态后继续。" : `${errorMessage(cause)}。如消息已送达，可刷新历史核对后继续。`); } }
    finally { inFlight.current = false; if (activeTurn.current === controller) activeTurn.current = null; if (mounted.current) { setPendingTurn(undefined); setLive(emptyStream()); } }
  }
  function receiveEvent(event: AssistantStreamEvent) {
    if (!mounted.current || activeTurn.current?.signal.aborted) return;
    setLive(previous => {
      switch (event.type) {
        case "transcript": return { ...previous, transcript: event.payload.text ?? "" };
        case "delta": return { ...previous, content: previous.content + (event.payload.content ?? "") };
        case "tool_start": return { ...previous, tools: [...previous.tools, { name: event.payload.name!, label: event.payload.label! }] };
        case "tool_done": {
          const trace = event.payload.trace!;
          const running = previous.tools.findIndex(tool => tool.name === trace.name && !tool.trace);
          return { ...previous, tools: running < 0 ? [...previous.tools, { name: trace.name, label: toolLabels[trace.name] ?? trace.name, trace }] : previous.tools.map((tool, index) => index === running ? { ...tool, trace } : tool) };
        }
        default: return previous;
      }
    });
  }
  async function addImages(files: File[]) {
    if (!enabled || !capabilities.data?.supportsImage || busy || recording) return;
    if (files.length + attachments.length > 3) { setError("最多添加 3 个附件"); return; }
    setMediaBusy(true); setError("");
    try { const prepared = await Promise.all(files.map(imageAttachment)); if (mounted.current) setAttachments(previous => [...previous, ...prepared]); }
    catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
    finally { if (mounted.current) setMediaBusy(false); }
  }
  function paste(event: ClipboardEvent) {
    const files = Array.from(event.clipboardData.items ?? []).filter(item => item.kind === "file").map(item => item.getAsFile()).filter((file): file is File => !!file);
    if (files.length) { event.preventDefault(); void addImages(files); }
  }
  function drop(event: DragEvent) { event.preventDefault(); dragDepth.current = 0; setDragging(false); void addImages(Array.from(event.dataTransfer.files).filter(file => file.type.startsWith("image/"))); }
  async function record() {
    if (microphone.current) { microphone.current.stop(); return; }
    if (!enabled || !capabilities.data?.supportsAudio || !capabilities.data.supportedAudioMimeTypes?.includes("audio/wav") || attachments.length >= 3 || busy) return;
    const attempt = ++mediaEpoch.current; setMediaBusy(true); setError("");
    try {
      const session = await startRecording();
      if (!mounted.current || attempt !== mediaEpoch.current) { session.result.catch(() => {}); session.cancel(); return; }
      microphone.current = session; setRecording(true); setSeconds(0); setMediaBusy(false);
      const blob = await session.result, dataBase64 = await blobBase64(blob);
      if (mounted.current && attempt === mediaEpoch.current) setAttachments(previous => [...previous, { kind: "audio", mimeType: "audio/wav", dataBase64, durationSeconds: Math.max(1, (blob.size - 44) / 32000) }]);
    } catch (cause) { if (mounted.current && attempt === mediaEpoch.current) setError(errorMessage(cause)); }
    finally { if (mounted.current && attempt === mediaEpoch.current) { microphone.current = null; setRecording(false); setMediaBusy(false); } }
  }
  function close() { if (text.trim() || attachments.length || recording || mediaBusy || pendingTurn) setDiscard(true); else onClose(); }
  function renderMessage(message: Message) {
    return <article className="assistant-message" data-role={message.role} key={message.id}>
      <header><strong>{message.role === "user" ? "你" : "调度助手"}</strong><time dateTime={message.createdAt}>{new Intl.DateTimeFormat("zh-CN", { hour: "2-digit", minute: "2-digit", timeZone: timezone }).format(new Date(message.createdAt))}</time></header>
      {message.content && (message.role === "assistant" ? <AssistantMarkdown text={message.content} /> : <p className="assistant-message-content">{message.content}</p>)}
      {sentMedia[message.id] && <AttachmentPreviews attachments={sentMedia[message.id]} />}
      {message.attachmentsMeta?.length > 0 && <div className="assistant-attachment-tags">{message.attachmentsMeta.map((attachment, index) => <span key={index}>{attachment.kind === "image" ? "图片" : "语音"} · {Math.ceil(attachment.sizeBytes / 1024)} KB</span>)}</div>}
      {message.transcript && <p className="assistant-muted">语音转写：{message.transcript}</p>}
      {message.toolTraces?.length > 0 && <details className="assistant-traces"><summary>{message.toolTraces.map(trace => toolLabels[trace.name] ?? trace.name).join(" · ")}</summary><ul>{message.toolTraces.map((trace, index) => <li key={index}>{toolLabels[trace.name] ?? trace.name} · {trace.durationMs} ms · {trace.ok ? trace.summary : `未完成：${trace.summary}`}</li>)}</ul></details>}
      {!!message.actionProposals?.length && <ProposalGroup proposals={message.actionProposals} sessionId={id} messageId={message.id} timezone={timezone} reviewedAt={message.createdAt} onAskRefresh={value => { setText(value); }} />}
    </article>;
  }
  if (legacy) return <AICaptureModal open onOpenChange={next => { if (!next) onClose(); }} />;
  return <>
    <AssistantSurface onClose={close} footer={<div className="assistant-actions"><Button variant="ghost" size="sm" disabled={busy || recording} onClick={() => { onClose(); navigate("/calendar?new=1"); }}>手动新建日程</Button><span className="assistant-muted">变更需你确认</span></div>}>
      <div className="assistant-toolbar"><div className="assistant-session-controls"><select aria-label="选择对话" value={id} disabled={busy || recording} onChange={event => { setSelectedId(event.target.value); setDeleting(false); setSentMedia({}); }}><option value="" disabled>新对话</option>{sessions.data?.items?.map(session => <option key={session.id} value={session.id}>{session.title}</option>)}</select><Button variant="ghost" size="icon" aria-label="新建对话" title="新建对话" disabled={busy || recording} onClick={() => void newSession()}><Plus size={17} /></Button><Button variant="ghost" size="icon" aria-label="删除当前对话" disabled={!id || busy || recording} onClick={() => setDeleting(true)}><Trash2 size={16} /></Button></div><div className="assistant-toolbar-options"><Button variant="ghost" className="assistant-model-pill" aria-label="AI API 设置" title="点击切换模型或管理 API" disabled={busy || recording} onClick={() => setSettings(true)}><i data-ready={enabled} aria-hidden="true" /><span>{capabilities.data?.configSource === "user_profile" ? capabilities.data.activeProfileName : capabilities.data?.configSource === "system_default" ? "系统默认" : "未配置 API"}</span></Button><div className="assistant-more"><Button variant="ghost" size="icon" aria-label="更多操作" aria-expanded={more} aria-controls="assistant-more-menu" onClick={() => setMore(value => !value)}><MoreHorizontal size={18} /></Button>{more && <div id="assistant-more-menu" className="assistant-more-menu"><Button variant="ghost" size="sm" disabled={busy || recording} onClick={() => { setLegacy(true); setMore(false); }}>单次快录</Button><Button variant="ghost" size="sm" onClick={() => { void messages.refetch(); void sessions.refetch(); setMore(false); }}>刷新对话</Button></div>}</div></div></div>
      {deleting && <div className="assistant-actions"><span>删除此对话及历史？</span><Button variant="danger" size="sm" disabled={busy} onClick={() => turns.remove.mutate(id, { onSuccess: () => { setSelectedId(undefined); setDeleting(false); }, onError: cause => setError(errorMessage(cause)) })}>确认删除对话</Button><Button variant="ghost" size="sm" onClick={() => setDeleting(false)}>保留</Button></div>}
      <div className="assistant-conversation" role="log" aria-label="调度对话" aria-live="polite">
        {(messages.isPending && !!id || sessions.isPending) && <p role="status" className="assistant-muted">正在读取对话…</p>}
        {(messages.isError || sessions.isError) && <div><p role="alert" className="assistant-error">{errorMessage(messages.error ?? sessions.error)}</p><Button variant="outline" onClick={() => { void messages.refetch(); void sessions.refetch(); }}>刷新历史</Button></div>}
        {!history.length && !pendingTurn && !sessions.isPending && !messages.isFetching && <div className="assistant-empty"><h2>把接下来的安排，聊清楚。</h2><p>告诉我你的计划或突发情况。我会查看真实日程和已保存的精力信息，把可执行的调整留给你确认。</p><div className="assistant-chips">{quickQuestions.map(question => <Button variant="outline" key={question} disabled={!enabled || busy} onClick={() => void send(question)}>{question}</Button>)}</div></div>}
        {history.map(renderMessage)}
        {pendingTurn && <><article className="assistant-message" data-role="user" data-pending="true"><header><strong>你</strong><span>发送中</span></header>{pendingTurn.text && <p className="assistant-message-content">{pendingTurn.text}</p>}{pendingTurn.attachments.length > 0 && <AttachmentPreviews attachments={pendingTurn.attachments} />}{live.transcript && <p className="assistant-muted">语音转写：{live.transcript}</p>}</article>
          {live.tools.length > 0 && <ol className="assistant-live-tools" aria-label="实时工具进度">{live.tools.map((tool, index) => <li key={index} data-state={tool.trace ? tool.trace.ok ? "done" : "failed" : "running"}>{tool.trace ? tool.trace.ok ? <Check size={13} aria-hidden="true" /> : <X size={13} aria-hidden="true" /> : <Circle size={11} aria-hidden="true" />}<span>{tool.trace ? `${toolLabels[tool.name] ?? tool.name} · ${tool.trace.durationMs} ms${tool.trace.ok ? "" : " · 未完成"}` : tool.label}</span></li>)}</ol>}
          {live.content ? <article className="assistant-message assistant-live-message" data-role="assistant" data-pending="true"><header><strong>调度助手</strong><span>生成中</span></header><AssistantMarkdown text={live.content} /></article> : <div className="assistant-thinking" role="status"><span className="assistant-thinking-dots" aria-hidden="true"><i /><i /><i /></span><p>{live.tools.length ? "正在整理回复…" : "正在查阅日程与精力数据…"}</p></div>}
        </>}
        <div ref={bottom} />
      </div>
      <div className={`assistant-composer ${dragging ? "is-dragging" : ""}`} onDragOver={event => event.preventDefault()} onDragEnter={event => { event.preventDefault(); if (enabled && capabilities.data?.supportsImage && !busy && Array.from(event.dataTransfer.types).includes("Files")) { dragDepth.current++; setDragging(true); } }} onDragLeave={event => { event.preventDefault(); dragDepth.current = Math.max(0, dragDepth.current - 1); if (!dragDepth.current) setDragging(false); }} onDrop={drop}>
        {dragging && <div className="assistant-drop-hint" role="status">松手添加图片到对话</div>}
        {capabilities.isPending && <p role="status" className="assistant-muted">正在读取模型能力…</p>}
        {capabilities.isError && <div><p className="assistant-error">{errorMessage(capabilities.error)}</p><Button variant="outline" onClick={() => void capabilities.refetch()}>重新读取模型能力</Button></div>}
        {capabilities.data && !enabled && <div className="assistant-actions"><p className="assistant-muted">尚未配置 AI，请添加个人 API 或使用手动日程。</p><Button variant="outline" onClick={() => setSettings(true)}>配置 AI API</Button></div>}
        {contextLabel && <div className="assistant-context-chip"><span title={contextLabel}>上下文：{contextLabel}</span><Button variant="ghost" size="icon" aria-label="清除当前上下文" disabled={!!pendingTurn} onClick={() => useAssistantBridgeStore.getState().clearContext()}><X size={14} /></Button></div>}
        <label className="sr-only" htmlFor="assistant-message-input">给调度助手的消息</label><textarea id="assistant-message-input" value={text} maxLength={12000} disabled={busy || recording} placeholder="想做什么？也可以粘贴截图，或添加一段语音。" onPaste={paste} onChange={event => setText(event.target.value)} onKeyDown={event => { if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) { event.preventDefault(); void send(); } }} />
        {attachments.length > 0 && <AttachmentPreviews attachments={attachments} disabled={busy || recording} onRemove={index => setAttachments(current => current.filter((_, i) => i !== index))} />}
        {recording && <div className="assistant-recording" role="status"><i aria-hidden="true" /><strong>正在录音</strong><span>{60 - seconds} 秒后自动停止</span></div>}
        <div className="assistant-actions assistant-input-actions"><div className="assistant-actions"><input ref={fileInput} hidden type="file" accept="image/jpeg,image/png,image/webp" multiple onChange={event => { void addImages(Array.from(event.target.files ?? [])); event.target.value = ""; }} /><Button variant="ghost" size="sm" disabled={!enabled || !capabilities.data?.supportsImage || busy || recording} onClick={() => fileInput.current?.click()}><SemanticIcon name="image" />选图</Button><Button variant="ghost" size="sm" disabled={!enabled || !capabilities.data?.supportsAudio || !capabilities.data.supportedAudioMimeTypes?.includes("audio/wav") || busy} onClick={() => void record()}><SemanticIcon name="mic" />{recording ? `停止 · ${seconds}s / 60s` : "语音"}</Button></div>{pendingTurn ? <Button variant="outline" onClick={() => activeTurn.current?.abort()}><Square size={13} aria-hidden="true" />停止生成</Button> : <Button variant="secondary" disabled={!enabled || busy || recording || !text.trim() && !attachments.length} onClick={() => void send()}>发送</Button>}</div>
        {error && <p role="alert" className="assistant-error">{error}</p>}
        {needsHistoryCheck && <Button variant="outline" size="sm" onClick={() => { void messages.refetch(); void sessions.refetch(); }}>刷新历史核对</Button>}
        <p className="assistant-muted assistant-privacy">附件发给当前模型用于本轮理解；服务端仅保存附件类型、大小和文字对话。</p>
      </div>
    </AssistantSurface>
    <AIProviderDialog open={settings} onClose={() => setSettings(false)} />
    <Dialog open={discard} onOpenChange={setDiscard} title="关闭当前对话面板？" description={pendingTurn ? "消息正在发送。关闭将中断本次等待，已保存的对话可稍后刷新查看。" : "已发送的对话会保留，当前输入和附件将清除。"}><div className="assistant-actions"><Button variant="outline" onClick={() => setDiscard(false)}>继续编辑</Button><Button variant="danger" onClick={() => { microphone.current?.cancel(); onClose(); }}>放弃并关闭</Button></div></Dialog>
  </>;
}
