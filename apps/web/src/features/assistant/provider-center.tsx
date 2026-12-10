import { Select } from "@/components/ui/select";
import { useId, useState, type FormEvent } from "react";
import type { ApiComponents } from "@/api/client";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { InlineError } from "@/components/ui/states";
import { Eye, EyeOff, Plus } from "@/components/ui/reference-icons";
import { useAssistantIdentity, useAIProviders, useProviderCommand, useTestProvider, type ProviderConfig } from "./queries";
import "./assistant.css";
import "./provider-center.css";
import { AssistantPreferencesCard } from "./preferences-card";

// Templates are editable examples. Availability and capabilities depend on the user's account.
export const providerPresets: { label: string; config: ProviderConfig }[] = [
  { label: "Gemini (Google AI)", config: { name: "我的 Gemini", providerKind: "gemini", baseUrl: "https://generativelanguage.googleapis.com", model: "gemini-2.5-flash", supportsVision: true, supportsAudio: true } },
  { label: "OpenAI", config: { name: "我的 OpenAI", providerKind: "openai_compat", baseUrl: "https://api.openai.com/v1", model: "gpt-4o-mini", supportsVision: true, supportsAudio: false } },
  { label: "通义千问 (DashScope)", config: { name: "我的通义千问", providerKind: "openai_compat", baseUrl: "https://dashscope.aliyuncs.com/compatible-mode/v1", model: "qwen-vl-plus", supportsVision: true, supportsAudio: false } },
  { label: "DeepSeek", config: { name: "我的 DeepSeek", providerKind: "openai_compat", baseUrl: "https://api.deepseek.com", model: "deepseek-chat", supportsVision: false, supportsAudio: false } },
  { label: "豆包 (火山方舟)", config: { name: "我的豆包", providerKind: "openai_compat", baseUrl: "https://ark.cn-beijing.volces.com/api/v3", model: "", supportsVision: false, supportsAudio: false } },
  { label: "自定义 OpenAI 兼容", config: { name: "自定义模型", providerKind: "openai_compat", baseUrl: "", model: "", supportsVision: false, supportsAudio: false } },
];

