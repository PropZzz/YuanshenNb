import { FocusAutoStartHost, FocusAutoStartOutlet } from "@/features/focus/focus-auto-start";
import { lazy, Suspense, useEffect, useId, useMemo, useRef, useState, type ReactNode, type MouseEvent } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, LayoutGroup, useReducedMotion } from "motion/react";
import * as m from "motion/react-m";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router-dom";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { useRouteMotion } from "./use-route-motion";
import { apiClient } from "@/api/client";
import { errorMessage, unwrap } from "@/api/unwrap";
import { queryKeys } from "@/api/query-keys";
import { useRealtime } from "@/api/use-realtime";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { useToast } from "@/components/ui/toast";
import { BatteryCharging, CalendarPlus, Command, PanelLeftClose, PanelLeftOpen, Search } from "@/components/ui/reference-icons";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { localDate } from "@/lib/datetime";
import { AuthModal } from "@/features/auth/auth-page";
import { freshnessLabels, useEnergy } from "@/features/energy/queries";
import { PreferencesDrawer } from "@/features/settings/preferences-drawer";
import { useProfileAppearance } from "@/features/settings/profile-appearance";
import { useBrowserNotifications } from "@/features/settings/use-browser-notifications";
import { useAuthStore } from "@/stores/auth-store";
import { useNetworkStatus } from "@/lib/use-network-status";
import { AICaptureFab } from "@/features/capture/ai-capture-fab";

const AssistantModal = lazy(() => import("@/features/assistant/assistant-modal").then(module => ({ default: module.AssistantModal })));

const navItems = [
  { to: "/focus", label: "专注", icon: "timer", group: "今天" },
  { to: "/calendar", label: "智能日历", icon: "calendar_today", group: "" },
  { to: "/energy", label: "精力与心情", icon: "zap", group: "" },
  { to: "/microtasks", label: "微任务", icon: "checklist", group: "规划" },
  { to: "/goals", label: "目标", icon: "flag", group: "" },
  { to: "/team", label: "团队", icon: "group", group: "协作" },
  { to: "/review", label: "智能复盘", icon: "insights", group: "系统" },
  { to: "/diagnostics", label: "连接与设备", icon: "hub", group: "" },
  { to: "/profile", label: "我的", icon: "person", group: "" },
];
const mobilePaths = ["/focus", "/calendar", "/energy", "/team", "/profile"];
const desktopParent: Record<string, string> = { "/bluetooth": "/diagnostics", "/settings": "/profile", "/integrations": "/calendar" };
const mobileParent: Record<string, string> = { "/goals": "/profile", "/review": "/profile", "/diagnostics": "/profile", "/microtasks": "/profile", "/bluetooth": "/profile", "/settings": "/profile", "/integrations": "/calendar" };
function Symbol({ name }: { name: string }) { return <SemanticIcon name={name} />; }

