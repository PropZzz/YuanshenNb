import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "react-router-dom";
import { ArrowRight, Braces, CalendarDays, ClipboardList, FileText, Mail, MessageSquare, Save, Server } from "@/components/ui/reference-icons";
import { apiClient } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { InlineError } from "@/components/ui/states";
import { CapabilityNote, EmptyBlock, LegacyHeader, LocalBadge, SectionHeading, SystemNav } from "./legacy-shared";
import { useLocalWorkspace } from "./local-data";
import { useAuthStore } from "@/stores/auth-store";
import { useIcsTextImport } from "./use-ics-text-import";
import { IcsTextPreview } from "./ics-text-preview";

const sources = [
  { id: "outlook", label: "Outlook 邀请", detail: "邮件邀请原文", icon: Mail, placeholder: "粘贴你收到的邮件邀请原文…" },
  { id: "chat", label: "飞书 / Slack", detail: "聊天消息", icon: MessageSquare, placeholder: "粘贴需要整理的协同消息…" },
  { id: "ics", label: "ICS 日历", detail: "iCalendar 文本", icon: Braces, placeholder: "粘贴包含 BEGIN:VEVENT 的 iCalendar 文本，解析后核对并确认导入…" },
  { id: "note", label: "即时随笔", detail: "自己的笔记", icon: FileText, placeholder: "写下你想整理的事情…" },
];

export function IntegrationsPage({ embedded = false }: { embedded?: boolean } = {}) {
  const identity = useAuthStore(state => `${state.user?.id ?? "anonymous"}:${state.sessionEpoch}:${state.user?.timezone ?? "Asia/Shanghai"}`);
  return <IntegrationsWorkspace key={identity} embedded={embedded} />;
}

