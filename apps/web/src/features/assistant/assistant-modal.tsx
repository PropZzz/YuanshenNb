import { useEffect, useRef, useState, type ClipboardEvent, type DragEvent } from "react";
import { useNavigate } from "react-router-dom";
import { useQueryClient } from "@tanstack/react-query";
import { errorMessage } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { Info, Plus, Square, X } from "lucide-react";
import { useAuthStore } from "@/stores/auth-store";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import type { ApiComponents } from "@/api/client";
import { blobBase64, imageAttachment, startRecording, type RecordingSession } from "@/features/capture/media-utils";
import { useCaptureCapabilities } from "@/features/capture/queries";
import { AICaptureModal } from "@/features/capture/ai-capture-modal";
import { useAssistantMessages, useAssistantSessions, useAssistantTurns, useAssistantPreferences, type Message } from "./queries";
import { AIProviderDialog } from "./provider-center";
import { ProposalGroup } from "./proposal-group";
import { AssistantSurface } from "./assistant-surface";
import { AssistantMarkdown } from "./assistant-markdown";
import { AttachmentPreviews, type AssistantMedia } from "./attachment-preview";
import type { AssistantStreamEvent } from "./assistant-stream";
import { AssistantToolbar } from "./assistant-toolbar";
import { AssistantPopover } from "./assistant-popover";
import { QuickProviderSetup } from "./quick-provider-setup";
import { assistantFailure } from "./experience";
import { ConnectionMode, DirectPanel, localChat } from "./direct-panel";
import "./assistant.css";

const quickQuestions = ["看看我今天精力适合做什么", "把高优微任务排进今天精力高峰", "复盘我最近 7 天专注与排程表现", "今天突发任务，帮我重排"];
const toolLabels: Record<string, string> = { list_schedules: "查询日程", get_energy_context: "查看精力", list_workspaces: "读取团队", find_team_golden_windows: "寻找团队空档", compute_rescue_options: "计算救援方案", propose_actions: "生成待确认提案", list_planning_backlog: "读取目标与微任务", get_review_summary: "读取复盘统计" };
type LiveTool = { name: string; label: string; trace?: ApiComponents["AssistantToolTrace"] };
const emptyStream = () => ({ transcript: "", content: "", tools: [] as LiveTool[] });