type CommandAction = "theme" | "preferences" | "account" | "exitGuest" | "refresh" | "shortcuts" | "capture";
type WorkbenchCommand = { label: string; group: string; icon: string; keywords?: string } & (
  { kind: "route"; path: string } | { kind: "action"; action: CommandAction }
);
const routeCommands: WorkbenchCommand[] = [
  { path: "/focus", label: "专注", group: "今天", icon: "timer" },
  { path: "/calendar", label: "智能日历", group: "今天", icon: "calendar_today" },
  { path: "/energy", label: "精力与心情", group: "今天", icon: "zap" },
  { path: "/microtasks", label: "微任务", group: "规划", icon: "checklist" },
  { path: "/goals", label: "目标", group: "规划", icon: "flag" },
  { path: "/team", label: "团队", group: "协作", icon: "group" },
  { path: "/review", label: "智能复盘", group: "系统", icon: "insights" },
  { path: "/diagnostics", label: "连接与设备", group: "系统", icon: "hub" },
  { path: "/profile", label: "我的", group: "系统", icon: "person" },
  { path: "/integrations", label: "日历与文本导入", group: "智能日历", icon: "apps" },
  { path: "/bluetooth", label: "蓝牙设备", group: "连接与设备", icon: "hub" },
  { path: "/settings", label: "账户设置", group: "我的", icon: "settings" },
  { path: "/calendar?new=1", label: "新增日程", group: "快捷操作", icon: "add" },
  { path: "/calendar?rescue=1", label: "查看日程救援方案", group: "快捷操作 · Alt+S", icon: "shield" },
  { path: "/microtasks?panel=capture", label: "快速捕获微任务", group: "快捷操作 · Ctrl/Cmd+Shift+K", icon: "add_task" },
].map(command => ({ ...command, kind: "route" as const }));
const actionCommands: WorkbenchCommand[] = [
  { kind: "action", action: "capture", label: "打开 AI 调度助手", group: "快捷操作 · Ctrl/Cmd+Shift+A", icon: "add_task", keywords: "capture AI 语音 图片" },
  { kind: "action", action: "theme", label: "切换深色 / 浅色外观", group: "外观与设置", icon: "palette", keywords: "theme dark light 主题" },
  { kind: "action", action: "preferences", label: "打开偏好设置", group: "外观与设置", icon: "settings", keywords: "preferences" },
  { kind: "action", action: "account", label: "切换账户 / 登录正式账号", group: "账户", icon: "switch_account", keywords: "account login" },
  { kind: "action", action: "exitGuest", label: "退出游客预览", group: "账户", icon: "logout", keywords: "guest" },
  { kind: "action", action: "refresh", label: "刷新当前页面数据", group: "视图操作", icon: "sync", keywords: "reload refresh" },
  { kind: "action", action: "shortcuts", label: "查看快捷键速查", group: "帮助", icon: "keyboard", keywords: "? shortcuts 键盘" },
];
const shortcutGroups = [
  { title: "全局导航与动作", items: [
    ["Ctrl / ⌘ + K", "全局命令面板"], ["?", "快捷键速查"], ["Alt + S", "日程救援"],
    ["Ctrl / ⌘ + Shift + K", "快速捕获微任务"], ["Ctrl / ⌘ + Shift + B", "前往微任务"], ["Esc", "关闭当前浮层或退出沉浸"],
    ["Ctrl / ⌘ + Shift + A", "打开 AI 调度助手"],
  ] },
  { title: "智能日历", items: [
    ["↑ / ↓", "选择 15 分钟时段"], ["← / →", "切换日期"], ["Home / End", "跳转首尾时段"],
    ["Enter", "新建或打开选中日程"], ["Delete / Backspace", "对选中日程发起删除确认"],
  ] },
];