function IntegrationsWorkspace({ embedded }: { embedded: boolean }) {
  const workspace = useLocalWorkspace(), navigate = useNavigate();
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai"), importer = useIcsTextImport(timezone);
  const [source, setSource] = useState("outlook"), [raw, setRaw] = useState(workspace.data.drafts.integration ?? ""), [notice, setNotice] = useState("");
  const health = useQuery({ queryKey: queryKeys.system.health, queryFn: async () => unwrap(await apiClient.GET("/api/v1/health")), staleTime: 30_000 });
  function save() {
    if (workspace.update(current => ({ ...current, drafts: { ...current.drafts, integration: raw } }))) setNotice("草稿已保存 · 仅本机；保存草稿不会导入日历");
  }
  function changeRaw(value: string) { if (importer.sourceLocked) return; importer.reset(); setRaw(value); setNotice(""); }
  function changeSource(value: string) { if (importer.sourceLocked || value === source) return; importer.reset(); setSource(value); setNotice(""); }
  function handoff() {
    if (workspace.update(current => ({ ...current, drafts: { ...current.drafts, microtask: raw } }))) navigate("/microtask-entry");
  }
  return <div className={`legacy-page legacy-integrations${embedded ? " legacy-integrations-embedded" : ""}`}>
    {!embedded && <><SystemNav /><LegacyHeader eyebrow="文本接入" title="日历与文本导入" actions={<span className="legacy-badge"><CalendarDays size={14} />支持 ICS 日历</span>} /></>}
    {source === "ics" && <ol className="import-progress" aria-label="导入进度">
      {["粘贴日历","核对日程","确认导入"].map((label,index) => {
        const step = importer.rows.length ? 2 : raw.trim() ? 1 : 0;
        return <li key={label} aria-current={step === index ? "step" : undefined} data-reached={index <= step}>{label}</li>;
      })}
    </ol>}
    <div className="legacy-integration-grid">
      <section className="legacy-card legacy-payload">
        <SectionHeading icon={Braces} title="选择内容来源" />
        <div className="legacy-source-options">{sources.map(({ id, label, detail, icon: Icon }) => <button type="button" key={id} aria-pressed={source === id} disabled={importer.sourceLocked} onClick={() => changeSource(id)}><Icon size={20} /><span><strong>{label}</strong><small>{detail}</small></span></button>)}</div>
        <div className="legacy-payload-heading"><span><Braces size={15} />待导入的日历或消息原文</span><LocalBadge /></div>
        <label className="sr-only" htmlFor="integration-payload">导入日历或协同消息</label>
        <textarea id="integration-payload" className="legacy-payload-editor" value={raw} disabled={importer.sourceLocked} onChange={event => changeRaw(event.target.value)} placeholder={sources.find(option => option.id === source)?.placeholder} spellCheck={false} />
        <div className="legacy-payload-meta"><span>{raw.length} 字符 · {sources.find(option => option.id === source)?.label}</span><Button size="sm" variant="ghost" disabled={importer.sourceLocked} onClick={() => { changeRaw(""); setNotice("输入已清空，已保存的草稿仍保留，点击保存后更新。"); }}>清空</Button></div>
        <CapabilityNote>{source === "ics" ? "原文在本机解析；预览时读取日历核对，确认后仅提交所选日程。已成功导入或结果待核对时，本批原文会保留。" : "消息与笔记可保存为草稿，或手动整理成微任务。"}</CapabilityNote>
        <div className="legacy-actions"><Button onClick={save}><Save size={15} />保存本机草稿</Button>{source === "ics" && <Button disabled={!raw.trim() || importer.sourceLocked} pending={importer.reading} onClick={() => void importer.parse(raw)}><Braces size={15} />解析 ICS 文本</Button>}</div>
        <InlineError error={workspace.error} /><InlineError error={importer.error} />
        {notice && <p className="notice" role="status">{notice}</p>}
      </section>
      <section className="legacy-preview-card" aria-label="导入预览">
        <div className="legacy-preview-heading"><ClipboardList size={21} /><h2>导入预览</h2></div>
        <div className="legacy-card">
          {source === "ics" && importer.rows.length > 0 ? <IcsTextPreview key={raw} importer={importer} timezone={timezone} /> : <>
            <EmptyBlock title={importer.reading ? "正在核对日历" : source === "ics" ? "粘贴 ICS 后解析预览" : "将原文整理为微任务"} description={importer.reading ? "正在读取对应时段的现有日程，检查重复与时段重叠。" : source === "ics" ? "解析后会显示标题、时间、重复项与错误条目，确认选中日程后才保存。" : "邮件、协同消息与随笔可交给微任务录入页继续整理。"} />
            <div className="legacy-stack"><Link className="button button-secondary" to="/calendar-import"><CalendarDays size={16} />使用 ICS 文件导入</Link><Button variant="outline" disabled={!raw.trim() || importer.busy} onClick={handoff}>手动录入为微任务<ArrowRight size={15} /></Button></div>
          </>}
        </div>
      </section>
    </div>
    <section>
      <SectionHeading icon={Server} title="服务与日历导入" detail="当前可用能力" />
      <div className="legacy-gateway-grid integration-service-grid">
        <article className="legacy-card"><span className="legacy-gateway-icon"><Server size={22} /></span><h3>账户连接</h3><p>检查账户数据能否正常读取。</p><span className="legacy-badge">{health.isPending ? "正在检查" : health.isError ? "暂不可用" : health.data.ok && health.data.dbStatus === "up" ? "连接正常" : "连接异常"}</span>{health.data && !health.isError && <details className="copy-details"><summary>版本信息</summary><p>{health.data.version}</p></details>}<InlineError error={health.error} /></article>
        <article className="legacy-card"><span className="legacy-gateway-icon"><CalendarDays size={22} /></span><h3>日历文件导入</h3><p>支持粘贴 ICS 文本或选择日历文件。先核对预览，再确认写入。</p><Link className="legacy-text-link" to="/calendar-import">打开文件导入<ArrowRight size={14} /></Link></article>
      </div>
      <CapabilityNote>暂不支持自动同步外部消息，粘贴内容不会建立第三方账户连接。</CapabilityNote>
    </section>
  </div>;
}
