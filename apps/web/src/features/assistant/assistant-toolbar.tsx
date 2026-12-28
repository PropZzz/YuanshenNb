import { useEffect, useRef, useState } from "react";
import { Check, Pencil, Plus, Trash2, RefreshCw } from "lucide-react";
import type { ApiComponents } from "@/api/client";
import { errorMessage } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { AssistantPopover } from "./assistant-popover";
import { useAIProviders, useProviderCommand, useRenameAssistantSession } from "./queries";
import { relativeSessionTime } from "./experience";

export function AssistantToolbar({ deviceModel, id, sessions, capabilities, timezone, busy, onSelect, onNew, onDelete, onSettings, onRefresh }: {
  deviceModel?:string; id: string; sessions: ApiComponents["AssistantSessionDTO"][]; capabilities?: ApiComponents["AICaptureCapabilitiesResponse"]; timezone: string; busy: boolean;
  onSelect: (id: string) => void; onNew: () => void; onDelete: (id: string) => void; onSettings: () => void; onRefresh: () => void;
}) {
  const providers = useAIProviders(), command = useProviderCommand(), rename = useRenameAssistantSession();
  const [editing, setEditing] = useState<string>(), [title, setTitle] = useState(""), [error, setError] = useState("");
  const sessionButtons = useRef(new Map<string, HTMLButtonElement>()), renameFocus = useRef<string | undefined>(undefined);
  useEffect(() => {
    if (editing || !renameFocus.current) return;
    sessionButtons.current.get(renameFocus.current)?.focus(); renameFocus.current = undefined;
  }, [editing]);
  const selected = sessions.find(session => session.id === id);
  const modelName = capabilities?.configSource === "user_profile" ? capabilities.activeProfileName : capabilities?.configSource === "system_default" ? "系统默认" : "未连接 AI";
  return <>
    <div className="assistant-toolbar">
      <div className="assistant-session-controls">
        <AssistantPopover label="选择对话" disabled={busy} align="left" trigger={<><span className="assistant-session-title">{selected?.title ?? "新对话"}</span></>}>{close => <>
          {sessions.length === 0 && <p className="assistant-muted">还没有对话，先说说你的安排。</p>}
          {sessions.map(session => <div key={session.id} className="assistant-session-row">
            {editing === session.id ? <form onSubmit={event => { event.preventDefault(); if (!title.trim() || Array.from(title.trim()).length > 100) return; rename.mutate({ id: session.id, title: title.trim() }, { onSuccess: () => { renameFocus.current = session.id; setEditing(undefined); setError(""); }, onError: cause => setError(errorMessage(cause)) }); }}>
              <input aria-label="对话标题" autoFocus value={title} onChange={event => setTitle(event.target.value)} disabled={rename.isPending} />
              <Button size="sm" variant="outline" type="submit" disabled={rename.isPending || !title.trim() || Array.from(title.trim()).length > 100}>保存标题</Button>
              <Button size="sm" variant="ghost" onClick={() => { renameFocus.current = session.id; setEditing(undefined); }}>取消</Button>
            </form> : <>
              <Button ref={node => { if (node) sessionButtons.current.set(session.id, node); else sessionButtons.current.delete(session.id); }} variant="ghost" role="menuitemradio" aria-checked={session.id === id} onClick={() => { onSelect(session.id); close(); }}><span><strong>{session.title}</strong><small>{relativeSessionTime(session.updatedAt, timezone)}</small></span>{session.id === id && <Check size={14} />}</Button>
              <Button variant="ghost" size="icon" aria-label={`重命名 ${session.title}`} onClick={() => { setEditing(session.id); setTitle(session.title); setError(""); }}><Pencil size={14} /></Button>
              <Button variant="ghost" size="icon" aria-label={`删除 ${session.title}`} onClick={() => { onDelete(session.id); close(); }}><Trash2 size={14} /></Button>
            </>}
          </div>)}
          {error && <p role="alert" className="assistant-error">{error}</p>}
        </>}</AssistantPopover>
        <Button variant="ghost" size="icon" aria-label="新建对话" disabled={busy} onClick={onNew}><Plus size={17} /></Button>
      </div>
      <div className="assistant-toolbar-options">
        {deviceModel ? <Button variant="ghost" size="sm" disabled={busy} onClick={onSettings} title={deviceModel}>偏好设置</Button> : <AssistantPopover label="AI API 设置" className="assistant-model-menu" disabled={busy || command.isPending} trigger={<><i data-ready={capabilities?.enabled} aria-hidden="true" /><span>{modelName}</span></>}>{close => <>
          {providers.isPending && <p role="status" className="assistant-muted">正在读取模型…</p>}
          {providers.isError && <><p role="alert" className="assistant-error">模型列表暂时没加载出来</p><Button role="menuitem" variant="ghost" onClick={() => void providers.refetch()}>重新读取模型</Button></>}
          {providers.data?.items.map(provider => <Button key={provider.id} variant="ghost" role="menuitemradio" aria-checked={provider.isActive} onClick={() => command.mutate({ kind: "activate", id: provider.id }, { onSuccess: close })}><span>{provider.name}<small>{provider.supportsVision && "图文 "}{(provider.supportsAudio || !!provider.asrApiKeyMask) && "语音"}{!provider.supportsVision && !provider.supportsAudio && !provider.asrApiKeyMask && "文本"}</small></span>{provider.isActive && <Check size={14} />}</Button>)}
          <Button variant="ghost" role="menuitemradio" aria-checked={providers.data?.configSource === "system_default"} disabled={!providers.data?.systemDefaultAvailable} onClick={() => command.mutate({ kind: "system" }, { onSuccess: close })}><span>系统默认{providers.data && !providers.data.systemDefaultAvailable && <small>暂未提供</small>}</span>{providers.data?.configSource === "system_default" && <Check size={14} />}</Button>
          {command.error && <p role="alert" className="assistant-error">{errorMessage(command.error)}</p>}
          <Button role="menuitem" variant="ghost" className="assistant-menu-manage" onClick={() => { close(); onSettings(); }}>管理全部 API 与习惯设置…</Button>
        </>}</AssistantPopover>}
        <Button variant="ghost" size="icon" aria-label="刷新对话" disabled={busy} onClick={onRefresh}><RefreshCw size={15} /></Button>
      </div>
    </div>
  </>;
}
