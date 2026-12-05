import { useState, type CSSProperties, type ReactNode } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { apiClient } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { assertSuccess, unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { Drawer } from "@/components/ui/drawer";
import { EmptyState, ErrorState, InlineError, LoadingState } from "@/components/ui/states";
import { useAuthStore } from "@/stores/auth-store";
import { dayRange, localDate, minuteLabel, shiftDay } from "@/lib/datetime";
import { categoryLabels, useSchedules } from "@/features/calendar/queries";
import { freshnessLabels, tierLabels, useEnergy, useEnergyProfile } from "@/features/energy/queries";
import { useWorkspaces } from "@/features/team/queries";
import { useReviewSummary } from "@/features/review/queries";
import { formatFocusMinutes } from "@/features/review/focus-trend";
import { ProfileWeek } from "./profile-week";
import { AuthSessions } from "./auth-sessions";
import { useProfileExport } from "./profile-export";
import { FocusPreferencesEditor } from "./focus-preferences-editor";
import { AccountSettings, RhythmSettings, WorkspacePrivacy } from "./settings-page";
import { PreferencesDrawer } from "./preferences-drawer";
import { useProfileAppearance, type ProfileTone } from "./profile-appearance";
import "./profile.css";

type Panel = "account" | "rhythm" | "privacy" | "badge" | "security";
function Symbol({ children }: { children: string }) { return <SemanticIcon name={children} />; }
function CardTitle({ title, description, icon, action }: { title: string; description: string; icon: string; action?: ReactNode }) {
  return <header className="profile-card-heading"><span className="profile-card-symbol"><Symbol>{icon}</Symbol></span><div><h2>{title}</h2><p>{description}</p></div>{action}</header>;
}

export function ProfilePage(props: { onOpenPreferences?: () => void } = {}) {
  const ownerId = useAuthStore(state => state.user?.id), epoch = useAuthStore(state => state.sessionEpoch);
  return <ProfileWorkspace key={`${ownerId}:${epoch}`} {...props} />;
}
function ProfileWorkspace({ onOpenPreferences }: { onOpenPreferences?: () => void } = {}) {
  const authUser = useAuthStore(state => state.user), cache = useQueryClient(), navigate = useNavigate();
  const me = useQuery({ queryKey: queryKeys.auth.me, queryFn: async () => unwrap(await apiClient.GET("/api/v1/auth/me")), staleTime: 60_000 });
  const user = me.data ?? authUser, timezone = user?.timezone ?? "Asia/Shanghai", day = localDate(new Date(), timezone), range = dayRange(day, timezone);
  const week = useReviewSummary(shiftDay(day, -6), day), exporter = useProfileExport();
  const weekRange = dayRange(shiftDay(day, -6), timezone, 7), weekSchedules = useSchedules(weekRange.from, weekRange.to);
  const energy = useEnergy(day), rhythm = useEnergyProfile(), schedules = useSchedules(range.from, range.to), workspaces = useWorkspaces();
  const [params, setParams] = useSearchParams(), panel = params.get("panel") as Panel | null;
  const [preferencesOpen, setPreferencesOpen] = useState(false), [logoutError, setLogoutError] = useState<unknown>(null), [loggingOut, setLoggingOut] = useState(false);
  const { appearance, update: updateAppearance, error: appearanceError } = useProfileAppearance(user?.id);
  function openPanel(next: Panel) { setParams(current => { current.set("panel", next); return current; }); }
  function closePanel() { setParams(current => { current.delete("panel"); return current; }, { replace: true }); }
  function openPreferences() { if (onOpenPreferences) onOpenPreferences(); else setPreferencesOpen(true); }
  async function logout() {
    setLoggingOut(true); setLogoutError(null);
    try { assertSuccess(await apiClient.POST("/api/v1/auth/logout", { body: {} })); useAuthStore.getState().clearSession(); cache.clear(); navigate("/login", { replace: true }); }
    catch (error) { setLogoutError(error); } finally { setLoggingOut(false); }
  }
  const items = (schedules.data?.items ?? []).filter(item => item.status !== "cancelled"), completed = items.filter(item => item.status === "completed").length;
  const totalMinutes = items.reduce((total, item) => total + item.durationMinutes, 0), completeRatio = items.length ? Math.round(completed / items.length * 100) : 0;
  const structure = Object.entries(categoryLabels).map(([category, label]) => ({ category, label, minutes: items.filter(item => item.category === category).reduce((sum, item) => sum + item.durationMinutes, 0) })).filter(item => item.minutes > 0);
  const panelTitle = panel === "account" ? "修改账户资料" : panel === "rhythm" ? "个人工作节律" : panel === "privacy" ? "团队共享范围" : panel === "badge" ? "数字工牌" : "账号安全审计";
  return <div className={`profile-page profile-tone-${appearance.tone} ${appearance.compact ? "profile-compact" : ""}`}>
    <section className="profile-identity surface-card"><div className="profile-identity-main"><div className="profile-avatar-wrap"><div className="profile-avatar">{user?.displayName.slice(0, 1) ?? "时"}</div><span title="当前已登录"><Symbol>verified</Symbol></span></div><div className="profile-identity-text"><div className="profile-name-line"><h1>{user?.displayName ?? "个人资料"}</h1><span className="profile-level">{energy.data ? tierLabels[energy.data.tier] : "正在读取认知档案"}</span><span className="profile-uid">UID: {user?.id.slice(0, 8) ?? "—"}</span></div><p><Symbol>workspace_premium</Symbol>{user?.email ?? "账号资料载入中"}</p><div className="profile-identity-meta"><span><Symbol>verified_user</Symbol>当前账户独立访问</span><span>时区: {timezone}</span></div></div><div className="profile-identity-actions"><Button variant="ghost" onClick={openPreferences}><Symbol>settings</Symbol>设置</Button><Button variant="ghost" pending={exporter.busy === "week"} disabled={!!exporter.busy && exporter.busy !== "week"} onClick={() => exporter.exportData("week")}><Symbol>download</Symbol>导出周报</Button><Button variant="ghost" onClick={() => openPanel("badge")}><Symbol>badge</Symbol>数字工牌</Button><Button variant="ghost" onClick={() => openPanel("account")}><Symbol>edit</Symbol>修改昵称</Button><Button variant="secondary" onClick={() => navigate("/login", { state: { from: "/profile" } })}><Symbol>switch_account</Symbol>切换账户</Button><Button variant="ghost" pending={loggingOut} onClick={() => void logout()}><Symbol>logout</Symbol>退出登录</Button></div></div><InlineError error={logoutError ?? (me.isError ? me.error : null)} />
      <div className="profile-metrics">{[{ label: "连续专注打卡", value: week.data ? `${week.data.focus.streakDays} 天` : "—", note: "截至今日 · 按专注开始日期统计" }, { label: "累积沉浸心流", value: week.data ? `${formatFocusMinutes(week.data.focus.totalFocusMinutes)} 分钟` : "—", note: "近 7 天 · 仅计已保存的真实专注片段" }, { label: "认知能量池状态", value: energy.data ? String(energy.data.score) : "—", note: energy.data ? freshnessLabels[energy.data.dataFreshness] : "等待服务端数据" }, { label: "今日日程进度", value: schedules.data ? `${completed}/${items.length}` : "—", note: "已完成 / 今日有效安排" }].map(metric => <div key={metric.label}><p>{metric.label}</p><strong>{metric.value}</strong><span>{metric.note}</span></div>)}</div>
    </section>
    <InlineError error={exporter.error} />{exporter.notice && <p className="notice" role="status">{exporter.notice}</p>}
    <div className="profile-analytics"><ProfileWeek summary={week.data} pending={week.isPending} error={week.error} retry={() => { void week.refetch(); void weekSchedules.refetch(); }} plannedItems={weekSchedules.data?.items ?? []} plansPending={weekSchedules.isPending} plansError={weekSchedules.error} />
      <div className="profile-donut-stack"><section className="surface-card profile-completion"><div><p>今日日程完成率</p><strong>{schedules.data ? `${completeRatio}%` : "—"}</strong><small>{items.length ? `${completed} 项已完成 · ${items.length} 项安排` : "今日尚未安排日程"}</small></div><div className="profile-progress-ring" style={{ "--profile-progress": `${completeRatio}%` } as CSSProperties}><span>{schedules.data ? `${completeRatio}%` : "—"}</span></div></section><section className="surface-card profile-structure"><div className="profile-structure-title"><h3>认知时间结构分布</h3><span>今日计划 {totalMinutes}m</span></div><div className="profile-structure-content"><div className="profile-structure-icon"><Symbol>pie_chart</Symbol></div><div>{structure.length ? structure.map(item => <div className="profile-structure-row" key={item.category}><i className={`profile-category-${item.category}`} /><span>{item.label}</span><strong>{item.minutes}m</strong></div>) : <p>暂无可统计的今日计划</p>}<small>按日程计划时长汇总，非实际认知消耗</small></div></div></section></div>
    </div>
    <div className="profile-preference-grid">
      <section className="surface-card profile-module"><CardTitle icon="timer" title="番茄钟与认知节律微调" description="调整专注与恢复的工作节奏" action={<Button variant="ghost" size="sm" onClick={() => openPanel("rhythm")}>工作节律<Symbol>chevron_right</Symbol></Button>} /><FocusPreferencesEditor /><div className="profile-rhythm-summary"><Symbol>schedule</Symbol>{rhythm.data ? `${minuteLabel(rhythm.data.workStartMinute)}–${minuteLabel(rhythm.data.workEndMinute)} · 恢复 ${rhythm.data.minRecoveryBufferMin}m` : "工作节律载入中"}</div></section>
      <section className="surface-card profile-module"><CardTitle icon="shield" title="免打扰与认知护盾策略" description="为深度专注减少打扰，保留必要的协作边界" /><p className="profile-unavailable">专注时段免打扰可在左侧番茄钟偏好中保存；浏览器桌面提醒由系统偏好管理，开启时才请求本机授权。</p><Button variant="outline" onClick={openPreferences}><Symbol>notifications_active</Symbol>设置浏览器桌面提醒</Button><p className="profile-unavailable">网页不会修改系统免打扰或拦截其他应用。已有保护窗口由服务端排会与救援规则使用。</p><Button variant="outline" onClick={() => openPanel("privacy")}><Symbol>lock</Symbol>管理团队隐私范围</Button></section>
      <section className="surface-card profile-module"><CardTitle icon="sync" title="日历与外部协同双向同步" description="日程数据来源与外部日历接入状态" /><div className="profile-service-list"><div><span className="profile-service-icon"><Symbol>storage</Symbol></span><div><strong>账户日程服务</strong><small>{schedules.isError ? "当前读取失败，可前往日历重试" : schedules.data ? `已读取 ${items.length} 条今日安排` : "正在读取日程状态…"}</small></div><span className="badge">{schedules.data ? "账户数据" : "待读取"}</span></div><div><span className="profile-service-icon"><Symbol>calendar_month</Symbol></span><div><strong>ICS 日历文件</strong><small>文件解析与逐项预览后再创建日程</small></div><Link to="/integrations" className="button button-secondary button-sm">导入 .ics</Link></div></div><p className="profile-unavailable">通过账户服务同步日程，或从 ICS 文本 / 文件核对后导入；没有外部在线日历授权。</p></section>
      <section className="surface-card profile-module"><CardTitle icon="keyboard" title="工作台外观与快捷指令" description="本页色调与密度仅保存在当前浏览器" /><div className="profile-tone-picker"><p>沉浸色彩氛围</p><div>{[{ tone: "teal", title: "深青原色" }, { tone: "gray", title: "沉静冷灰" }, { tone: "jade", title: "墨玉青绿" }].map(option => <button type="button" key={option.tone} aria-pressed={appearance.tone === option.tone} onClick={() => updateAppearance({ tone: option.tone as ProfileTone })}><i className={`profile-tone-dot-${option.tone}`} />{option.title}</button>)}</div></div><label className="profile-compact-toggle"><span><strong>紧凑工作台模式</strong><small>调整工作台间距与卡片密度 · 仅此浏览器</small></span><input type="checkbox" checked={appearance.compact} onChange={event => updateAppearance({ compact: event.target.checked })} /></label><div className="profile-keyboard-list"><div><span>调出日程救援方案</span><kbd>Alt + S</kbd></div><div><span>快速捕捉零碎念头</span><kbd>Ctrl + Shift + K</kbd></div><div><span>切换微任务看板</span><kbd>Ctrl + Shift + B</kbd></div></div>{appearanceError && <p role="status" className="profile-unavailable">{appearanceError}</p>}</section>
    </div>
    <section className="profile-data-sovereignty"><div><span className="profile-card-symbol"><Symbol>shield</Symbol></span><div><h2>数据保存与隐私</h2><p>日程、目标、微任务、心境与工作节律保存在当前账户的云端。专注片段和番茄钟、免打扰、提醒偏好也随账户保存；通知权限由各浏览器单独授权。界面色调、紧凑模式与编辑器草稿仅保存在当前浏览器。数据副本包含近 62 天日程与近 7 天复盘等下列范围，文件不含密码哈希或身份令牌。</p></div></div><div><Button variant="ghost" pending={exporter.busy === "account"} disabled={!!exporter.busy && exporter.busy !== "account"} onClick={() => exporter.exportData("account")}><Symbol>key</Symbol>导出完整数据副本</Button><Button variant="ghost" onClick={() => openPanel("security")}><Symbol>policy</Symbol>账号安全审计</Button><Link to="/diagnostics" className="button button-ghost"><Symbol>terminal</Symbol>高级诊断与日志</Link></div></section>
    <Drawer open={!!panel && ["account", "rhythm", "privacy", "badge", "security"].includes(panel)} onOpenChange={next => { if (!next) closePanel(); }} title={panelTitle} description={panel === "badge" ? "由当前登录账户资料生成，未填充外部身份或职业信息。" : panel === "security" ? "核对当前账户的活跃登录会话；确认后可远程撤销其他设备的刷新权限。" : "修改会在保存成功后更新当前账户。"} width={panel === "badge" ? 420 : 520} className="profile-details-drawer">
      {panel === "account" && (me.isPending ? <LoadingState label="正在读取账户资料" /> : me.isError ? <ErrorState error={me.error} retry={() => void me.refetch()} /> : <AccountSettings key={me.data.id} user={me.data} />)}
      {panel === "rhythm" && (rhythm.isPending ? <LoadingState label="正在读取工作节律" /> : rhythm.isError ? <ErrorState error={rhythm.error} retry={() => void rhythm.refetch()} /> : <RhythmSettings key={rhythm.data.userId} profile={rhythm.data} timezone={timezone} />)}
      {panel === "privacy" && (workspaces.isPending ? <LoadingState label="正在读取团队共享范围" /> : workspaces.isError ? <ErrorState error={workspaces.error} retry={() => void workspaces.refetch()} /> : workspaces.data.workspaces.length ? workspaces.data.workspaces.map(workspace => <WorkspacePrivacy key={workspace.id} workspace={workspace} />) : <EmptyState title="还没有加入团队" description="加入工作区后，可分别设置忙闲、精力等级或日程标题的共享范围。" action="前往团队" to="/team" />)}
      {panel === "badge" && <div className="profile-digital-badge"><div><Symbol>badge</Symbol><span>时序智配 · 数字工牌</span></div><span className="profile-avatar">{user?.displayName.slice(0, 1)}</span><h2>{user?.displayName}</h2><p>{user?.email}</p><dl><div><dt>账户ID</dt><dd>{user?.id}</dd></div><div><dt>所在时区</dt><dd>{timezone}</dd></div><div><dt>创建时间</dt><dd>{user ? localDate(user.createdAt, timezone) : "—"}</dd></div></dl><small>仅含真实账户资料，不含生理样本、会话令牌或其他成员信息。</small></div>}
      {panel === "security" && <AuthSessions timezone={timezone} />}
    </Drawer>
    {!onOpenPreferences && <PreferencesDrawer open={preferencesOpen} onClose={() => setPreferencesOpen(false)} />}
  </div>;
}
