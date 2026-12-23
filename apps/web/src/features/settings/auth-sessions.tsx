import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { assertSuccess, unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { EmptyState, ErrorState, InlineError, LoadingState, Notice } from "@/components/ui/states";
import { assertPlanningIdentity, usePlanningIdentity } from "@/features/planning/queries";
import { useAuthStore } from "@/stores/auth-store";

export function AuthSessions({ timezone }: { timezone: string }) {
  const identity = usePlanningIdentity(), cache = useQueryClient(), guest = useAuthStore(state => state.status === "guest");
  const key = queryKeys.auth.sessions(identity.ownerId, identity.epoch);
  const [selected, setSelected] = useState<ApiComponents["AuthSessionDTO"] | null>(null), [notice, setNotice] = useState("");
  const mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  function assertCurrent() { assertPlanningIdentity(identity); if (!mounted.current) throw new Error("页面已关闭，请重新核对设备会话。"); }
  const sessions = useQuery({ queryKey: key, staleTime: 0, retry: false, queryFn: async ({ signal }) => {
    assertCurrent(); const result = unwrap(await apiClient.GET("/api/v1/auth/sessions", { signal })); assertCurrent();
    if (!Array.isArray(result.items)) throw new Error("会话列表格式异常，请刷新重试。");
    return result;
  } });
  const revoke = useMutation({ retry: false, networkMode: "always", mutationFn: async (familyId: string) => {
    assertCurrent();
    assertSuccess(await apiClient.DELETE("/api/v1/auth/sessions/{familyId}", { params: { path: { familyId } } }));
    assertCurrent();
  }, onSuccess: async () => {
    setSelected(null); setNotice("已停止该设备续期登录，现有登录到期后需重新登录。");
    await cache.invalidateQueries({ queryKey: key });
  } });
  const format = (instant: string) => new Intl.DateTimeFormat("zh-CN", { timeZone: timezone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(new Date(instant));
  return <div className="profile-session-audit">
    <p className="profile-unavailable">显示仍有效的登录记录，列表不代表设备当前在线。</p>
    {guest && <Notice>此处为示例登录记录。</Notice>}
    {notice && <Notice>{notice}</Notice>}
    {sessions.isPending ? <LoadingState label="正在加载登录记录" /> : sessions.isError ? <ErrorState error={sessions.error} retry={() => void sessions.refetch()} /> : sessions.data.items.length ? <ul className="profile-session-list">{sessions.data.items.map(session => <li key={session.familyId}>
      <header><h3>{session.deviceName || "未命名设备"}</h3>{session.current && <span className="badge">{guest ? "当前演示会话" : "当前设备"}</span>}</header>
      <dl><div><dt>首次登录</dt><dd><time dateTime={session.createdAt}>{format(session.createdAt)}</time></dd></div><div><dt>最近续期</dt><dd><time dateTime={session.lastRefreshedAt}>{format(session.lastRefreshedAt)}</time></dd></div><div><dt>过期时间</dt><dd><time dateTime={session.expiresAt}>{format(session.expiresAt)}</time></dd></div></dl>
      {!session.current && <Button variant="outline" disabled={revoke.isPending} onClick={() => { revoke.reset(); setNotice(""); setSelected(session); }} aria-label={`停止此设备续期：${session.deviceName || "未命名设备"}`}>停止此设备续期</Button>}
      {selected?.familyId === session.familyId && <div className="profile-session-confirm" role="group" aria-label={`确认撤销 ${session.deviceName || "未命名设备"}`}><p>此设备现有登录到期后需重新登录。确认停止自动续期？</p><div><Button variant="danger" pending={revoke.isPending} onClick={() => revoke.mutate(session.familyId)}>确认停止续期</Button><Button variant="ghost" disabled={revoke.isPending} onClick={() => { setSelected(null); revoke.reset(); }}>保留登录</Button></div></div>}
    </li>)}</ul> : <EmptyState title="暂无登录记录" description="此列表仅显示可续期的有效登录记录。" />}
    <InlineError error={revoke.error} />
    <p className="profile-unavailable">停止续期不会立即退出该设备，现有登录将在到期后失效。</p>
  </div>;
}
