import { cleanField, connectionHint } from "./provider-connection";
import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/api/unwrap";
import { useProviderCommand, useTestProvider, type ProviderConfig } from "./queries";
import { providerPresets } from "./provider-center";

const names = ["Gemini", "通义千问", "DeepSeek", "OpenAI"], indices = [0, 2, 3, 1];
export function QuickProviderSetup({ onAdvanced }: { onAdvanced: () => void }) {
  const [config, setConfig] = useState<ProviderConfig>({ ...providerPresets[0].config }), [key, setKey] = useState(""), [error, setError] = useState("");
  const test = useTestProvider(), command = useProviderCommand(), mounted = useRef(true), busy = test.isPending || command.isPending;
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  async function connect() {
    if (!cleanField(key) || busy) return;
    setError("");
    const body: ProviderConfig = { ...config, apiKey: cleanField(key), activate: true };
    try {
      const result = await test.mutateAsync({ config: { ...body } });
      if (!mounted.current) return;
      if (!result.ok) { setError(`还没连上：${connectionHint(result.errorMessage)}`); return; }
      await command.mutateAsync({ kind: "save", body: { ...body } });
      if (mounted.current) setKey("");
    } catch (cause) { if (mounted.current) setError(errorMessage(cause)); }
    finally { delete body.apiKey; }
  }
  return <section className="assistant-quick-setup" aria-label="两步开启调度助手">
    <h3>两步，开始聊安排</h3>
    <p className="assistant-muted">① 选择你的服务商</p>
    <div className="assistant-setup-providers">{names.map((name, index) => <Button key={name} size="sm" variant={config.name === providerPresets[indices[index]].config.name ? "secondary" : "outline"} aria-pressed={config.name === providerPresets[indices[index]].config.name} disabled={busy} onClick={() => { setConfig({ ...providerPresets[indices[index]].config }); setError(""); test.reset(); }}>{name}</Button>)}</div>
    <form onSubmit={event => { event.preventDefault(); void connect(); }}><label className="field">② 粘贴 API Key<input aria-label="API Key" type="password" autoComplete="new-password" spellCheck={false} value={key} disabled={busy} onChange={event => setKey(event.target.value)} placeholder="输入服务商密钥" /></label><Button type="submit" variant="secondary" pending={busy} disabled={!cleanField(key)}>测试并启用</Button></form>
    <details><summary>高级选项</summary><p className="assistant-muted">可编辑模型、接口协议和独立语音转写。</p><Button variant="ghost" size="sm" disabled={busy} onClick={onAdvanced}>配置 AI API</Button></details>
    {error && <p role="alert" className="assistant-error">{error}</p>}
  </section>;
}
