import { useEnergyProfile } from "@/features/energy/queries";
import { DateTimeField } from "@/components/ui/date-time-field";
import { Select } from "@/components/ui/select";
import { useEffect, useState } from "react";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router-dom";
import { ArrowRight, CalendarCheck, CalendarDays, Clock3, Copy, DoorOpen, LockKeyhole, Plus, ShieldCheck, Users } from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { queryKeys } from "@/api/query-keys";
import { useAuthStore } from "@/stores/auth-store";
import { dayRange, displayDay, isValidDay, localDate, localInput, localTime, minuteLabel } from "@/lib/datetime";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { Drawer } from "@/components/ui/drawer";
import { EmptyState, ErrorState, InlineError, LoadingState, Notice } from "@/components/ui/states";
import { tierLabels } from "@/features/energy/queries";
import { privacyLabels, useAvailability, useMeetings, useMembers, useWorkspaces } from "./queries";
import { WorkspaceDialog } from "./workspace-dialog";
import { MeetingPlanner } from "./meeting-planner";
import { GoldenWindowCard } from "./golden-window-card";
import { TeamTimeMap } from "./team-time-map";

const slotLabels={busy:"忙碌",focus_shield:"深度专注保护",soft_busy:"可协商安排"};
const responseLabels={pending:"待回复",accepted:"已接受",declined:"已拒绝"};
export function TeamPage() {
 const workspaces=useWorkspaces(),[params,setParams]=useSearchParams(),[mode,setMode]=useState<"create"|"join">("create"),[workspaceOpen,setWorkspaceOpen]=useState(false),[copied,setCopied]=useState(false),[copyError,setCopyError]=useState<unknown>(null),[inviteOpen,setInviteOpen]=useState(false);
 const selectedId=params.get("workspace")??undefined;
 const current=workspaces.data?.workspaces.find(w=>w.id===selectedId)??workspaces.data?.workspaces[0];
 useEffect(() => { useAssistantBridgeStore.getState().syncContext({ activeRoute: "/team", activeWorkspaceId: current?.id }); }, [current?.id]);
 function selectWorkspace(id:string){setParams(prev=>{const next=new URLSearchParams(prev);next.set("workspace",id);return next;},{replace:true});setCopied(false);setCopyError(null);}
 function openWorkspace(next:"create"|"join"){setMode(next);setWorkspaceOpen(true);}
 async function copyInvite(){if(!current)return;try{await navigator.clipboard.writeText(current.inviteCode);setCopied(true);setCopyError(null);}catch{setCopyError(new Error("未能复制，请手动复制下方邀请码。"));}}
 return <div className="team-page"><section className="surface-card team-workspace-header" data-current={!!current}><div className="team-header-copy"><h1>{current?.name??"团队"}</h1>{current?.description && <p>{current.description}</p>}<div className="team-workspace-tools">{current&&<><label className="sr-only" htmlFor="workspace-select">切换工作区</label><Select variant="compact" id="workspace-select" value={current.id} onValueChange={value => selectWorkspace(value)} options={(workspaces.data?.workspaces ?? []).map(w=>({ value: w.id, label: w.name }))} /><span className="badge">{current.myRole==="owner"?"工作区负责人":"工作区成员"}</span><span className="badge"><LockKeyhole size={11}/>{privacyLabels[current.myPrivacyLevel]}</span></>}</div></div><div className="team-header-actions"><Button aria-label="创建工作区" variant={current?"outline":"default"} onClick={()=>openWorkspace("create")}><Plus size={15}/>创建<span className="workspace-suffix">工作区</span></Button><Button aria-label="加入工作区" variant="outline" onClick={()=>openWorkspace("join")}><DoorOpen size={15}/>加入<span className="workspace-suffix">工作区</span></Button>{current&&<Button variant="default" onClick={()=>{setInviteOpen(true);setCopied(false);setCopyError(null);}}><Copy size={14}/>邀请成员</Button>}</div><InlineError error={copyError}/></section>
 {workspaces.isPending?<div className="surface-card mt-6"><LoadingState label="正在读取你的工作区"/></div>:workspaces.isError?<div className="surface-card mt-6"><ErrorState error={workspaces.error} retry={()=>void workspaces.refetch()}/></div>:current?<WorkspaceContent key={current.id} workspace={current}/>:<div className="surface-card mt-6"><EmptyState title="还没有加入工作区" description="创建一个团队，或使用邀请码加入。你可以先从仅共享忙闲开始。" action="建立第一个工作区" onAction={()=>openWorkspace("create")} icon={Users}/></div>}
 <WorkspaceDialog key={mode} open={workspaceOpen} mode={mode} onClose={()=>setWorkspaceOpen(false)} onJoined={selectWorkspace}/>
 {current&&<Drawer fitContent open={inviteOpen} onOpenChange={setInviteOpen} title="邀请成员" description="分享邀请码，邀请对方加入。" width={420} className="team-invitation-drawer"><div className="team-invitation-content"><span className="team-invitation-icon"><Users size={28}/></span><h2>{current.name}</h2><p>{current.memberCount} 位成员 · {current.myRole==="owner"?"工作区负责人":current.myRole==="admin"?"工作区管理员":"工作区成员"}</p><div className="team-invitation-code"><span>工作区邀请码</span><code>{current.inviteCode}</code></div><Notice>请仅分享给希望邀请的成员。每位成员自行决定忙闲、精力档位或日程标题的共享范围。</Notice><InlineError error={copyError}/><Button variant="secondary" onClick={()=>void copyInvite()}><Copy size={15}/>{copied?"邀请码已复制":"复制邀请码"}</Button></div></Drawer>}
 </div>;
}

