import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { useAuthStore } from "@/stores/auth-store";
import { broadcastBrowserNotificationPermission, getBrowserNotificationStatus } from "./use-browser-notifications";
import { isCurrentPreferencesIdentity, type usePreferencesEditor } from "./user-preferences";

export function BrowserNotificationControls({ editor, disabled: disabledByParent = false }: { editor: ReturnType<typeof usePreferencesEditor>; disabled?: boolean }) {
  const [permission, setPermission] = useState(getBrowserNotificationStatus);
  const [message, setMessage] = useState("");
  const [asking, setAsking] = useState(false);
  const active = useRef(false);
  const requestVersion = useRef(0);
  const guest = useAuthStore(state => state.status === "guest");
  const { ownerId, sessionEpoch } = editor;
  useEffect(() => {
    active.current = true;
    setPermission(getBrowserNotificationStatus()); setMessage(""); setAsking(false);
    const sync = () => setPermission(getBrowserNotificationStatus());
    window.addEventListener("focus", sync);
    return () => { active.current = false; requestVersion.current++; window.removeEventListener("focus", sync); };
  }, [ownerId, sessionEpoch]);
  async function toggle(next: boolean) {
    const requestedVersion = ++requestVersion.current, requestedReset = editor.getResetVersion();
    const isCurrentRequest = () => active.current && requestVersion.current === requestedVersion && editor.getResetVersion() === requestedReset && isCurrentPreferencesIdentity({ ownerId, sessionEpoch });
    setMessage("");
    if (!next) { editor.setDraft(current => ({ ...current, browserNotificationsEnabled: false })); return; }
    if (guest) {
      await editor.save({ ...editor.draft, browserNotificationsEnabled: true }).catch(() => undefined);
      return;
    }
    let status = getBrowserNotificationStatus();
    if (status === "unsupported") { setPermission(status); setMessage("当前浏览器不支持桌面提醒，请使用安全连接中的桌面浏览器。"); return; }
    if (status === "default") {
      setAsking(true);
      try { status = await Notification.requestPermission(); }
      catch { if (isCurrentRequest()) setMessage("浏览器未能申请通知权限，请检查浏览器设置后重试。"); return; }
      finally { if (active.current && requestVersion.current === requestedVersion && isCurrentPreferencesIdentity({ ownerId, sessionEpoch })) setAsking(false); }
    }
    if (!isCurrentRequest()) return;
    setPermission(status);
    broadcastBrowserNotificationPermission();
    if (status !== "granted") { setMessage("浏览器未授予通知权限，桌面提醒未开启。可在浏览器设置中允许后重试。"); return; }
    editor.setDraft(current => ({ ...current, browserNotificationsEnabled: true }));
  }
  const disabled = disabledByParent || asking || editor.isPending || editor.isLoading || (!editor.data && editor.isError);
  return <div className="browser-notification-controls">
    <label className="preference-switch-row preference-active-row"><span><strong>浏览器桌面提醒</strong><small>日程会前提醒与专注倒计时结束提醒</small></span><input type="checkbox" aria-label="浏览器桌面提醒" checked={editor.draft.browserNotificationsEnabled && permission === "granted" && !guest} disabled={disabled} onChange={event => { void toggle(event.target.checked); }} /></label>
    {editor.draft.browserNotificationsEnabled && permission !== "granted" && <div className="preference-permission-note"><p>提醒设置已保存，但此浏览器尚未允许通知，请先开启通知权限。</p><Button size="sm" variant="ghost" disabled={disabled} onClick={() => { requestVersion.current++; editor.setDraft(current => ({ ...current, browserNotificationsEnabled: false })); }}>关闭提醒</Button></div>}
    {asking && <Button size="sm" variant="ghost" onClick={() => { requestVersion.current++; setAsking(false); editor.setDraft(current => ({ ...current, browserNotificationsEnabled: false })); }}>取消开启桌面提醒</Button>}
    {message && <p className="preference-permission-note" role="status">{message}</p>}
    <p className="preference-note">请保持网页打开，关闭后无法提醒。后台提醒可能延迟，需浏览器和系统允许通知。</p>
  </div>;
}
