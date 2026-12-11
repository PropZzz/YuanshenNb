import { useEffect, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { Drawer } from "@/components/ui/drawer";
import { InlineError } from "@/components/ui/states";
import { useToast } from "@/components/ui/toast";
import { applyThemeToDom, useAuthStore } from "@/stores/auth-store";
import { BrowserNotificationControls } from "./browser-notification-controls";
import { AIProviderDialog } from "@/features/assistant/provider-center";
import { isCurrentPreferencesIdentity, usePreferencesEditor, type PreferencesIdentity } from "./user-preferences";
import { RetentionDialog } from "./retention-card";
import "./preferences.css";

const themes: { value: ApiComponents["ThemeMode"]; title: string; icon: string }[] = [
  { value: "system", title: "跟随系统", icon: "desktop_windows" },
  { value: "light", title: "浅色模式", icon: "light_mode" },
  { value: "dark", title: "深色模式", icon: "dark_mode" },
];
const swatches = [{ name: "深松青 #0F4C4C", color: "#0f4c4c" }, { name: "柔和青瓷 #83AFA5", color: "#81a8a7" }, { name: "截止橙 #E5A15B", color: "#e5a15b" }, { name: "沉静石墨灰 #414848", color: "#414848" }, { name: "浅海青绿 #2DD4BF", color: "#2dd4bf" }];
function Symbol({ children }: { children: string }) { return <SemanticIcon name={children} />; }
function UnavailableSwitch({ title, description }: { title: string; description: string }) {
  return <div className="preference-switch-row"><div><strong>{title}</strong><p>{description}</p></div><label className="preference-switch" title="当前服务器未提供此设置的保存接口"><input type="checkbox" aria-label={title} disabled /><span /></label></div>;
}

export function PreferencesDrawer({ open, onClose }: { open: boolean; onClose: () => void }) {
  const ownerId = useAuthStore(state => state.user?.id), sessionEpoch = useAuthStore(state => state.sessionEpoch);
  return <PreferencesWorkspace key={`${ownerId}:${sessionEpoch}`} open={open} onClose={onClose} />;
}

function PreferencesWorkspace({ open, onClose }: { open: boolean; onClose: () => void }) {
  const user = useAuthStore(state => state.user), savedTheme = useAuthStore(state => state.themeMode), cache = useQueryClient();
  const guest = useAuthStore(state => state.status === "guest"), { push } = useToast();
  const editor = usePreferencesEditor({ enabled: open });
  const guestAppearanceNotice = "游客模式仅本机临时预览外观，登录后可跨设备保存";
  const [draft, setDraft] = useState(savedTheme);
  const [aiSettings, setAISettings] = useState(false);
  const [retentionOpen, setRetentionOpen] = useState(false);
  useEffect(() => {
    if (!open) return;
    setDraft(useAuthStore.getState().themeMode);
    return () => applyThemeToDom(useAuthStore.getState().themeMode);
  }, [open, user?.id]);
  const save = useMutation({
    mutationFn: async ({ identity, theme }: { identity: PreferencesIdentity; theme: ApiComponents["ThemeMode"] }) => {
      if (!isCurrentPreferencesIdentity(identity)) throw new Error("账户已切换，请重新确认设置。");
      if (!user) throw new Error("请登录后保存账户外观");
      if (editor.dirty) await editor.save();
      if (!isCurrentPreferencesIdentity(identity)) throw new Error("账户已切换，请重新确认设置。");
      if (!guest && theme === savedTheme) return null;
      const updated = unwrap(await apiClient.PATCH("/api/v1/auth/me", { body: { themeMode: theme } }));
      if (!isCurrentPreferencesIdentity(identity)) throw new Error("账户已切换，请重新确认设置。");
      return updated;
    },
    onSuccess: (updated, variables) => {
      if (!isCurrentPreferencesIdentity(variables.identity)) return;
      const auth = useAuthStore.getState();
      if (updated && auth.accessToken && auth.user?.id === updated.id) {
        auth.setSession(auth.accessToken, updated);
        cache.setQueryData(queryKeys.auth.me, updated);
      }
      onClose();
    },
  });
  function preview(theme: ApiComponents["ThemeMode"]) { setDraft(theme); save.reset(); if (guest) useAuthStore.getState().setThemeMode(theme); else applyThemeToDom(theme); }
  const pending = save.isPending || editor.isPending;
  function close() { if (pending) return; applyThemeToDom(useAuthStore.getState().themeMode); save.reset(); editor.reset(); if (guest) push({ title: guestAppearanceNotice, tone: "info" }); onClose(); }
  return <Drawer open={open} onOpenChange={next => { if (!next) close(); }} width={420} className="preferences-drawer" title="系统偏好与设置" description="个性化您的工作台外观、语言与系统偏好" footer={<div className="preferences-footer"><Button variant="ghost" disabled={pending} onClick={() => { preview("system"); editor.restoreDefaults(); }}>恢复默认设置</Button><Button variant="secondary" pending={pending} onClick={() => { editor.cancelPendingUpdates(); save.mutate({ identity: { ownerId: editor.ownerId, sessionEpoch: editor.sessionEpoch }, theme: draft }); }}>保存并应用配置</Button></div>}>
    <div className="preferences-sections">
      {!guest && <section><h3><Symbol>settings</Symbol>AI 模型与 API 调配</h3><p className="preference-note">添加自己的模型和语音转写服务，跨设备同步配置。</p><Button variant="outline" disabled={pending} onClick={() => setAISettings(true)}>管理 AI API</Button></section>}
      <AIProviderDialog open={aiSettings && open} onClose={() => setAISettings(false)} />
      {guest && <p className="preference-note" role="status">{guestAppearanceNotice}</p>}
      <section><h3><Symbol>translate</Symbol>语言与国际化</h3><p className="preference-note">当前界面使用简体中文，暂不支持切换语言。</p></section>
      <section><h3><Symbol>notifications_active</Symbol>系统通知与外部提醒</h3><div className="preference-box"><BrowserNotificationControls editor={editor} disabled={pending} /><label className="preference-switch-row preference-active-row"><span><strong>专注时段免打扰</strong><small>专注运行时静默普通同步提示，保留过载保护提醒</small></span><input type="checkbox" aria-label="专注时段免打扰" checked={editor.draft.quietDuringFocus} disabled={pending || editor.isLoading || (!editor.data && editor.isError)} onChange={event => editor.setDraft({ ...editor.draft, quietDuringFocus: event.target.checked })} /></label></div></section>
      <section><h3><Symbol>storage</Symbol>数据保留与清理</h3><p className="preference-note">{guest ? "登录后可配置生理数据的保留期限。" : "按期限自动清理原始生理样本；日程、目标与专注记录永久保留。"}</p>{!guest && <Button variant="outline" disabled={pending} onClick={() => setRetentionOpen(true)}>管理数据保留</Button>}</section>
      <RetentionDialog open={retentionOpen && open} onClose={() => setRetentionOpen(false)} />
      <section><h3><Symbol>palette</Symbol>外观模式与强调色</h3><div className="preference-segment preference-themes" aria-label="外观模式">{themes.map(theme => <button type="button" key={theme.value} className={draft === theme.value ? "selected" : ""} aria-label={theme.title} aria-pressed={draft === theme.value} disabled={save.isPending} onClick={() => preview(theme.value)}><Symbol>{theme.icon}</Symbol>{theme.title}</button>)}</div><div className="preference-palette-label"><span>强调主题色板</span><strong>深青色 (Deep Forest Teal)</strong></div><div className="preference-swatches">{swatches.map((swatch, index) => <button type="button" key={swatch.name} aria-label={swatch.name} title={`${swatch.name} · 当前服务器未提供保存接口`} disabled className={index === 0 ? "selected" : ""} style={{ backgroundColor: swatch.color }}>{index === 0 && <Symbol>check</Symbol>}</button>)}</div><p className="preference-unavailable">主题可预览并保存；强调色暂未提供账户保存接口。</p></section>
      <section><h3>专注与提前提示</h3><div className="preference-box">
        <label className="preference-switch-row preference-active-row"><span><strong>日程到点自动开始专注</strong><small>应用打开时生效，恢复缓冲除外；关闭后仍提前提示，会议可跳过。</small></span><input type="checkbox" aria-label="日程到点自动开始专注" checked={editor.draft.autoStartScheduledFocus} disabled={pending || editor.isLoading || (!editor.data && editor.isError)} onChange={event => editor.setDraft({ ...editor.draft, autoStartScheduledFocus: event.target.checked })}/></label>
        <label className="preference-switch-row"><span><strong>提前提示时长（分钟）</strong><small>1–30 分钟。日程自身提醒时长大于 0 时优先使用，否则回退至此设置。</small></span><input type="number" aria-label="提前提示时长（分钟）" min={1} max={30} step={1} value={editor.draft.focusLeadNoticeMinutes} disabled={pending || editor.isLoading || (!editor.data && editor.isError)} onChange={event => editor.setDraft({ ...editor.draft, focusLeadNoticeMinutes: Number(event.target.value) })}/></label>
      </div></section>
      <section><h3><Symbol>instant_mix</Symbol>时序引擎行为偏好</h3><div className="preference-box"><UnavailableSwitch title="开启紧急任务自动三方案推演" description="遭遇冲突事件时，预计算可比较的缓冲转移方案" /><div className="preference-locked"><div><strong>重排前显示代价比较确认</strong><span>严禁静默覆盖</span><p>任何时间表重排均须人工审视确认</p></div><Symbol>lock</Symbol></div><UnavailableSwitch title="日程写入自动创建撤销快照" description="每次重编排保存快照，支持安全回滚" /><p className="preference-unavailable">以上开关暂不可配置。方案比较、明确确认与救援快照由现有服务端规则执行。</p></div></section>
      <InlineError error={save.error ?? editor.error} />
    </div>
  </Drawer>;
}