export function AIProviderDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  return <Dialog open={open} onOpenChange={next => { if (!next) onClose(); }} title="AI 模型与 API 调配" description="个人配置优先生效；切回系统默认后使用服务端提供的模型。" className="assistant-provider-dialog" wide>{open && <AIProviderCenter />}</Dialog>;
}
export function AIProviderCenter() {
  const identity = useAssistantIdentity();
  return <ProviderWorkspace key={`${identity.ownerId}:${identity.epoch}`} />;
}
function ProviderWorkspace() {
  const providers = useAIProviders(), command = useProviderCommand(), test = useTestProvider();
  const [form, setForm] = useState<ProviderConfig>({ ...providerPresets[0].config }), [editing, setEditing] = useState<string>();
  const [editorOpen, setEditorOpen] = useState<boolean>();
  const [keyVisible, setKeyVisible] = useState(false), [asrKeyVisible, setASRKeyVisible] = useState(false);
  const [mask, setMask] = useState(""), [asrMask, setASRMask] = useState(""), [notice, setNotice] = useState(""), [validation, setValidation] = useState("");
  const [deleting, setDeleting] = useState<string>();
  const busy = command.isPending || test.isPending;
  const showForm = editorOpen ?? (providers.isSuccess && providers.data.items.length === 0);
  function patch(update: Partial<ProviderConfig>) { setForm(old => ({ ...old, ...update })); test.reset(); setValidation(""); setNotice(""); }
  function reset(config = providerPresets[0].config, open = true) {
    setEditing(undefined); setEditorOpen(open); setMask(""); setASRMask(""); setForm({ ...config });
    setKeyVisible(false); setASRKeyVisible(false); test.reset(); command.reset(); setValidation(""); setNotice("");
  }
  function edit(item: ApiComponents["AIProviderConfigDTO"]) {
    setEditing(item.id); setEditorOpen(true); setMask(item.apiKeyMask); setASRMask(item.asrApiKeyMask); setNotice(""); setValidation("");
    setKeyVisible(false); setASRKeyVisible(false); test.reset(); command.reset();
    setForm({ name: item.name, providerKind: item.providerKind, baseUrl: item.baseUrl, model: item.model, supportsVision: item.supportsVision, supportsAudio: item.supportsAudio, asrBaseUrl: item.asrBaseUrl, asrModel: item.asrModel });
  }
  function body(): ProviderConfig {
    return { ...form, name: form.name.trim(), baseUrl: form.baseUrl.trim(), model: form.model.trim(), apiKey: form.apiKey?.trim() || undefined, asrApiKey: form.asrApiKey?.trim() || undefined };
  }
  function submit(event: FormEvent) {
    event.preventDefault(); setValidation("");
    if (!editing && !form.apiKey?.trim()) { setValidation("请填写 API Key"); return; }
    command.mutate({ kind: "save", id: editing, body: body() }, { onSuccess: () => { reset(providerPresets[0].config, false); setNotice("配置已加密保存"); } });
  }
  return <div className="assistant-provider-center">
    <AssistantPreferencesCard />
    <div className="assistant-provider-summary"><div><strong>{providers.isPending ? "正在读取模型配置" : providers.isError ? "模型配置暂不可用" : providers.data?.configSource === "user_profile" ? "正在使用个人配置" : providers.data?.configSource === "system_default" ? "正在使用系统默认" : "尚未配置 AI"}</strong><p>密钥只在本次输入时显示，保存后仅返回掩码。模型只生成建议，执行前由你确认。</p></div><Button variant="outline" disabled={busy || !providers.isSuccess} onClick={() => command.mutate({ kind: "system" })}>切回系统默认</Button></div>
    {providers.isPending && <p role="status">正在读取个人配置…</p>}
    {providers.isError && <div><InlineError error={providers.error} /><Button variant="outline" onClick={() => void providers.refetch()}>重新读取配置</Button></div>}
    {providers.data && !providers.data.systemDefaultAvailable && <p className="assistant-muted">服务端暂未提供默认模型，可添加自己的 API。</p>}
    <div className="assistant-provider-list-heading"><h3>个人模型配置</h3><Button aria-label="添加模型配置" disabled={busy || !providers.isSuccess} onClick={() => reset()}><Plus size={16} aria-hidden="true" />添加模型配置</Button></div>
    {providers.isSuccess && providers.data.items.length === 0 && <p className="assistant-muted">还没有个人模型配置，点击“添加模型配置”选择模板。</p>}
    <ul className="assistant-provider-list" aria-label="已保存模型配置">{providers.data?.items.map(item => <li key={item.id} data-active={item.isActive}>
      <div><div className="assistant-provider-card-heading"><strong>{item.name}</strong>{item.isActive && <span className="badge badge-success">使用中</span>}</div><p>{item.model} · {item.apiKeyMask}</p><small>{item.baseUrl}</small><div className="assistant-provider-capabilities" aria-label="配置能力">
        {item.supportsVision && <span className="badge badge-info">图文</span>}
        {item.supportsAudio && <span className="badge badge-info">语音</span>}
        {!item.supportsVision && !item.supportsAudio && <span className="badge">纯文本</span>}
        {item.asrBaseUrl && item.asrModel && item.asrApiKeyMask && <span className="badge badge-info">ASR</span>}
      </div></div>
      <div className="assistant-actions"><Button size="sm" variant="outline" disabled={busy || item.isActive} onClick={() => command.mutate({ kind: "activate", id: item.id })}>启用</Button><Button size="sm" variant="ghost" disabled={busy} aria-label={`编辑 ${item.name}`} onClick={() => edit(item)}>编辑</Button><Button size="sm" variant="ghost" disabled={busy} aria-label={`测试 ${item.name}`} onClick={() => test.mutate({ providerId: item.id })}>测试</Button><Button size="sm" variant="ghost" disabled={busy} aria-label={`删除 ${item.name}`} onClick={() => setDeleting(item.id)}>删除</Button></div>
      {deleting === item.id && <div className="assistant-actions assistant-provider-delete"><span>删除后将回退系统默认，确认删除？</span><Button variant="danger" size="sm" disabled={busy} onClick={() => command.mutate({ kind: "delete", id: item.id }, { onSuccess: () => { setDeleting(undefined); if (editing === item.id) reset(providerPresets[0].config, false); } })}>确认删除配置</Button><Button size="sm" variant="ghost" onClick={() => setDeleting(undefined)}>保留</Button></div>}
    </li>)}</ul>
    {showForm && <form onSubmit={submit} className="assistant-provider-form" aria-label={editing ? "编辑配置" : "添加个人配置"}>
      <div className="assistant-actions"><h3>{editing ? "编辑配置" : "添加个人配置"}</h3><Button variant="ghost" size="sm" disabled={busy} onClick={() => reset(providerPresets[0].config, false)}>取消编辑</Button></div>
      <label className="field">快速填充模板<Select variant="default" disabled={busy} value="" placeholder="选择服务商，填充可编辑示例" onValueChange={value => reset(providerPresets[Number(value)].config)} options={providerPresets.map((preset, index) => ({ value: String(index), label: preset.label }))} /></label>
      <fieldset disabled={busy} className="assistant-form-fields assistant-provider-fields">
        <label className="field">配置名称<input required maxLength={100} value={form.name} onChange={event => patch({ name: event.target.value })} /></label>
        <label className="field">接口协议<Select variant="default" value={form.providerKind} onValueChange={value => patch({ providerKind: value as ProviderConfig["providerKind"] })} options={[{ value: "gemini", label: "Gemini 原生" }, { value: "openai_compat", label: "OpenAI 兼容" }]} /></label>
        <label className="field assistant-provider-field-wide">Base URL<input required type="url" autoComplete="off" spellCheck={false} value={form.baseUrl} onChange={event => patch({ baseUrl: event.target.value })} /></label>
        <label className="field assistant-provider-field-wide">Model / Endpoint ID<input required maxLength={200} value={form.model} onChange={event => patch({ model: event.target.value })} /><small>示例可修改；豆包填写控制台中的模型或接入点 ID。</small></label>
        <ProviderSecretField label="API Key" value={form.apiKey ?? ""} visible={keyVisible} onToggle={() => setKeyVisible(value => !value)} placeholder={editing ? `${mask} · 留空保留原密钥` : "输入服务商密钥"} onChange={apiKey => patch({ apiKey })} />
        <div className="assistant-actions assistant-provider-field-wide assistant-provider-options"><label><input type="checkbox" checked={!!form.supportsVision} onChange={event => patch({ supportsVision: event.target.checked })} />支持图片</label><label><input type="checkbox" checked={!!form.supportsAudio} onChange={event => patch({ supportsAudio: event.target.checked })} />支持原生音频</label></div>
        <details className="assistant-provider-field-wide assistant-provider-asr"><summary>独立语音转写 ASR（可选）</summary><div className="assistant-form-fields"><label className="field">ASR Base URL<input type="url" autoComplete="off" value={form.asrBaseUrl ?? ""} onChange={event => patch({ asrBaseUrl: event.target.value })} /></label><label className="field">ASR Model<input value={form.asrModel ?? ""} onChange={event => patch({ asrModel: event.target.value })} /></label><ProviderSecretField label="ASR API Key" value={form.asrApiKey ?? ""} visible={asrKeyVisible} onToggle={() => setASRKeyVisible(value => !value)} placeholder={asrMask ? `${asrMask} · 留空保留` : "输入独立转写密钥"} onChange={asrApiKey => patch({ asrApiKey })} /></div></details>
        {!editing && <label className="assistant-provider-field-wide assistant-provider-options"><input type="checkbox" checked={!!form.activate} onChange={event => patch({ activate: event.target.checked })} />保存后立即启用</label>}
      </fieldset>
      {validation && <p role="alert" className="assistant-error">{validation}</p>}
      <div className="assistant-actions"><Button variant="outline" pending={test.isPending} disabled={command.isPending} onClick={() => { if (!form.name || !form.baseUrl || !form.model) { setValidation("请先填写名称、Base URL 和 Model"); return; } test.mutate({ providerId: editing, config: body() }); }}>测试此表单</Button><Button type="submit" variant="secondary" pending={command.isPending} disabled={test.isPending}>保存配置</Button></div>
    </form>}
    {test.data && <p className={test.data.ok ? "assistant-provider-feedback" : "assistant-error"} role={test.data.ok ? "status" : "alert"}>{test.data.ok ? `连接成功 · ${test.data.latencyMs} ms · ${test.data.resolvedModel}` : `连接失败：${test.data.errorMessage}`}</p>}
    {notice && <p role="status" className="assistant-provider-feedback">{notice}</p>}
    <InlineError error={command.error ?? test.error} />
    <p className="assistant-muted">连接失败可核对密钥、模型名和服务商地址。开发环境连接本地模型需由服务端开启内网访问。</p>
  </div>;
}

function ProviderSecretField({ label, value, visible, placeholder, onToggle, onChange }: {
  label: string; value: string; visible: boolean; placeholder: string; onToggle: () => void; onChange: (value: string) => void;
}) {
  const id = useId();
  return <div className="field assistant-provider-field-wide">
    <label htmlFor={id}>{label}</label>
    <div className="assistant-provider-secret">
      <input id={id} type={visible ? "text" : "password"} autoComplete="new-password" spellCheck={false} maxLength={4096} value={value} placeholder={placeholder} onChange={event => onChange(event.target.value)} />
      <Button variant="ghost" size="icon" aria-label={`${visible ? "隐藏" : "显示"} ${label}`} aria-pressed={visible} aria-controls={id} onClick={onToggle}>{visible ? <EyeOff size={17} aria-hidden="true" /> : <Eye size={17} aria-hidden="true" />}</Button>
    </div>
  </div>;
}