export function AssistantModal({ open, onOpenChange, returnFocusTo }: { open: boolean; onOpenChange: (open: boolean) => void; returnFocusTo?: HTMLElement | null }) {
  const user = useAuthStore(state => state.user), epoch = useAuthStore(state => state.sessionEpoch);
  if (!open || !user) return null;
  return <ChatMode key={`${user.id}:${epoch}`} timezone={user.timezone} onClose={() => onOpenChange(false)} returnFocusTo={returnFocusTo} />;
}
type WorkspaceProps = { timezone:string; onClose:()=>void; returnFocusTo?:HTMLElement|null };
function ChatMode({timezone,onClose,returnFocusTo}:WorkspaceProps) {
  const [direct,setDirect]=useState(localChat.direct);
  const change=(v:boolean)=>{localChat.direct=v;setDirect(v);};
  const [scheduling,setScheduling]=useState(localChat.scheduling);
  function schedule(value:boolean){localChat.scheduling=value;setScheduling(value);}
  if(direct&&!scheduling)return <DirectPanel schedule={()=>schedule(true)} session={localChat} change={change} onClose={onClose} returnFocusTo={returnFocusTo}/>;
  return <AssistantWorkspace direct={direct} back={()=>schedule(false)} change={change} timezone={timezone} onClose={onClose} returnFocusTo={returnFocusTo} />;
}
function AssistantWorkspace({ timezone, onClose, returnFocusTo,change,direct,back }: WorkspaceProps & {direct:boolean;back:()=>void;change:(v:boolean)=>void}) {
  const navigate = useNavigate(), remote = useCaptureCapabilities(), sessions = useAssistantSessions(), turns = useAssistantTurns(), preferences = useAssistantPreferences();
  const capabilities = direct ? { ...remote, isPending:false, isError:false, data:{
    enabled:true, supportsText:true, supportsImage:true, supportsAudio:true, supportedAudioMimeTypes:["audio/wav","audio/mpeg"],
    maxAttachments:3,maxImageBytes:4194304,maxAudioBytes:4194304,maxAudioSeconds:60,
    configSource:"none" as const, provider:localChat.config.kind,activeProfileName:localChat.config.model,systemDefaultAvailable:false
  }} : remote;
  const cache = useQueryClient();
  function autoSendAllowed() {
    const auth = useAuthStore.getState();
    const state = cache.getQueryState<ApiComponents["AssistantPreferencesDTO"]>(["assistant", auth.user?.id, auth.sessionEpoch, "preferences"]);
    // Invalidation retains old data: never use that cached opt-in while a remote change is unresolved.
    return state?.status === "success" && state.fetchStatus === "idle" && !state.isInvalidated && state.data?.voiceAutoSend === true;
  }
  const [selectedId, setSelectedId] = useState<string>(), [text, setText] = useState(""), [attachments, setAttachments] = useState<AssistantMedia[]>([]);
  const [error, setError] = useState(""), [settings, setSettings] = useState(false), [discard, setDiscard] = useState(false), [deleting, setDeleting] = useState<string>();
  const [legacy, setLegacy] = useState(false);
  const [dragging, setDragging] = useState(false);
  const [recovery, setRecovery] = useState<"retry" | "settings" | "history">("history"), [autoTurn, setAutoTurn] = useState<{ text: string; attachments: AssistantMedia[]; sessionId: string }>();
  const [pendingTurn, setPendingTurn] = useState<{ text: string; attachments: AssistantMedia[] }>();
  const [live, setLive] = useState(emptyStream), [needsHistoryCheck, setNeedsHistoryCheck] = useState(false);
  const [sentMedia, setSentMedia] = useState<Record<string, AssistantMedia[]>>({});
  const [recording, setRecording] = useState(false), [mediaBusy, setMediaBusy] = useState(false), [seconds, setSeconds] = useState(0);
  const id = selectedId ?? sessions.data?.items?.[0]?.id ?? "", messages = useAssistantMessages(id);
  const microphone = useRef<RecordingSession | null>(null), fileInput = useRef<HTMLInputElement>(null), mounted = useRef(true), mediaEpoch = useRef(0), input = useRef<HTMLTextAreaElement>(null), bottom = useRef<HTMLDivElement>(null);
  const inFlight = useRef(false), dragDepth = useRef(0), activeTurn = useRef<AbortController | null>(null);
  const uiContext = useAssistantBridgeStore(state => state.uiContext), launchRequest = useAssistantBridgeStore(state => state.launchRequest);
  const busy = !!pendingTurn || turns.stream.isPending || turns.send.isPending || turns.create.isPending || turns.remove.isPending || mediaBusy, enabled = capabilities.data?.enabled === true;
  const history = messages.data?.items ?? [];
  const recordingContext = useRef({ id, sessionIds: sessions.data?.items.map(session => session.id), autoSend: preferences.data?.voiceAutoSend === true });
  recordingContext.current = { id, sessionIds: sessions.data?.items.map(session => session.id), autoSend: preferences.data?.voiceAutoSend === true };
  useEffect(() => { if (!input.current) return; input.current.style.height = "44px"; input.current.style.height = `${Math.max(44, Math.min(128, input.current.scrollHeight))}px`; }, [text]);
  useEffect(() => {
    if (!autoTurn || busy || recording || inFlight.current) return;
    if (autoTurn.sessionId !== id || id && !recordingContext.current.sessionIds?.includes(id)) { setAutoTurn(undefined); setError("原对话已发生变化，语音已保留，请选择对话后再发送。"); return; }
    if (!recordingContext.current.autoSend || !autoSendAllowed()) { setAutoTurn(undefined); return; }
    if (!enabled) { setAutoTurn(undefined); return; }
    void send(autoTurn.text, autoTurn.attachments);
  }, [autoTurn, busy, recording, enabled, id, sessions.data, preferences.data, preferences.isFetching, preferences.status]);
  useEffect(() => {
    if (busy || recording || !sessions.isSuccess || sessions.isFetching) return;
    const items = sessions.data.items;
    // Keep an explicit selection so another device's newer session cannot move
    // the composer or in-flight reply to a different conversation.
    if (!selectedId || !items.some(session => session.id === selectedId)) setSelectedId(items[0]?.id);
  }, [busy, recording, sessions.isSuccess, sessions.isFetching, sessions.data, selectedId]);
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
    try { const session = await turns.create.mutateAsync(); if (mounted.current) { setSelectedId(session.id); setDeleting(undefined); } }
    catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
  }
  async function send(value = text, media = attachments) {
    if (!enabled || busy || inFlight.current || recording || !value.trim() && !media.length) return;
    inFlight.current = true;
    setAutoTurn(undefined);
    const pending = { text: value, attachments: media }, controller = new AbortController(); activeTurn.current = controller;
    const context = { ...useAssistantBridgeStore.getState().uiContext };
    setError(""); setNeedsHistoryCheck(false); setLive(emptyStream()); setPendingTurn(pending); setText(""); setAttachments([]);
    try {
      let sessionId = id;
      if (!sessionId) { const session = await turns.create.mutateAsync(); sessionId = session.id; if (!mounted.current) return; setSelectedId(sessionId); }
      controller.signal.throwIfAborted();
      const result = await turns.stream.mutateAsync({ device:direct, id: sessionId, body: { text: value.trim(), attachments: media.map(({ kind, mimeType, dataBase64 }) => ({ kind, mimeType, dataBase64 })), clientNow: new Date().toISOString(), timezone, ...(Object.keys(context).length ? { uiContext: context } : {}) }, signal: controller.signal, onEvent: receiveEvent });
      if (mounted.current && media.length) setSentMedia(previous => ({ ...previous, [result.userMessage.id]: media }));
    } catch (cause) { if (mounted.current) { setText(pending.text); setAttachments(pending.attachments); setNeedsHistoryCheck(true); const failure = assistantFailure(cause); setRecovery(controller.signal.aborted ? "history" : direct && failure.action==="settings" ? "retry" : failure.action); setError(controller.signal.aborted ? "已停止生成。请刷新历史核对本轮状态后继续。" : failure.message); } }
    finally { inFlight.current = false; if (activeTurn.current === controller) activeTurn.current = null; if (mounted.current) { setPendingTurn(undefined); setLive(emptyStream()); } }
  }
  function receiveEvent(event: AssistantStreamEvent) {
    if (!mounted.current || activeTurn.current?.signal.aborted) return;
    setLive(previous => {
      switch (event.type) {
        case "transcript": return { ...previous, transcript: event.payload.text ?? "" };
        case "delta": return { ...previous, content: previous.content + (event.payload.content ?? "") };
        case "tool_start": return { ...previous, content: "", tools: [...previous.tools, { name: event.payload.name!, label: event.payload.label! }] };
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
    const attempt = ++mediaEpoch.current, recordingSessionId = id; setMediaBusy(true); setError("");
    try {
      const session = await startRecording();
      if (!mounted.current || attempt !== mediaEpoch.current) { session.result.catch(() => {}); session.cancel(); return; }
      microphone.current = session; setRecording(true); setSeconds(0); setMediaBusy(false);
      const blob = await session.result, dataBase64 = await blobBase64(blob);
      if (mounted.current && attempt === mediaEpoch.current) {
        const media: AssistantMedia[] = [...attachments, { kind: "audio", mimeType: "audio/wav", dataBase64, durationSeconds: Math.max(1, (blob.size - 44) / 32000) }];
        setAttachments(media);
        const context = recordingContext.current;
        if (context.id !== recordingSessionId || recordingSessionId && !context.sessionIds?.includes(recordingSessionId)) setError("原对话已发生变化，语音已保留，请选择对话后再发送。");
        else if (context.autoSend && autoSendAllowed()) setAutoTurn({ text, attachments: media, sessionId: recordingSessionId });
      }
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
      {!!message.actionProposals?.length && <ProposalGroup proposals={message.actionProposals} sessionId={id} messageId={message.id} timezone={timezone} reviewedAt={message.createdAt} onAskRefresh={value => { setText(value); }} />}
      {message.toolTraces?.length > 0 && <details className="assistant-traces"><summary>{message.toolTraces.map(trace => toolLabels[trace.name] ?? trace.name).join(" · ")}</summary><ul>{message.toolTraces.map((trace, index) => <li key={index}>{toolLabels[trace.name] ?? trace.name} · {trace.durationMs} ms · {trace.ok ? trace.summary : `未完成：${trace.summary}`}</li>)}</ul></details>}
    </article>;
  }
  if (legacy) return <AICaptureModal open onOpenChange={next => { if (!next) onClose(); }} />;
  return <>
    <AssistantSurface onClose={close} returnFocusTo={returnFocusTo}>
      {direct && <div className="assistant-actions"><strong>{localChat.config.model.slice(0,18)} · 对话同步到时序</strong><Button size="sm" variant="ghost" disabled={busy||recording||!!text.trim()||!!attachments.length} onClick={back}>返回直连设置</Button></div>}
      <ConnectionMode direct={direct} disabled={busy||recording||!!text.trim()||!!attachments.length} change={change}/>
      <AssistantToolbar deviceModel={direct?localChat.config.model:undefined} id={id} sessions={sessions.data?.items ?? []} capabilities={capabilities.data} timezone={timezone} busy={busy || recording} onNew={() => void newSession()} onSelect={value => { setSelectedId(value); setDeleting(undefined); setSentMedia({}); setAutoTurn(undefined); }} onDelete={setDeleting} onSettings={() => setSettings(true)} onRefresh={() => { void messages.refetch(); void sessions.refetch(); }} />
      {deleting && <div className="assistant-actions"><span>删除“{sessions.data?.items.find(session => session.id === deleting)?.title ?? "此对话"}”及历史？</span><Button variant="danger" size="sm" disabled={busy} onClick={() => turns.remove.mutate(deleting, { onSuccess: () => { if (deleting === id) setSelectedId(undefined); setDeleting(undefined); }, onError: cause => setError(errorMessage(cause)) })}>确认删除对话</Button><Button variant="ghost" size="sm" onClick={() => setDeleting(undefined)}>保留</Button></div>}
      <div className="assistant-conversation" role="log" aria-label="调度对话" aria-live="polite">
        {(messages.isPending && !!id || sessions.isPending) && <p role="status" className="assistant-muted">正在读取对话…</p>}
        {(messages.isError || sessions.isError) && <div><p role="alert" className="assistant-error">{errorMessage(messages.error ?? sessions.error)}</p><Button variant="outline" onClick={() => { void messages.refetch(); void sessions.refetch(); }}>刷新历史</Button></div>}
        {enabled && !history.length && !pendingTurn && !sessions.isPending && !messages.isFetching && <div className="assistant-empty"><h2>把接下来的安排，聊清楚。</h2><p>跟我说说接下来的计划，或者直接甩张截图、发段语音。我会结合你的日程和精力状态，帮你理出最顺手的安排。</p>{enabled && <div className="assistant-chips">{quickQuestions.map(question => <Button variant="outline" key={question} disabled={!enabled || busy} onClick={() => void send(question)}>{question}</Button>)}</div>}</div>}
        {capabilities.data && !enabled && !capabilities.isError && <QuickProviderSetup onAdvanced={() => setSettings(true)} />}
        {history.map(renderMessage)}
        {pendingTurn && <><article className="assistant-message" data-role="user" data-pending="true"><header><strong>你</strong><span>发送中</span></header>{pendingTurn.text && <p className="assistant-message-content">{pendingTurn.text}</p>}{pendingTurn.attachments.length > 0 && <AttachmentPreviews attachments={pendingTurn.attachments} />}{live.transcript && <p className="assistant-muted">语音转写：{live.transcript}</p>}</article>
          {live.content ? <article className="assistant-message assistant-live-message" data-role="assistant" data-pending="true"><header><strong>调度助手</strong><span>生成中</span></header><AssistantMarkdown text={live.content} /></article> : null}
          <div className="assistant-thinking" role="status" aria-label="实时工具进度"><span className="assistant-thinking-dots" aria-hidden="true"><i /><i /><i /></span><p>{live.tools.length ? live.tools.at(-1)?.trace ? "正在整理回复…" : live.tools.at(-1)?.label : "正在查阅日程与精力数据…"}</p></div>
        </>}
        <div ref={bottom} />
      </div>
      <div className={`assistant-composer ${dragging ? "is-dragging" : ""}`} onDragOver={event => event.preventDefault()} onDragEnter={event => { event.preventDefault(); if (enabled && capabilities.data?.supportsImage && !busy && Array.from(event.dataTransfer.types).includes("Files")) { dragDepth.current++; setDragging(true); } }} onDragLeave={event => { event.preventDefault(); dragDepth.current = Math.max(0, dragDepth.current - 1); if (!dragDepth.current) setDragging(false); }} onDrop={drop}>
        {dragging && <div className="assistant-drop-hint" role="status">松手添加图片到对话</div>}
        {capabilities.isPending && <p role="status" className="assistant-muted">正在读取模型能力…</p>}
        {capabilities.isError && <div><p className="assistant-error">{errorMessage(capabilities.error)}</p><Button variant="outline" onClick={() => void capabilities.refetch()}>重新读取模型能力</Button></div>}
        {contextLabel && <div className="assistant-context-chip"><span title={contextLabel}>上下文：{contextLabel}</span><Button variant="ghost" size="icon" aria-label="清除当前上下文" disabled={!!pendingTurn} onClick={() => useAssistantBridgeStore.getState().clearContext()}><X size={14} /></Button></div>}
        <label className="sr-only" htmlFor="assistant-message-input">给调度助手的消息</label><textarea ref={input} rows={1} id="assistant-message-input" value={text} maxLength={12000} disabled={busy || recording} placeholder="想做什么？也可以粘贴截图，或添加一段语音。" onPaste={paste} onChange={event => setText(event.target.value)} onKeyDown={event => { if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) { event.preventDefault(); void send(); } }} />
        {attachments.length > 0 && <AttachmentPreviews attachments={attachments} disabled={busy || recording} onRemove={index => setAttachments(current => current.filter((_, i) => i !== index))} />}
        {recording && <div className="assistant-recording" role="status"><i aria-hidden="true" /><strong>正在录音</strong><span>{60 - seconds} 秒后自动停止</span></div>}
        <div className="assistant-actions assistant-input-actions"><div className="assistant-actions"><input ref={fileInput} hidden type="file" accept="image/jpeg,image/png,image/webp" multiple onChange={event => { void addImages(Array.from(event.target.files ?? [])); event.target.value = ""; }} />
          <AssistantPopover label="添加内容" disabled={busy || recording} align="left" preferredSide="top" trigger={<Plus size={19} />}>{closeMenu => <>
            <Button role="menuitem" variant="ghost" disabled={!enabled || !capabilities.data?.supportsImage} onClick={() => { fileInput.current?.click(); closeMenu(); }}><SemanticIcon name="image" />选图</Button>
            <Button role="menuitem" variant="ghost" onClick={() => { closeMenu(); onClose(); navigate("/calendar?new=1"); }}>手动新建日程</Button>
            <Button role="menuitem" variant="ghost" onClick={() => { setLegacy(true); closeMenu(); }}>单次快录</Button>
          </>}</AssistantPopover>
          <Button variant="ghost" size="sm" disabled={!enabled || !capabilities.data?.supportsAudio || !capabilities.data.supportedAudioMimeTypes?.includes("audio/wav") || busy} onClick={() => void record()}><SemanticIcon name="mic" />{recording ? `停止 · ${seconds}s / 60s` : "语音"}</Button>
          {preferences.data?.voiceAutoSend && <span className="assistant-auto-voice" title="录音完成后直接发送到当前对话">说完即发</span>}
          <span className="assistant-privacy-tip" tabIndex={0} role="note" aria-label="隐私说明：附件发给当前模型用于本轮理解；服务端仅保存附件类型、大小和文字对话。变更需你确认。"><Info size={14} aria-hidden="true" /><span role="tooltip">附件用于本轮理解，服务端仅保存附件类型、大小和文字对话。日程变更需你确认。</span></span>
        </div>{pendingTurn ? <Button variant="outline" onClick={() => activeTurn.current?.abort()}><Square size={13} aria-hidden="true" />停止生成</Button> : <Button variant="secondary" disabled={!enabled || busy || recording || !text.trim() && !attachments.length} onClick={() => void send()}>发送</Button>}</div>
        {error && <div className="assistant-recovery"><p role="alert" className="assistant-error">{error}</p>{recovery === "retry" && <Button variant="outline" size="sm" disabled={busy || recording} onClick={() => void send()}>重试这一句</Button>}{recovery === "settings" && <Button variant="outline" size="sm" onClick={() => setSettings(true)}>检查 API 配置</Button>}</div>}
        {needsHistoryCheck && <Button variant="ghost" size="sm" onClick={() => { void messages.refetch(); void sessions.refetch(); }}>刷新历史核对</Button>}
      </div>
    </AssistantSurface>
    <AIProviderDialog open={settings} onClose={() => setSettings(false)} />
    <Dialog open={discard} onOpenChange={setDiscard} title="关闭当前对话面板？" description={pendingTurn ? "消息正在发送。关闭将中断本次等待，已保存的对话可稍后刷新查看。" : "已发送的对话会保留，当前输入和附件将清除。"}><div className="assistant-actions"><Button variant="outline" onClick={() => setDiscard(false)}>继续编辑</Button><Button variant="danger" onClick={() => { microphone.current?.cancel(); onClose(); }}>放弃并关闭</Button></div></Dialog>
  </>;
}
