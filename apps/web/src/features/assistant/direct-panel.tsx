import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/select";
import { useAuthStore } from "@/stores/auth-store";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { AssistantSurface } from "./assistant-surface";
import { directReply, school, type DirectConfig, type Turn } from "./direct-chat";

export function newLocalChat(){
  return {scheduling:false,direct:false, config:{...school}, history:[] as Turn[], draft:"", active:undefined as AbortController|undefined};
}
// Memory only, separate from query caches, server drafts and browser storage.
export let localChat=newLocalChat();
useAuthStore.subscribe((next,prev)=>{
  if(next.sessionEpoch!==prev.sessionEpoch || next.user?.id!==prev.user?.id){
    localChat.active?.abort();
    localChat=newLocalChat();
  }
});

export function ConnectionMode({direct,disabled,change}:{direct:boolean;disabled:boolean;change:(value:boolean)=>void}){
  return <div className="chat-mode" role="group" aria-label="助手连接方式">
    {["服务器","本机直连"].map((label,i)=><button type="button" key={label} aria-pressed={direct===!!i} disabled={disabled} onClick={()=>change(!!i)}>{label}</button>)}
  </div>;
}

export function DirectPanel({session,change,onClose,returnFocusTo,schedule}:{schedule:()=>void;session:ReturnType<typeof newLocalChat>;change:(v:boolean)=>void;onClose:()=>void;returnFocusTo?:HTMLElement|null}){
  const [config,setConfig]=useState(session.config),[draft,setDraft]=useState(session.draft);
  const [history,setHistory]=useState(session.history),[partial,setPartial]=useState("");
  const [busy,setBusy]=useState(false),[error,setError]=useState(""),[editing,setEditing]=useState(!config.key);
  const log=useRef<HTMLDivElement>(null);
  const launch=useAssistantBridgeStore(s=>s.launchRequest);
  function edit(text:string){session.draft=text;setDraft(text);}
  useEffect(()=>{
    if(launch){if(!session.draft)edit(launch.prompt);useAssistantBridgeStore.getState().consumeLaunch(launch.id);}
  },[launch]);
  useEffect(()=>()=>session.active?.abort(),[session]);
  useEffect(()=>{if(log.current)log.current.scrollTop=log.current.scrollHeight;},[partial,history,busy]);
  function reset(next:DirectConfig){
    session.config=next; setConfig(next); setError("");
    if(next.base!==config.base || next.kind!==config.kind || next.model!==config.model || next.key!==config.key){
      session.history=[]; setHistory([]); setPartial("");
    }
  }
  async function send(test=false){
    if(session.active || (!test&&!draft.trim()))return;
    const controller=new AbortController(); session.active=controller;
    let timedOut=false;
    const timer=setTimeout(()=>{timedOut=true;controller.abort();},90000);
    const turns:Turn[]=[...(test?[]:history),{role:"user",content:test?"Reply OK only":draft.trim()}];
    setBusy(true); setError(""); setPartial("");
    try{
      const answer=await directReply(config,turns,controller.signal,text=>{if(!test)setPartial(text);});
      if(controller.signal.aborted)return;
      setEditing(false);
      if(!test){
        session.history=[...turns,{role:"assistant",content:answer}].slice(-40) as Turn[];
        setHistory(session.history);edit("");
      }
    }catch(e){
      setError(timedOut?"连接超时，请重试":controller.signal.aborted?"已停止，输入已保留":e instanceof TypeError?"直连失败，请检查网络、HTTPS 和服务商跨域授权。":(e as Error).message);
    }finally{
      clearTimeout(timer);session.active=undefined;setBusy(false);setPartial("");
    }
  }
  return <AssistantSurface direct onClose={onClose} returnFocusTo={returnFocusTo}>
    <ConnectionMode direct disabled={busy} change={change}/>
    <div className="assistant-conversation direct-log" ref={log} role="log">
      <p className="assistant-muted">普通聊天仅在本机保留，最近 5 轮直接发给模型。密钥只保留到刷新或退出账号。</p>
      {editing?<fieldset className="direct-form" disabled={busy}>
        <label className="field">接口协议<Select value={config.kind} options={[{label:"OpenAI 兼容",value:"openai_compat"},{label:"Gemini 原生",value:"gemini"}]} onValueChange={kind=>reset(kind==="gemini"?{kind,base:"https://generativelanguage.googleapis.com",model:"gemini-2.5-flash",key:""}:{...school})}/></label>
        <label className="field">服务地址<input type="url" autoComplete="off" value={config.base} onChange={e=>reset({...config,base:e.target.value,key:""})}/></label>
        <label className="field">模型名称<input value={config.model} onChange={e=>reset({...config,model:e.target.value})}/></label>
        <label className="field">本机 API Key<input type="password" autoComplete="off" spellCheck={false} value={config.key} onChange={e=>reset({...config,key:e.target.value})}/></label>
        <small>更换配置会清空直连对话。请确认服务地址后再输入密钥。</small>
        <Button variant="secondary" disabled={!config.key.trim()} onClick={()=>void send(true)}>测试并连接</Button>
      </fieldset>:<>
        <div className="assistant-actions"><strong>已连接 · {config.model}</strong><Button size="sm" variant="ghost" disabled={busy} onClick={()=>setEditing(true)}>直连设置</Button></div>
        <p className="assistant-muted">开启调度后，时序处理消息和附件并保存对话。本机会把对话、偏好和查询结果发给所选模型。修改日程需确认。</p>
        <Button disabled={busy} onClick={schedule}>开启智能调度</Button>
        {history.map((m,i)=><article key={i} data-role={m.role}>{m.content}</article>)}
        {busy&&<><article data-role="user">{draft}</article><article>{partial||"正在思考…"}</article></>}
      </>}
      {error&&<p role="alert" className="assistant-error">{error}</p>}
    </div>
    <div className="direct-footer">
      {!editing&&<textarea aria-label="直连消息" placeholder="输入问题…" rows={2} maxLength={12000} disabled={busy} value={draft} onChange={e=>edit(e.target.value)} onKeyDown={e=>{if(e.key==="Enter"&&!e.shiftKey&&!e.nativeEvent.isComposing){e.preventDefault();void send();}}}/>}
      <div className="assistant-actions">
        <Button size="sm" variant="ghost" disabled={busy} onClick={()=>{reset({...school});edit("");setEditing(true);}}>清除本机密钥和对话</Button>
        {busy?<Button variant="outline" onClick={()=>session.active?.abort()}>停止</Button>:!editing&&<Button variant="secondary" disabled={!draft.trim()} onClick={()=>void send()}>发送</Button>}
      </div>
    </div>
  </AssistantSurface>;
}
