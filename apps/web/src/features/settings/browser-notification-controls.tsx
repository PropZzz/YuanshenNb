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
    {editor.draft.browserNotificationsEnabled && permission !== "granted" && <div className="preference-permission-note"><p>云端已保存提醒开关，此浏览器尚未获得可用通知权限，提醒暂未生效。</p><Button size="sm" variant="ghost" disabled={disabled} onClick={() => { requestVersion.current++; editor.setDraft(current => ({ ...current, browserNotificationsEnabled: false })); }}>关闭云端提醒开关</Button></div>}
    {asking && <Button size="sm" variant="ghost" onClick={() => { requestVersion.current++; setAsking(false); editor.setDraft(current => ({ ...current, browserNotificationsEnabled: false })); }}>取消开启桌面提醒</Button>}
    {message && <p className="preference-permission-note" role="status">{message}</p>}
    <p className="preference-note">桌面提醒仅在支持的桌面浏览器中、工作台页面保持打开时尝试发送；后台页面可能延迟，送达还取决于浏览器与系统设置。关闭页面后不会推送。</p>
  </div>;
}