function WorkspaceContent({workspace}:{workspace:ApiComponents["WorkspaceDTO"]}) {
 const user=useAuthStore(s=>s.user),timezone=user?.timezone??"Asia/Shanghai",cache=useQueryClient();
 const [params,setParams]=useSearchParams(),[planning,setPlanning]=useState(false),[quickRange,setQuickRange]=useState<{from:string;to:string}>(),[recommendations,setRecommendations]=useState<ApiComponents["RecommendMeetingResponse"]>(),[notice,setNotice]=useState(""),[cancelId,setCancelId]=useState<string>();
 const requestedDay=params.get("day"),day=isValidDay(requestedDay)?requestedDay:localDate(new Date(),timezone);
 function setDay(value:string){if(!isValidDay(value))return;setParams(prev=>{const next=new URLSearchParams(prev);next.set("day",value);return next;},{replace:true});}
 const range=dayRange(day,timezone),members=useMembers(workspace.id),availability=useAvailability(workspace.id,range.from,range.to),meetings=useMeetings(workspace.id);
 const now=Date.now(),view=availability.data?.members??[];
 const pendingResponses=meetings.data?.meetings.filter(m=>m.status!=="cancelled"&&m.participants.some(p=>p.userId===user?.id&&p.responseStatus==="pending")).length;
 const occupied=view.filter(m=>m.slots.some(s=>Date.parse(s.startAt)<=now&&Date.parse(s.endAt)>now)).length;
 async function refresh(){await Promise.all([cache.invalidateQueries({queryKey:queryKeys.workspaces.meetings(workspace.id)}),cache.invalidateQueries({queryKey:queryKeys.workspaces.availabilityRoot(workspace.id)}),cache.invalidateQueries({queryKey:queryKeys.schedule.itemsRoot}),cache.invalidateQueries({queryKey:queryKeys.energy.todayRoot}),cache.invalidateQueries({queryKey:queryKeys.review.all})]);}
 const respond=useMutation({mutationFn:async({id,status}:{id:string;status:"accepted"|"declined"})=>unwrap(await apiClient.POST("/api/v1/workspaces/{id}/meetings/{proposalId}/respond",{params:{path:{id:workspace.id,proposalId:id}},body:{responseStatus:status}})),onSuccess:async(_,v)=>{await refresh();setNotice(v.status==="accepted"?"已接受会议邀请。":"已拒绝会议，个人日历中的对应占用已释放。");}});
 const cancel=useMutation({mutationFn:async()=>unwrap(await apiClient.POST("/api/v1/workspaces/{id}/meetings/{proposalId}/cancel",{params:{path:{id:workspace.id,proposalId:cancelId!}},body:{}})),onSuccess:async()=>{await refresh();setCancelId(undefined);setNotice("会议已取消，参会成员的对应日程已释放。");}});
 function openQuickPlan(hourStartAt:string){
  const startMs=Date.parse(hourStartAt);
  const dayEndMs=Date.parse(range.to);
  const endMs=Math.min(dayEndMs,startMs+3*3_600_000);
  setQuickRange({from:localInput(new Date(startMs).toISOString(),timezone),to:localInput(new Date(Math.max(startMs+3_600_000,endMs)).toISOString(),timezone)});
  setPlanning(true);
 }
 function closePlanner(){setPlanning(false);setQuickRange(undefined);setParams(p=>{const next=new URLSearchParams(p);next.delete("meeting");return next;},{replace:true});}
 const workProfile = useEnergyProfile();
 const solo = (members.data?.members.length ?? workspace.memberCount) === 1;
 return <div className="team-workspace-content" data-solo={solo}> <div className="team-bottom-grid"><section className="surface-card team-availability"><header className="card-header"><div><div className="team-time-links"><h2 className="card-title">团队日程</h2><a href="#team-members">查看成员</a></div><p>{displayDay(day)} · {timezone}</p></div><div className="team-section-heading"><DateTimeField type="date" label="团队状态日期" timezone={timezone} value={day} onChange={value => { if (value) setDay(value); }} /></div></header>{availability.isError?<ErrorState error={availability.error} retry={()=>void availability.refetch()}/>:availability.isPending?<LoadingState/>:<TeamTimeMap workStart={workProfile.data?.workStartMinute} members={view} day={day} timezone={timezone} onQuickPlan={members.data?.members.length?openQuickPlan:undefined}/>}</section><aside className="surface-card team-privacy-card"><LockKeyhole size={18}/><h2>我的共享范围</h2><p>当前为「{privacyLabels[workspace.myPrivacyLevel]}」。</p><Link to="/profile?panel=privacy" className="button button-outline">调整共享范围 <ArrowRight size={14}/></Link></aside></div>
<div className="team-overview"><details className="team-insights" open={!solo}><summary>团队概览 · {members.data?.members.length ?? workspace.memberCount} 位成员{pendingResponses ? " · " + pendingResponses + " 个会议待回复" : ""}</summary><section className="metric-grid team-metrics" aria-label="团队协作概览">{[
  {label:"团队成员",value:members.data?.members.length??"—",note:"",icon:Users},
  {label:day===localDate(new Date(),timezone)?"当前忙碌成员":"当天有安排的成员",value:availability.data?(day===localDate(new Date(),timezone)?occupied:view.filter(m=>m.slots.length>0).length):"—",note:"以共享安排为准",icon:Clock3},
  {label:"推荐会议时段",value:recommendations?.recommendations.length??"—",note:recommendations?"本次推荐":"选择成员后查找",icon:CalendarDays},
  {label:"我的待回复会议",value:pendingResponses??"—",note:"",icon:CalendarCheck},
 ].map(({label,value,note,icon:Icon})=><div className="surface-card metric-card" key={label}><div className="metric-label">{label}<Icon size={17}/></div><p className="metric-value">{value}</p>{note && <p className="metric-note">{note}</p>}</div>)}</section>
 </details><GoldenWindowCard solo={solo} result={recommendations} timezone={timezone} canPlan={!!members.data?.members.length} onPlan={()=>setPlanning(true)}/></div>
 {notice&&<Notice>{notice}</Notice>}<InlineError error={respond.error}/>
 <section id="team-members" tabIndex={-1} className="team-member-section"><div className="team-section-heading"><h2><Users size={19}/>成员的共享状态</h2></div><p className="team-section-note"><LockKeyhole size={12}/>仅显示成员同意共享的安排和精力状态，不含健康数据。</p>
 {members.isPending||availability.isPending?<div className="surface-card"><LoadingState label="正在加载共享状态"/></div>:members.isError||availability.isError?<div className="surface-card"><ErrorState error={members.error??availability.error} retry={()=>{void members.refetch();void availability.refetch();}}/></div>:<div className="team-member-grid">{members.data.members.map(member=>{
  const projection=view.find(p=>p.userId===member.userId),slot=projection?.slots.find(s=>Date.parse(s.startAt)<=now&&Date.parse(s.endAt)>now),bucket=projection?.energyBuckets?.find(b=>Date.parse(b.hourStartAt)<=now&&Date.parse(b.hourStartAt)+3600_000>now);
  return <article key={member.userId} className={`surface-card team-member-card ${slot?.kind??"unoccupied"}`}><header><span className="avatar">{member.displayName.slice(0,1)}</span><div><h3>{member.displayName}{member.userId===user?.id&&<small>（我）</small>}</h3><p>{member.role==="owner"?"工作区负责人":"团队成员"}</p></div><span className="badge">{slot?slotLabels[slot.kind]:"暂无共享占用"}</span></header><div className="member-shared-status"><strong><ShieldCheck size={13}/>{privacyLabels[member.privacyLevel]}</strong>{member.privacyLevel==="full_title" && slot?.title && <p>{slot.title}</p>}{bucket&&member.privacyLevel!=="busy_only"&&<span className="badge">{tierLabels[bucket.tier]}</span>}</div><div className="member-working-time"><Clock3 size={12}/><span>{projection?`${minuteLabel(projection.workStartMinute)}–${minuteLabel(projection.workEndMinute)}`:"工作时间读取中"}</span><small>{member.timezone}</small></div></article>;
 })}</div>}</section>

 <section className="surface-card team-meetings"><header className="card-header"><h2 className="card-title">会议与邀请</h2><span className="badge">{meetings.data?.meetings.length??"—"} 条记录</span></header>{meetings.isPending?<LoadingState label="读取会议邀请"/>:meetings.isError?<ErrorState error={meetings.error} retry={()=>void meetings.refetch()}/>:meetings.data.meetings.length===0?<EmptyState title="还没有会议安排" description="选择合适的时间，邀请成员开会。" icon={CalendarCheck}/>:<div className="meeting-list">{meetings.data.meetings.map(meeting=>{
  const mine=meeting.participants.find(p=>p.userId===user?.id),cancelled=meeting.status==="cancelled";
  return <article key={meeting.id} className={cancelled?"cancelled":""}><div className="meeting-list-main"><span className="meeting-date-icon"><CalendarCheck size={20}/></span><div><h3>{meeting.title}<span className="badge ml-2">{cancelled?"已取消":meeting.status==="confirmed"?"已确认":"待确认"}</span></h3><p>{meeting.confirmedStartAt&&`${displayDay(localDate(meeting.confirmedStartAt,timezone),{month:"long",day:"numeric"})} ${localTime(meeting.confirmedStartAt,timezone)}`}{meeting.confirmedEndAt&&`–${localTime(meeting.confirmedEndAt,timezone)}`} · {meeting.durationMinutes} 分钟</p>{meeting.description&&<p>{meeting.description}</p>}<div className="meeting-response-list">{meeting.participants.map(p=><span key={p.userId} className={`badge response-${p.responseStatus}`}>{p.displayName} · {responseLabels[p.responseStatus]}{!p.required&&"（可选）"}</span>)}</div></div></div><div className="meeting-list-actions">{!cancelled&&mine&&<><Button variant="outline" size="sm" disabled={respond.isPending||mine.responseStatus==="accepted"} onClick={()=>respond.mutate({id:meeting.id,status:"accepted"})}>接受会议</Button><Button variant="ghost" size="sm" disabled={respond.isPending||mine.responseStatus==="declined"} onClick={()=>respond.mutate({id:meeting.id,status:"declined"})}>拒绝会议</Button></>}{!cancelled&&meeting.organizerId===user?.id&&<Button variant="ghost" size="sm" onClick={()=>setCancelId(meeting.id)}>取消会议</Button>}</div></article>;
 })}</div>}</section>
 {members.data&&<MeetingPlanner open={planning||params.has("meeting")} workspaceId={workspace.id} members={members.data.members} initialRange={quickRange} onClose={closePlanner} onRecommended={setRecommendations} onConfirmed={()=>setNotice("会议已创建，参会成员可接受或拒绝邀请。")}/>}
 <Dialog open={!!cancelId} onOpenChange={open=>{if(!open&&!cancel.isPending)setCancelId(undefined);}} title="取消这个会议？" description="取消后，所有成员由此会议创建的日程占用将一并释放。"><InlineError error={cancel.error}/><div className="form-actions"><Button variant="outline" disabled={cancel.isPending} onClick={()=>setCancelId(undefined)}>保留会议</Button><Button variant="danger" pending={cancel.isPending} onClick={()=>cancel.mutate()}>确认取消会议</Button></div></Dialog>
 </div>;
}