export function AppShell({ children, previewLocked = false }: { children: ReactNode; previewLocked?: boolean }) {
  const user = useAuthStore(state => state.user);
  const authenticated = useAuthStore(state => state.status === "authenticated");
  const guest = useAuthStore(state => state.status === "guest");
  const cache = useQueryClient();
  const { push } = useToast();
  const userId = user?.id;
  const timezone = user?.timezone ?? "Asia/Shanghai";
  useProfileAppearance(userId);
  const location = useLocation(), navigate = useNavigate(), realtime = useRealtime(previewLocked);
  const online = useNetworkStatus(authenticated && !previewLocked);
  const browserNotifications = useBrowserNotifications(previewLocked);
  const [params, setParams] = useSearchParams();
  const [collapsed, setCollapsed] = useState(false);
  useEffect(() => {
    const compact = window.matchMedia?.("(min-width: 761px) and (max-width: 1120px)");
    if (!compact) return;
    const sync = () => setCollapsed(compact.matches);
    sync();
    compact.addEventListener?.("change", sync);
    return () => compact.removeEventListener?.("change", sync);
  }, []);
  const [commandOpen, setCommandOpen] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [captureOpen, setCaptureOpen] = useState(false);
  const assistantOrigin = useRef<HTMLElement | null>(null);
  const launchRequest = useAssistantBridgeStore(state => state.launchRequest);
  useEffect(() => {
    useAssistantBridgeStore.getState().syncContext({ activeRoute: location.pathname });
  }, [location.pathname, userId]);
  useEffect(() => {
    if (authenticated && launchRequest && !previewLocked) setCaptureOpen(true);
  }, [authenticated, launchRequest, previewLocked]);
  const [commandSearch, setCommandSearch] = useState("");
  const [activeIndex, setActiveIndex] = useState(0);
  const [switchAccountOpen, setSwitchAccountOpen] = useState(false);
  const [switchAccountMode, setSwitchAccountMode] = useState<"login" | "register">("login");
  const themeSaving = useRef(false);
  const commandButton = useRef<HTMLButtonElement>(null);
  const commandOrigin = useRef<HTMLElement | null>(null);
  const accountOrigin = useRef<HTMLElement | null>(null);
  const pendingCommand = useRef<(() => void) | null>(null);
  const commandHandoff = useRef<number | null>(null);

  const shellRef = useRef<HTMLDivElement>(null);
  const main = useRef<HTMLElement>(null), previousPath = useRef(location.pathname);
  const energyDay = previewLocked || (!authenticated && !guest) ? "" : localDate(new Date(), timezone);
  const energy = useEnergy(energyDay);
  const { surfaceRef, go } = useRouteMotion();
  const navigationId = useId(), reducedMotion = useReducedMotion();
  const selectionTransition = reducedMotion
    ? { duration: 0 }
    : { type: "spring" as const, bounce: 0, visualDuration: 0.24 };
  const desktopPath = desktopParent[location.pathname] ?? location.pathname;
  const mobilePath = mobileParent[location.pathname] ?? location.pathname;
  // Blocking interactions must not scale the live page and its fixed navigation.
  const modalRecessed = Boolean(previewLocked || switchAccountOpen);

  function openCapture() {
    if (useAuthStore.getState().status !== "authenticated") { switchAccount(); return; }
    assistantOrigin.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    setCaptureOpen(true);
  }

  useEffect(() => {
    const node = shellRef.current;
    if (!node) return;
    if (modalRecessed) {
      node.setAttribute("inert", "");
    } else {
      node.removeAttribute("inert");
    }
  }, [modalRecessed]);

  useEffect(() => () => {
    if (commandHandoff.current !== null) window.cancelAnimationFrame(commandHandoff.current);
    pendingCommand.current = null;
  }, []);

  function openCommands() {
    const focused = document.activeElement;
    commandOrigin.current = focused instanceof HTMLElement && focused !== document.body ? focused : commandButton.current;
    setCommandSearch("");
    setActiveIndex(0);
    setCommandOpen(true);
  }

  function finishCommandClose() {
    const run = pendingCommand.current;
    pendingCommand.current = null;
    if (!run) return;
    // Let the outgoing focus trap unmount before the next dialog records its opener.
    commandHandoff.current = window.requestAnimationFrame(() => {
      commandHandoff.current = null;
      const origin = commandOrigin.current?.isConnected ? commandOrigin.current : commandButton.current;
      origin?.focus({ preventScroll: true });
      run();
    });
  }

  function followLink(event: MouseEvent<HTMLDivElement>) {
    if (previewLocked) return;
    if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
    const link = event.target instanceof Element ? event.target.closest("a") : null;
    if (!link || link.hasAttribute("download") || (link.target && link.target !== "_self") || link.getAttribute("href")?.startsWith("#")) return;
    const url = new URL(link.href);
    if (url.origin !== window.location.origin) return;
    event.preventDefault();
    go(url.pathname + url.search + url.hash);
  }

  useEffect(() => {
    if (previewLocked) return;
    if (previousPath.current === location.pathname) return;
    previousPath.current = location.pathname;
    window.scrollTo(0, 0);
    if (!document.querySelector('[role="dialog"]:not([aria-modal="false"])')) main.current?.focus({ preventScroll: true });
  }, [location.pathname, previewLocked]);

  useEffect(() => {
    if (previewLocked) return;
    function shortcut(event: KeyboardEvent) {
      if (event.defaultPrevented || event.isComposing || event.repeat || document.querySelector('[role="dialog"]:not([aria-modal="false"])')) return;
      const target = event.target instanceof Element ? event.target : null;
      if (target?.closest('input,textarea,select,[contenteditable="true"],[role="combobox"],[data-floating-menu="true"]')) return;
      const key = event.key.toLowerCase();
      if (event.altKey && !event.ctrlKey && !event.metaKey && key === "s") { event.preventDefault(); go("/calendar?rescue=1"); }
      if ((event.ctrlKey || event.metaKey) && event.shiftKey && key === "k") { event.preventDefault(); go("/microtasks?panel=capture"); }
      if ((event.ctrlKey || event.metaKey) && event.shiftKey && key === "a") { event.preventDefault(); openCapture(); }
      if ((event.ctrlKey || event.metaKey) && event.shiftKey && key === "b") { event.preventDefault(); go("/microtasks"); }
      if ((event.ctrlKey || event.metaKey) && !event.shiftKey && key === "k") {
        event.preventDefault();
        openCommands();
      }
      if (event.key === "?" && !event.ctrlKey && !event.metaKey && !event.altKey) {
        event.preventDefault();
        setShortcutsOpen(true);
      }
    }
    window.addEventListener("keydown", shortcut);
    return () => window.removeEventListener("keydown", shortcut);
  }, [go, previewLocked]);

  const filteredCommands = useMemo(() => {
    const commands = [...routeCommands, ...actionCommands.filter(command => command.kind !== "action" || command.action !== "exitGuest" || guest)];
    const query = commandSearch.trim().toLocaleLowerCase();
    return query ? commands.filter(command => `${command.label} ${command.group} ${command.keywords ?? ""}`.toLocaleLowerCase().includes(query)) : commands;
  }, [commandSearch, guest]);

  useEffect(() => {
    setActiveIndex(0);
  }, [commandSearch, commandOpen]);

  const health = useQuery({
    queryKey: ["system", "health"],
    queryFn: async () => unwrap(await apiClient.GET("/api/v1/health")),
    retry: 1,
    staleTime: 30_000,
    enabled: !previewLocked && (authenticated || guest),
  });

  const active = navItems.find(item => item.to === location.pathname);
  const connectionState = previewLocked || guest || !authenticated
    ? "is-neutral"
    : !online || health.isError
      ? "is-offline"
      : health.isPending || realtime.state !== "connected"
        ? "is-reconnecting"
        : "is-connected";
  const extraLabels: Record<string, string> = { "/energy": "精力与心情", "/bluetooth": "蓝牙设备", "/settings": "账户设置", "/integrations": "日历与文本导入" };
  const label = previewLocked ? "登录" : active?.label ?? extraLabels[location.pathname] ?? "时间工作台";
  function preferences(open: boolean) {
    const next = new URLSearchParams(params);
    if (open) next.set("preferences", "1");
    else next.delete("preferences");
    setParams(next, { replace: !open });
  }
  function switchAccount() {
    accountOrigin.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    setSwitchAccountMode("login");
    setSwitchAccountOpen(true);
  }
  function exitGuestPreview() {
    cache.clear();
    useAuthStore.getState().exitGuestPreview();
    navigate("/login", { replace: true });
  }
  async function toggleTheme() {
    const session = useAuthStore.getState();
    const next = document.documentElement.classList.contains("dark") ? "light" : "dark";
    if (session.status === "guest") {
      session.setThemeMode(next);
      push({ title: "已切换当前浏览外观（游客模式不保存到服务器）", tone: "info" });
      return;
    }
    if (!online || !navigator.onLine) {
      push({ title: "当前已离线，无法保存账户外观，请联网后重试", tone: "error" });
      return;
    }
    if (session.status !== "authenticated" || !session.user) {
      push({ title: "请登录后保存账户外观", tone: "error" });
      return;
    }
    if (themeSaving.current) return;
    themeSaving.current = true;
    const currentSession = () => {
      const current = useAuthStore.getState();
      return current.status === "authenticated" && current.sessionEpoch === session.sessionEpoch && current.user?.id === session.user?.id ? current : null;
    };
    try {
      const updated = unwrap(await apiClient.PATCH("/api/v1/auth/me", { body: { themeMode: next } }));
      const current = currentSession();
      if (!current?.accessToken || updated.id !== current.user?.id) return;
      current.setSession(current.accessToken, updated);
      cache.setQueryData(queryKeys.auth.me, updated);
      push({ title: `已切换为${next === "dark" ? "深色" : "浅色"}外观并保存到账户`, tone: "success" });
    } catch (error) {
      if (currentSession()) push({ title: errorMessage(error), tone: "error" });
    } finally {
      themeSaving.current = false;
    }
  }
  function executeCommand(command: WorkbenchCommand) {
    setCommandOpen(false);
    if (command.kind === "route") { go(command.path); return; }
    if (["preferences", "account", "shortcuts", "capture"].includes(command.action)) {
      pendingCommand.current = () => executeAction(command.action);
      return;
    }
    executeAction(command.action);
  }
  function executeAction(action: CommandAction) {
    switch (action) {
      case "theme": void toggleTheme(); break;
      case "preferences": preferences(true); break;
      case "account": switchAccount(); break;
      case "exitGuest": if (useAuthStore.getState().status === "guest") exitGuestPreview(); break;
      case "refresh":
        void cache.invalidateQueries();
        push({ title: "正在刷新当前视图数据", tone: "info" });
        break;
      case "shortcuts": setShortcutsOpen(true); break;
      case "capture": openCapture(); break;
    }
  }

  return (
    <FocusAutoStartHost enabled={!previewLocked}><LayoutGroup id={navigationId}>
      <div
        ref={shellRef}
        className={`workbench-shell ${collapsed ? "sidebar-collapsed" : ""} ${previewLocked ? "is-recessed" : ""}`}
        aria-hidden={modalRecessed || undefined}
        onClickCapture={followLink}
      >
        <a href="#main-content" className="skip-link">跳到主要内容</a>
        <aside className="workbench-sidebar">
          <div className="sidebar-brand-row">
            <Link to="/focus" className="sidebar-brand">
              <img src="/brand-logo.png" alt="" width={32} height={32} />
              <div><strong>时序智配</strong><span>时间工作台</span></div>
            </Link>
            <button
              type="button"
              className="sidebar-collapse"
              aria-label={collapsed ? "展开侧栏" : "折叠侧栏"}
              aria-pressed={collapsed}
              title={collapsed ? "展开侧栏" : "折叠侧栏"}
              onClick={() => setCollapsed(value => !value)}
            >
              <AnimatePresence initial={false} mode="popLayout">
                <m.span
                  key={collapsed ? "open" : "close"}
                  className="inline-flex items-center justify-center"
                  initial={reducedMotion ? { opacity: 0 } : { opacity: 0, scale: 0.25, filter: "blur(4px)" }}
                  animate={{ opacity: 1, scale: 1, filter: "blur(0px)" }}
                  exit={reducedMotion ? { opacity: 0 } : { opacity: 0, scale: 0.25, filter: "blur(4px)" }}
                  transition={reducedMotion ? { duration: 0.08 } : { type: "spring", duration: 0.3, bounce: 0 }}
                >
                  {collapsed ? <PanelLeftOpen size={17} /> : <PanelLeftClose size={17} />}
                </m.span>
              </AnimatePresence>
            </button>
          </div>
          <nav className="sidebar-navigation" aria-label="主导航">
            {navItems.map(({ to, label: title, icon, group }) => {
              const selected = !previewLocked && desktopPath === to;
              return (
                <div key={to} className={group ? "nav-section-start" : undefined}>
                  {group && <p className="nav-group">{group}</p>}
                  <Link
                    to={to}
                    title={collapsed ? title : undefined}
                    aria-label={title}
                    aria-current={selected ? "page" : undefined}
                    className={`sidebar-link ${selected ? "active" : ""}`}
                  >
                    {selected && (
                      <m.span
                        layoutId="workbench-nav-active"
                        initial={false}
                        aria-hidden="true"
                        className="nav-active-indicator"
                        transition={selectionTransition}
                      />
                    )}
                    <Symbol name={icon} />
                    <span className="nav-label">{title}</span>
                  </Link>
                </div>
              );
            })}
          </nav>
          <div className="sidebar-bottom">
            <button
              type="button"
              className="sidebar-account-switch"
              disabled={previewLocked}
              title={guest ? "登录正式账号" : "切换账户"}
              aria-label={guest ? "登录正式账号" : "切换账户"}
              onClick={switchAccount}
            >
              <span className="avatar" aria-hidden="true">{user?.displayName?.slice(0, 1) || "时"}</span>
              <div>
                <strong>{previewLocked ? "等待验证" : user?.displayName ?? "工作台账户"}</strong>
                <small>{guest ? "登录正式账号" : "切换账户"}</small>
              </div>
              <Symbol name="switch_account" />
            </button>
          </div>
        </aside>

        <div className="workbench-main">
          <header className="workbench-topbar">
            <div className="topbar-breadcrumb">
              <span className="mobile-wordmark">时序智配</span>
              <div className="desktop-breadcrumb">时序智配 <span>/</span> <strong>{label}</strong></div>
              <span role="status" aria-label={guest ? "游客预览，示例数据只读" : undefined} title={guest ? "示例数据 · 只读浏览" : undefined} className={`connection-pill ${connectionState}`}>
                <i className="status-dot" aria-hidden="true" />
                {previewLocked
                  ? "等待登录验证"
                  : guest ? "游客" : !online ? "离线" : health.isPending
                    ? "正在连接"
                    : health.isError
                      ? "服务暂不可用"
                      : realtime.state === "connected"
                        ? "实时同步已连接"
                        : "实时同步重连中"}
              </span>
            </div>
            <div className="topbar-actions">
              {authenticated && <AICaptureFab onClick={openCapture} />}
              <Link
                className="energy-pill"
                to="/energy"
                aria-label={!previewLocked && energy.data ? `今日精力 ${energy.data.score} 分，${freshnessLabels[energy.data.dataFreshness]}` : "查看精力状态"}
              >
                <BatteryCharging size={16} />
                <span>精力</span>
                <strong>{!previewLocked ? (energy.data?.score ?? "—") : "—"}</strong>
              </Link>
              <Button
                ref={commandButton}
                variant="outline"
                className="topbar-command"
                aria-label="打开全局命令面板"
                disabled={previewLocked}
                onClick={openCommands}
              >
                <Command size={15} />
                <span>命令</span>
                <kbd>Ctrl / ⌘ K</kbd>
              </Button>
              {location.pathname !== "/calendar" && <Button variant="secondary" className="topbar-add" disabled={previewLocked} onClick={() => navigate("/calendar?new=1")}>
                <CalendarPlus size={16} />
                <span>新增日程</span>
              </Button>}
              <Button variant="outline" aria-label="设置" disabled={previewLocked} onClick={() => preferences(true)}>
                <Symbol name="settings" />
              </Button>
              {location.pathname !== "/calendar" && <Button variant="secondary" className="mobile-quick-add" aria-label="新增日程" disabled={previewLocked} onClick={() => navigate("/calendar?new=1")}>
                <Symbol name="add" />
              </Button>}
            </div>
          </header>
          {!previewLocked && realtime.alert && (
            <div className="overload-banner" role="status">
              <Symbol name="shield" />
              <span>{realtime.alert.message}</span>
              <Link to="/calendar?rescue=1&trigger=wearable_fatigue">查看保护方案</Link>
              {authenticated && <button type="button" onClick={() => useAssistantBridgeStore.getState().requestLaunch({ prompt: "请核对今天的精力过载和日程，帮我生成减负重排方案，先展示待确认提案。", autoSend: true, focusDay: energyDay }, { activeRoute: location.pathname, focusedDay: energyDay })}>让 AI 帮我减负重排</button>}
              <button type="button" onClick={realtime.dismissAlert} aria-label="关闭保护提示"><Symbol name="close" /></button>
            </div>
          )}
          <main ref={main} id="main-content" tabIndex={-1} className="workbench-content">
            <FocusAutoStartOutlet />
            {!previewLocked && guest && (
              <div className="guest-preview-banner" role="status">
                <div><strong>演示模式</strong><p>示例日程和精力数据只读，随手记仅存本机。</p></div>
                <div className="guest-preview-actions">
                  <Button variant="outline" onClick={switchAccount}>登录或注册</Button>
                  <Button variant="ghost" onClick={exitGuestPreview}>退出预览</Button>
                </div>
              </div>
            )}
            {!previewLocked && !guest && !online && <div className="offline-banner" role="status">当前已离线，正在显示只读缓存。未缓存的内容暂不可用，请联网后重新确认并保存修改。</div>}
            {!previewLocked && browserNotifications.error && <div className="offline-banner" role="status">{browserNotifications.error}</div>}
            <div ref={surfaceRef} className="route-surface">{children}</div>
          </main>
        </div>

        <nav className="mobile-navigation" aria-label="移动端导航">
          {mobilePaths.map(to => {
            const item = navItems.find(value => value.to === to)!;
            const selected = !previewLocked && mobilePath === to;
            return (
              <Link key={to} to={to} aria-label={item.label} className={selected ? "active" : ""} aria-current={selected ? "page" : undefined}>
                {selected && (
                  <m.span
                    layoutId="mobile-nav-active"
                    initial={false}
                    aria-hidden="true"
                    className="mobile-nav-indicator"
                    transition={selectionTransition}
                  />
                )}
                <Symbol name={item.icon} />
                <small>{to === "/energy" ? "精力" : item.label}</small>
              </Link>
            );
          })}
        </nav>

        {!previewLocked && (
          <>
            <Dialog open={commandOpen} onOpenChange={setCommandOpen} onAfterClose={finishCommandClose} title="全局命令" description="搜索页面与常用操作" className="command-dialog" width={600}>
              <label className="command-search">
                <Search size={18} />
                <input
                  autoFocus
                  value={commandSearch}
                  onChange={event => setCommandSearch(event.target.value)}
                  onKeyDown={event => {
                    if (!filteredCommands.length) return;
                    if (event.key === "ArrowDown") {
                      event.preventDefault();
                      setActiveIndex(current => (current + 1) % filteredCommands.length);
                    } else if (event.key === "ArrowUp") {
                      event.preventDefault();
                      setActiveIndex(current => (current - 1 + filteredCommands.length) % filteredCommands.length);
                    } else if (event.key === "Enter") {
                      event.preventDefault();
                      const chosen = filteredCommands[activeIndex] ?? filteredCommands[0];
                      if (chosen) executeCommand(chosen);
                    }
                  }}
                  placeholder="搜索页面或操作…"
                  aria-label="搜索命令"
                  aria-activedescendant={filteredCommands[activeIndex] ? `command-opt-${activeIndex}` : undefined}
                />
                <kbd>Esc</kbd>
              </label>
              <div className="command-results" role="listbox" aria-label="命令结果">
                {filteredCommands.length ? filteredCommands.map((command, index) => {
                  const selected = index === activeIndex;
                  return (
                    <button
                      id={`command-opt-${index}`}
                      type="button"
                      role="option"
                      aria-selected={selected}
                      key={command.kind === "route" ? command.path : command.action}
                      className={selected ? "is-active" : undefined}
                      onMouseEnter={() => setActiveIndex(index)}
                      onClick={() => executeCommand(command)}
                    >
                      <Symbol name={command.icon} />
                      <span>{command.label}</span>
                      <small>{command.group}</small>
                    </button>
                  );
                }) : <p className="command-empty">没有匹配的页面或操作</p>}
              </div>
            </Dialog>
            <Dialog open={shortcutsOpen} onOpenChange={setShortcutsOpen} title="快捷键速查" description="使用键盘快速切换视图、触发救援与操作日程" className="shortcuts-dialog">
              <div className="shortcut-groups">
                {shortcutGroups.map(group => <section key={group.title}>
                  <h3>{group.title}</h3>
                  <dl>{group.items.map(([keys, action]) => <div className="shortcut-row" key={keys}>
                    <dt><kbd>{keys}</kbd></dt><dd>{action}</dd>
                  </div>)}</dl>
                </section>)}
              </div>
            </Dialog>
            <PreferencesDrawer open={params.get("preferences") === "1"} onClose={() => preferences(false)} />
            {captureOpen && authenticated && <Suspense fallback={<span className="sr-only" role="status">正在打开调度助手…</span>}><AssistantModal open onOpenChange={setCaptureOpen} returnFocusTo={assistantOrigin.current} /></Suspense>}
          </>
        )}
      </div>
      {!previewLocked && (
        <AuthModal
          open={switchAccountOpen}
          mode={switchAccountMode}
          blocking={false}
          onClose={() => setSwitchAccountOpen(false)}
          onModeChange={setSwitchAccountMode}
          returnFocusTo={accountOrigin.current}
        />
      )}
    </LayoutGroup></FocusAutoStartHost>
  );
}
