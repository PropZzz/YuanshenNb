import { DetailBand } from "@/components/ui/secondary-surfaces";
import { EnergyRuler } from "@/components/ui/energy-ruler";
import { useEffect, useId, useRef, useState, type KeyboardEvent, type PointerEvent as ReactPointerEvent } from "react";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Activity, ArrowRight, BatteryCharging, Bluetooth, Brain, CalendarPlus, Check, CircleHelp, Clock3, FlaskConical, HeartPulse, Leaf, Moon, Radio, RefreshCw, ShieldCheck, Smartphone, Sunrise, Waves } from "@/components/ui/reference-icons";
import { Link } from "react-router-dom";
import { apiClient, type ApiComponents } from "@/api/client";
import { queryKeys } from "@/api/query-keys";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { EmptyState, ErrorState, InlineError, LoadingState } from "@/components/ui/states";
import { dayRange, displayDay, localDate, localTime } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { freshnessLabels, tierLabels, useEnergy } from "./queries";
import { CareTools, LegacyMoodImport, MoodCheckIn, MoodTimeline, SourceDetails } from "./mood-journal";
import { useCloudMoodJournal } from "./mood-queries";
import { IndependentAppSync } from "@/features/review/wearable-sync";

type Energy = ApiComponents["EnergyTodayResponse"];
type Scenario = ApiComponents["ReplayScenario"];
const sources = { health_connect: "Health Connect", ble_gatt: "蓝牙心率设备", replay_demo: "回放测试源" } satisfies Record<ApiComponents["SourceType"], string>;
const scenarios: { value: Scenario; label: string; description: string }[] = [
  { value: "well_rested", label: "充分休息", description: "睡眠恢复充分的测试场景" },
  { value: "sleep_deprived", label: "睡眠不足", description: "睡眠恢复不足的测试场景" },
  { value: "high_stress", label: "连续高压", description: "高压力与认知负荷的测试场景" },
];
const number = (value: number) => new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 1 }).format(value);
const signed = (value: number) => (value === 0 ? "0" : `${value > 0 ? "+" : ""}${number(value)}`);
function formattedInstant(value: string | undefined, timezone: string) { return value ? new Intl.DateTimeFormat("zh-CN", { timeZone: timezone, month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(new Date(value)) : "尚未同步"; }
function sleepDuration(minutes: number | undefined) { return minutes === undefined ? "暂无记录" : `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分钟`; }

export function EnergyPage() {
  const ownerId = useAuthStore(state => state.user?.id ?? "anonymous");
  const sessionEpoch = useAuthStore(state => state.sessionEpoch);
  return <EnergyPageContent key={`${ownerId}:${sessionEpoch}`} />;
}

function useEnergyDay(timezone: string) {
  const [now,setNow] = useState(Date.now);
  useEffect(() => {
    let timer: number;
    function refresh() {
      clearTimeout(timer);
      const instant = Date.now();
      setNow(instant);
      const next = Date.parse(dayRange(localDate(instant,timezone),timezone).to);
      timer = window.setTimeout(refresh,Math.max(1,next-instant));
    }
    refresh();
    document.addEventListener("visibilitychange",refresh);
    window.addEventListener("pageshow",refresh);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange",refresh);
      window.removeEventListener("pageshow",refresh);
    };
  },[timezone]);
  return localDate(now,timezone);
}

function EnergyPageContent() {
  const timezone = useAuthStore(state => state.user?.timezone ?? "Asia/Shanghai");
  const day = useEnergyDay(timezone), energy = useEnergy(day), cache = useQueryClient();
  useEffect(() => { useAssistantBridgeStore.getState().syncContext({ activeRoute: "/energy", focusedDay: day }); }, [day]);
  const [replayOpen, setReplayOpen] = useState(false), [scenario, setScenario] = useState<Scenario>("well_rested"), [confirmed, setConfirmed] = useState(false);
  const [explain, setExplain] = useState(false);
  const [careOpen, setCareOpen] = useState(false), [sourceOpen, setSourceOpen] = useState(false), journal = useCloudMoodJournal();
  const replay = useMutation({
    mutationFn: async () => unwrap(await apiClient.POST("/api/v1/biometrics/replay-seed", { body: { day: energy.data?.localDay ?? day, scenario } satisfies ApiComponents["ReplaySeedRequest"] })),
    onSuccess: result => { cache.setQueryData(queryKeys.energy.today(result.latestEnergy.localDay), result.latestEnergy); void cache.invalidateQueries({ queryKey: queryKeys.energy.profile }); void cache.invalidateQueries({ queryKey: queryKeys.review.all }); setReplayOpen(false); setConfirmed(false); },
  });
  function openReplay() { replay.reset(); setConfirmed(false); setReplayOpen(true); }
  const data = energy.data;
  const now = Date.now();
  const nextWindow = data?.focusShields.filter(window => Date.parse(window.endAt) > now)
    .sort((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt))[0];
  const authenticated = useAuthStore(state => state.status === "authenticated");
  return <div className="energy-page">
    <header className="page-intro energy-intro"><div><div className="energy-title-line"><h1>精力与心情</h1></div></div><div className="energy-header-actions">{data && <span className={`energy-source-pill source-${data.dataFreshness}`}><span />{freshnessLabels[data.dataFreshness]}</span>}<Button variant="ghost" size="icon" aria-label="刷新精力数据" pending={energy.isFetching && !energy.isPending} onClick={() => { void energy.refetch(); void cache.invalidateQueries({ queryKey: queryKeys.review.all }); }}><RefreshCw size={17} /></Button><Button disabled={!data} onClick={() => setCareOpen(true)}><Leaf size={15} />关怀建议</Button>{!data && <Button variant="ghost" onClick={openReplay}><FlaskConical size={15} />测试回放</Button>}</div></header>
    <LegacyMoodImport journal={journal} />
    {authenticated && data?.overloadAlert && <Button variant="outline" onClick={() => useAssistantBridgeStore.getState().requestLaunch({ prompt: "请核对当天精力过载和真实日程，帮我生成减负重排方案，先展示待确认提案。", autoSend: true, focusDay: data.localDay }, { activeRoute: "/energy", focusedDay: data.localDay })}>让 AI 帮我减负重排</Button>}
    {replay.isSuccess && <p role="status" className="energy-replay-result"><Check size={15} /><strong>回放测试源</strong>已载入“{scenarios.find(item => item.value === replay.data.scenario)?.label}”场景，共 {replay.data.seededCount} 条测试样本。</p>}
    <div className="energy-overview-frame">
    <div className="energy-console-grid">
      {data && <>
      {energy.isError && <InlineError error={energy.error} />}
      <section className="energy-top-grid">
        <article className="energy-hero surface-card"><div className="energy-hero-head"><div><h2 className="energy-hero-label">今日精力</h2>
          {data.diagnostics?.modelConfidence !== undefined && <span className="energy-estimate-note">{freshnessLabels[data.dataFreshness]} · 参考度 {Math.round(data.diagnostics.modelConfidence * 100)}%</span>}<div className="energy-score"><strong>{data.score}</strong><span>/ 100 分</span><em className={`energy-tier tier-${data.tier}`}>{tierLabels[data.tier]}</em></div></div><button type="button" className="score-help" aria-haspopup="dialog" onClick={() => setExplain(true)}><CircleHelp size={17}/>评分依据</button></div>
          <Dialog open={explain} onOpenChange={setExplain} title="今天的精力分数怎么算？" description={freshnessLabels[data.dataFreshness] + " · " + formattedInstant(data.computedAt, data.timezone)}>
            <div className="score-explanation">
              <DetailBand className="score-context" label="今日精力"><strong>{data.score} 分</strong><span>{tierLabels[data.tier]}</span></DetailBand>
              <p>今日分数概括整体状态，曲线显示各小时的预测。安排具体任务时，请看对应时间的曲线。</p>
              <dl>{([
                [0, 34, "优先恢复"], [35, 54, "安排轻量任务"],
                [55, 79, "按计划推进"], [80, 100, "安排深入思考"],
              ] as const).map(([low, high, text]) => {
                const current = data.score >= low && data.score <= high;
                return <div key={low} aria-current={current || undefined}>
                  <dt>{low}–{high}</dt><dd>{text}</dd>{current && <small>当前</small>}
                </div>;
              })}</dl>
              <h3>身体恢复 {signed(data.drivers.autonomicDeltaScore)} 分</h3>
              <p>{data.diagnostics.baselineReadyDays > 0 ? `已有 ${data.diagnostics.baselineReadyDays} 天基线数据。模型参考静息心率、心率变异性与个人基线的差异。` : "个人基线仍在积累，目前采用估算值。"}正值表示对本次评分有加成，负值表示扣减，与昨天的分差无关。</p>
              <h3>为什么推荐这些时段？</h3>
              <p>结合工作时间和分时预测寻找连续时段。按开始时间排列，分数为各时段平均预测值。加入日历前请核对已有安排。</p>
              {data.focusShields.length ? <ul className="score-windows">
                {[...data.focusShields].sort((a,b) => Date.parse(a.startAt)-Date.parse(b.startAt)).map(window =>
                  <li key={window.startAt}>
                    <div><strong>{localTime(window.startAt, data.timezone)}–{localTime(window.endAt, data.timezone)}</strong>
                      <p>{window.source === "preferred_window" ? "符合首选时间" : "连续高精力预测"} · {Math.round((Date.parse(window.endAt)-Date.parse(window.startAt))/60000)} 分钟</p>
                    </div>
                    <b>{number(window.avgScore)} 分</b>
                  </li>)}
              </ul> : <p>今天没有推荐时段，可以按小时查看精力曲线。</p>}
              <Button onClick={() => setExplain(false)}>返回精力页</Button>
            </div>
          </Dialog>
          <div className="energy-gauge"><div className="energy-gauge-label"><span>当前状态</span><strong>{freshnessLabels[data.dataFreshness]}</strong></div><EnergyRuler score={data.score} label="个人精力电量" /><div className="energy-meter-scale"><span>耗竭 0–34</span><span>偏低 35–54</span><span>平稳 55–79</span><span>高峰 80–100</span></div></div>
          <div className="energy-hero-capsules"><div><span>专注建议时段</span><strong><ShieldCheck size={15} />{data.focusShields.length ? data.focusShields.length + " 段推荐" : "暂无推荐"}</strong></div><div><span>更新时间{data.dataFreshness === "replay_demo" ? " · 测试数据" : ""}</span><strong><Clock3 size={15} /><time dateTime={data.computedAt}>{localTime(data.computedAt, data.timezone)}</time></strong></div></div>
          {data.focusShields.length > 0 && <a className="energy-window-link" href="#recommended-windows">
            <span>{nextWindow
              ? (Date.parse(nextWindow.startAt) > now ? "下一段 " : "当前时段 ") + localTime(nextWindow.startAt, data.timezone) + "–" + localTime(nextWindow.endAt, data.timezone)
              : "今日推荐时段已结束"} · 查看全部时段</span><ArrowRight size={16}/>
          </a>}
          {!data.focusShields.length && <div className="energy-no-window">
            <p>分数反映当前精力，今天还没有推荐的连续专注时段。</p>
            <Link to="/microtasks">先做微任务 <ArrowRight size={15} aria-hidden="true" /></Link>
          </div>}
        </article>
        <section className="energy-source-extra"><SourceDiagnostics onReplay={openReplay} energy={data} onDetails={() => setSourceOpen(true)} /></section>
      </section>
      <CareTools journal={journal} open={careOpen} onOpenChange={setCareOpen} />
      {(data.overloadAlert || data.dataFreshness !== "baseline_only") && <section className={`energy-care-strip ${data.overloadAlert ? "energy-care-alert" : ""}`}><span className="energy-care-icon">{data.overloadAlert ? <ShieldCheck size={21} /> : <Leaf size={21} />}</span><div><h2>{data.overloadAlert ? "精力保护建议" : data.dataFreshness === "replay_demo" ? "演示数据" : data.dataFreshness === "baseline_only" ? "精力估算" : "用精力变化安排工作"}</h2><p>{data.overloadAlert?.message ?? (data.dataFreshness === "baseline_only" ? "暂未同步穿戴数据。当前分数根据个人作息和日程估算，不代表实时身体测量。" : data.dataFreshness === "replay_demo" ? "正在查看你载入的测试数据，不代表真实穿戴记录。" : "精力曲线会随穿戴数据同步和日程变化更新。调整日程前会先让你确认。")}</p></div><Link to={data.overloadAlert ? "/calendar?rescue=1&trigger=wearable_fatigue" : "/settings"} className="button button-outline button-sm">{data.overloadAlert ? "查看保护安排" : "调整工作节律"}<ArrowRight size={14} /></Link></section>}
      </>}
      <section className="energy-lower-grid">
        {!data ? <section className="surface-card energy-load-panel">
          {energy.isPending ? <LoadingState label="正在读取穿戴精力与预测曲线" />
            : <ErrorState error={energy.error} retry={() => void energy.refetch()} />}
        </section> : <article className="energy-curve-card surface-card"><div className="energy-card-title"><div><h2>今日精力变化</h2><p>{displayDay(data.localDay)} · {data.hourlyCurve.length} 个时间点</p></div><span className="energy-legend energy-tier-legend" aria-label="精力档位">{Object.entries(tierLabels).map(([key,label])=><span key={key}><i className={`tier-${key}`}/>{label}</span>)}</span></div><EnergyCurve energy={data} /><div className="energy-curve-note"><Waves size={16} /><span>数据同步或日程变化后会更新</span></div></article>}
        <div className="energy-checkin-column"><MoodCheckIn journal={journal} timezone={timezone} day={day} /><Link to="/review" className="button button-outline energy-review-link">查看周期复盘与完成刻度 <ArrowRight size={14}/></Link></div></section></div>{data && <DriverPanel energy={data} />}
      <MoodTimeline journal={journal} timezone={timezone} day={day} onAdd={() => { document.getElementById("mood-note-input")?.focus(); document.getElementById("mood-note-input")?.scrollIntoView?.({ behavior: "smooth", block: "center" }); }} />

    </div>
    {data && <>
      <section id="recommended-windows" tabIndex={-1} className="energy-shields surface-card"><div className="energy-card-title"><div><h2><ShieldCheck size={18} />专注建议时段</h2><p>结合分时精力预测与工作时间推荐。确认后才会添加到日历。</p></div><Link to="/calendar" className="energy-text-link">打开日历<ArrowRight size={14} /></Link></div>{data.focusShields.length ? <div className="energy-shield-list">{data.focusShields.map((shield, index) => {
        const shieldDay = localDate(shield.startAt, data.timezone);
        const startLabel = localTime(shield.startAt, data.timezone);
        const endLabel = localTime(shield.endAt, data.timezone);
        const scheduleUrl = `/calendar?new=1&day=${encodeURIComponent(shieldDay)}&time=${encodeURIComponent(startLabel)}&endTime=${encodeURIComponent(endLabel)}&category=deep_work&title=${encodeURIComponent("深度专注保护")}`;
        return <div className="energy-shield" key={`${shield.startAt}-${index}`}><span className="energy-shield-icon"><ShieldCheck size={19} /></span><div><strong>{startLabel} — {endLabel}</strong><small>{Date.parse(shield.endAt) <= now && "已结束 · "}{shield.source === "preferred_window" ? "个人首选专注窗口" : "连续高峰推荐"}</small></div><div className="energy-shield-right"><span>平均精力 <b>{shield.avgScore}</b></span><Link to={scheduleUrl} className="button button-outline button-sm energy-shield-cta" aria-label={`在 ${startLabel} 到 ${endLabel} 安排深度专注`}><CalendarPlus size={13} />安排专注</Link></div></div>;
      })}</div> : <div className="energy-shield-empty"><CircleHelp size={17} /><div><strong>暂时没有合适的专注时段</strong><p>同步穿戴数据或调整作息后，可再查看推荐。</p></div></div>}</section>
    </>}
    {data && <SourceDetails energy={data} open={sourceOpen} onOpenChange={setSourceOpen} />}
    <Dialog open={replayOpen} onOpenChange={open => { if (!replay.isPending) setReplayOpen(open); }} title="载入回放测试数据" description="这是显式测试操作。回放会写入当前账号，并始终标记为“回放测试源”，不会冒充真实穿戴数据。">
      <div className="energy-replay-options" role="radiogroup" aria-label="选择回放场景">{scenarios.map(item => <label className={`energy-replay-option ${scenario === item.value ? "selected" : ""}`} key={item.value}><input type="radio" name="replay-scenario" value={item.value} checked={scenario === item.value} disabled={replay.isPending} onChange={() => setScenario(item.value)} /><span><strong>{item.label}</strong><small>{item.description}</small></span></label>)}</div>
      <label className="energy-replay-confirm"><input type="checkbox" checked={confirmed} disabled={replay.isPending} onChange={event => setConfirmed(event.target.checked)} /><span>我了解这会写入回放测试数据，并同意以测试来源展示。</span></label><InlineError error={replay.error} /><div className="form-actions"><Button variant="ghost" disabled={replay.isPending} onClick={() => setReplayOpen(false)}>取消</Button><Button variant="secondary" disabled={!confirmed} pending={replay.isPending} onClick={() => replay.mutate()}><FlaskConical size={15} />确认载入回放</Button></div>
    </Dialog>
  </div>;
}

function formatMidpointHour(hour: number | undefined) {
  if (hour === undefined) return undefined;
  const totalMinutes = Math.round(((hour % 24) + 24) % 24 * 60) % 1440;
  return `${String(Math.floor(totalMinutes / 60)).padStart(2, "0")}:${String(totalMinutes % 60).padStart(2, "0")}`;
}

function SourceDiagnostics({ energy, onDetails, onReplay }: { onReplay: () => void; energy: Energy; onDetails: () => void }) {
  const diagnostic = energy.diagnostics;
  const intro = energy.dataFreshness === "replay_demo" ? "当前显示已载入的测试数据。" : energy.dataFreshness === "baseline_only" ? "根据个人作息与日程估算，不代表实时身体测量。" : "显示已同步的穿戴与睡眠记录，精力也会参考你的日程。";
  return <article className="energy-diagnostics surface-card"><div className="energy-card-title"><div><h2>数据来源</h2><p>{intro}</p></div><span className="energy-diagnostic-symbol"><Radio size={20} /></span></div><div className="energy-source-brief"><span>最近同步</span><strong>{formattedInstant(diagnostic.lastSyncedAt, energy.timezone)}</strong><span>睡眠记录</span><strong>{sleepDuration(energy.drivers.sleepDurationMinutes)}</strong></div>{diagnostic.primarySource && <p className="energy-source-foot">设备来源：{sources[diagnostic.primarySource]}</p>}<details className="console-source-details"><summary>查看数据与计算详情</summary><div className="console-source-section console-source-providers"><h3>数据接入方式</h3><div className="energy-source-options">{([{ value: "health_connect", label: "Health Connect", icon: Smartphone }, { value: "ble_gatt", label: "蓝牙心率设备", icon: Bluetooth }, { value: "replay_demo", label: "测试回放数据", icon: FlaskConical }] as const).map(({ value, label, icon: Icon }) => <div key={value} className={diagnostic.primarySource === value ? "active" : ""}><Icon size={18} /><strong>{label}</strong><small>{diagnostic.primarySource === value ? "当前使用" : value === "replay_demo" ? "需主动确认" : "由 Android 同步"}</small></div>)}</div></div><div className="console-source-section"><h3>个人参考与计算详情</h3><dl className="energy-diagnostic-grid"><div><dt>最近使用的样本</dt><dd>{formattedInstant(diagnostic.lastSyncedAt, energy.timezone)}</dd></div><div><dt>个人作息记录</dt><dd>{diagnostic.baselineReadyDays} 天<span> / 最近 14 天</span></dd></div><div><dt>HRV 参考值</dt><dd>{diagnostic.hrvBaselineMs === undefined ? <small>暂无个人 HRV 参考值</small> : <>{number(diagnostic.hrvBaselineMs)} <span>ms</span></>}</dd></div><div><dt>静息心率参考值</dt><dd>{diagnostic.rhrBaselineBpm === undefined ? <small>暂无个人静息心率参考值</small> : <>{number(diagnostic.rhrBaselineBpm)} <span>bpm</span></>}</dd></div>{diagnostic.modelConfidence !== undefined && <div><dt>模型置信度</dt><dd>{Math.round(diagnostic.modelConfidence * 100)} <span>%{diagnostic.circadianRegularityScore !== undefined ? ` · 作息规律度 ${Math.round(diagnostic.circadianRegularityScore)}` : ""}</span></dd></div>}{diagnostic.estimatedSleepMidpointHour !== undefined && <div><dt>推测的睡眠中点</dt><dd>{formatMidpointHour(diagnostic.estimatedSleepMidpointHour)} <span>睡眠节律参考</span></dd></div>}</dl></div><IndependentAppSync embedded /></details><div className="energy-source-actions"><Button variant="outline" onClick={onDetails}><Radio size={15}/>来源详情</Button><Button variant="outline" onClick={onReplay}><FlaskConical size={15} />测试回放</Button></div></article>;
}

export function EnergyCurve({ energy }: { energy: Energy }) {
  const id = `energy-fill-${useId().replace(/:/g, "")}`;
  const svgRef = useRef<SVGSVGElement>(null);
  const draggingRef = useRef(false);
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const points = [...energy.hourlyCurve].sort((a, b) => Date.parse(a.hourStartAt) - Date.parse(b.hourStartAt));
  if (!points.length) return <EmptyState title="暂无精力曲线" description="当前没有可显示的数据。刷新后再试。" icon={Activity} />;
  const first = Date.parse(points[0].hourStartAt), last = Date.parse(points[points.length - 1].hourStartAt), span = Math.max(last - first, 1);
  const x = (at: string | number) => 44 + ((typeof at === "number" ? at : Date.parse(at)) - first) / span * 600;
  const y = (score: number) => 185 - score / 100 * 155;
  const coordinates = points.map(point => `${x(point.hourStartAt)},${y(point.score)}`).join(" ");
  const ticks = points.filter((_, index) => index === 0 || index === points.length - 1 || index % Math.max(1, Math.ceil(points.length / 6)) === 0);
  const peakPoint = points.reduce((best, point) => (point.score > best.score ? point : best), points[0]);
  const safeIndex = activeIndex !== null && activeIndex >= 0 && activeIndex < points.length ? activeIndex : null;
  const activePoint = safeIndex !== null ? points[safeIndex] : null;
  const activeMs = activePoint ? Date.parse(activePoint.hourStartAt) : null;
  const activeShield = activeMs !== null
    ? energy.focusShields.find(shield => activeMs >= Date.parse(shield.startAt) && activeMs < Date.parse(shield.endAt))
    : undefined;
  const nowMs = Date.now();
  const showNow = points.length > 1 && nowMs >= first && nowMs <= last;

  function nearestPointIndex(clientX: number): number | null {
    const rect = svgRef.current?.getBoundingClientRect();
    if (!rect || rect.width <= 0) return null;
    const viewX = ((clientX - rect.left) / rect.width) * 670;
    let best = 0;
    let minDist = Infinity;
    for (let index = 0; index < points.length; index++) {
      const dist = Math.abs(x(points[index].hourStartAt) - viewX);
      if (dist < minDist) {
        minDist = dist;
        best = index;
      }
    }
    return best;
  }

  function handlePointerDown(event: ReactPointerEvent<SVGSVGElement>) {
    if (event.button !== 0) return;
    draggingRef.current = true;
    try { event.currentTarget.setPointerCapture?.(event.pointerId); } catch { /* ignore capture failure */ }
    const idx = nearestPointIndex(event.clientX);
    if (idx !== null) setActiveIndex(idx);
  }

  function handlePointerMove(event: ReactPointerEvent<SVGSVGElement>) {
    const idx = nearestPointIndex(event.clientX);
    if (idx !== null) setActiveIndex(idx);
  }

  function handlePointerEnd() {
    draggingRef.current = false;
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "ArrowRight") {
      event.preventDefault();
      setActiveIndex(current => (current === null ? 0 : Math.min(points.length - 1, current + 1)));
    } else if (event.key === "ArrowLeft") {
      event.preventDefault();
      setActiveIndex(current => (current === null ? points.length - 1 : Math.max(0, current - 1)));
    } else if (event.key === "Home") {
      event.preventDefault();
      setActiveIndex(0);
    } else if (event.key === "End") {
      event.preventDefault();
      setActiveIndex(points.length - 1);
    } else if (event.key === "Escape") {
      setActiveIndex(null);
    }
  }

  const shieldBands = energy.focusShields
    .map(shield => {
      const s = Math.max(first, Date.parse(shield.startAt));
      const e = Math.min(last, Date.parse(shield.endAt));
      return e > s ? { x: x(s), width: Math.max(4, x(e) - x(s)), key: shield.startAt } : null;
    })
    .filter((band): band is { x: number; width: number; key: string } => band !== null);

  return (
    <div className="energy-chart-wrap">
      <div className="energy-chart-readout" role="status" aria-live="polite">
        {activePoint ? (
          <>
            <strong className="tabular-nums">{localTime(activePoint.hourStartAt, energy.timezone)}</strong>
            <span className="energy-readout-score tabular-nums">{activePoint.score} 分</span>
            <span className={`energy-tier tier-${activePoint.tier}`}>{tierLabels[activePoint.tier]}</span>
            {activeShield && (
              <span className="energy-readout-shield">
                <ShieldCheck size={12} aria-hidden="true" />
                深度专注保护窗
              </span>
            )}
          </>
        ) : (
          <span className="energy-readout-hint">
            滑动图表<span className="energy-kb-hint">或按 ← / → 键</span>查看整点预测 · 今日峰值 <strong className="tabular-nums">{localTime(peakPoint.hourStartAt, energy.timezone)}</strong>（<strong className="tabular-nums">{peakPoint.score} 分</strong>）
          </span>
        )}
      </div>

      <div
        className="energy-chart-stage"
        tabIndex={0}
        role="group"
        aria-label="精力曲线交互标尺，使用左右方向键或指针滑动查看逐小时预测"
        onKeyDown={handleKeyDown}
        onFocus={event => {
          if (event.currentTarget.matches(":focus-visible") && activeIndex === null) setActiveIndex(0);
        }}
        onBlur={() => {
          if (!draggingRef.current) setActiveIndex(null);
        }}
      >
        <svg
          ref={svgRef}
          viewBox="0 0 670 220"
          role="img"
          aria-label="24 小时精力预测曲线"
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={handlePointerEnd}
          onPointerCancel={handlePointerEnd}
          onPointerLeave={() => { if (!draggingRef.current) setActiveIndex(null); }}
        >
          <title>24 小时精力预测曲线</title>
          <desc>{energy.localDay}，共 {points.length} 个精力评估时间点。</desc>
          <defs>
            <linearGradient id={id} x1="0" x2="0" y1="0" y2="1">
              <stop offset="0%" stopColor="var(--rc-primary)" stopOpacity=".18" />
              <stop offset="100%" stopColor="var(--rc-primary)" stopOpacity="0" />
            </linearGradient>
          </defs>
          {shieldBands.map(band => (
            <rect key={band.key} x={band.x} y={30} width={band.width} height={155} rx={6} className="energy-chart-shield" />
          ))}
          {[0, 25, 50, 75, 100].map(value => (
            <g key={value}>
              <line x1="44" x2="644" y1={y(value)} y2={y(value)} className="energy-chart-grid" />
              <text x="28" y={y(value) + 3} textAnchor="end">{value}</text>
            </g>
          ))}
          {showNow && (
            <line x1={x(nowMs)} x2={x(nowMs)} y1={26} y2={185} className="energy-chart-now" />
          )}
          {points.length > 1 && (
            <>
              <polygon points={`${x(points[0].hourStartAt)},185 ${coordinates} ${x(points[points.length - 1].hourStartAt)},185`} fill={`url(#${id})`} />
              {points.slice(0,-1).map((point,i)=><line key={point.hourStartAt} x1={x(point.hourStartAt)} y1={y(point.score)} x2={x(points[i+1].hourStartAt)} y2={y(points[i+1].score)} className={`energy-chart-line energy-segment tier-${point.tier}`} />)}
            </>
          )}
          {activePoint && (
            <line x1={x(activePoint.hourStartAt)} x2={x(activePoint.hourStartAt)} y1={26} y2={185} className="energy-chart-crosshair" />
          )}
          {points.map((point, index) => {
            const isActive = index === safeIndex;
            const cx = x(point.hourStartAt);
            const cy = y(point.score);
            return (
              <g key={point.hourStartAt}>
                {isActive && <circle cx={cx} cy={cy} r={9} className="energy-chart-active-halo" />}
                <circle
                  data-hour={point.hourStartAt}
                  data-active={isActive ? "true" : undefined}
                  cx={cx}
                  cy={cy}
                  r={isActive ? 5 : points.length < 8 ? 3.5 : 2.5}
                  className={isActive ? "energy-chart-point is-active" : "energy-chart-point"}
                  onClick={() => setActiveIndex(index)}
                >
                  <title>{localTime(point.hourStartAt, energy.timezone)} · {point.score} 分 · {tierLabels[point.tier]}</title>
                </circle>
              </g>
            );
          })}
          {ticks.map(point => (
            <text key={point.hourStartAt} x={x(point.hourStartAt)} y="209" textAnchor="middle">{localTime(point.hourStartAt, energy.timezone)}</text>
          ))}
        </svg>
      </div>

      <details className="energy-chart-values">
        <summary>查看逐小时数据</summary>
        <div>
          <table>
            <caption className="sr-only">{energy.localDay} {energy.timezone} 精力预测</caption>
            <thead><tr><th>本地时间</th><th>UTC 时间戳</th><th>精力</th><th>档位</th></tr></thead>
            <tbody>
              {points.map(point => (
                <tr key={point.hourStartAt}>
                  <td>{localTime(point.hourStartAt, energy.timezone)}</td>
                  <td>{point.hourStartAt}</td>
                  <td>{point.score}</td>
                  <td>{tierLabels[point.tier]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}

function DriverPanel({ energy }: { energy: Energy }) {
  const guest = useAuthStore(state => state.status === "guest");
  const d = energy.drivers;
  const sleepDetails = [d.sleepDurationMinutes === undefined && d.sleepRecoveryScore !== undefined ? "没有睡眠记录，恢复分为估算值" : sleepDuration(d.sleepDurationMinutes)];
  if (d.sleepEfficiency !== undefined) sleepDetails.push(`效率 ${Math.round(d.sleepEfficiency * 100)}%`);
  if (d.sleepDebtMinutes !== undefined && d.sleepDebtMinutes > 0) sleepDetails.push(`多日睡眠债 ${d.sleepDebtMinutes} 分钟`);
  if (d.napDurationMinutes !== undefined && d.napDurationMinutes > 0) sleepDetails.push(`午睡 +${d.napDurationMinutes} 分钟`);

  const circadianDetails = ["参考你的作息时间"];
  const midpoint = formatMidpointHour(energy.diagnostics.estimatedSleepMidpointHour);
  if (midpoint) circadianDetails.push(`睡眠中点 ${midpoint}`);
  if (d.sleepInertiaPenalty !== undefined && d.sleepInertiaPenalty > 0) circadianDetails.push(`醒来后的恢复时间 −${number(d.sleepInertiaPenalty)}`);

  const loadDetails: string[] = [];
  if (d.focusLoadDrainScore !== undefined && d.focusLoadDrainScore > 0) loadDetails.push(`专注时长 −${number(d.focusLoadDrainScore)}`);
  if (d.liveStressDrainScore !== undefined && d.liveStressDrainScore > 0) loadDetails.push(`近期身体负担 −${number(d.liveStressDrainScore)}`);
  if (d.contextSwitchCount !== undefined && d.contextSwitchCount > 0) loadDetails.push(`任务切换 ${d.contextSwitchCount} 次`);
  const loadDetail = loadDetails.length ? loadDetails.join(" · ") : "参考你的日程和近期身体状态";

  const recoveryDetails = ["休息、午睡和呼吸练习带来的恢复"];
  if (d.moodAdjustmentScore !== undefined && Math.abs(d.moodAdjustmentScore) >= 0.1) {
    recoveryDetails.push(`心境软校准 ${signed(d.moodAdjustmentScore)}`);
  }

  const drivers = [
    { icon: Moon, label: "睡眠恢复", value: number(d.sleepRecoveryScore), detail: sleepDetails.join(" · "), tone: "sleep" },
    { icon: HeartPulse, label: "身体恢复", value: signed(d.autonomicDeltaScore), detail: d.recentHrvRmssdMs === undefined ? "暂无近期穿戴记录" : `近期穿戴记录${d.recentRestingHrBpm === undefined ? "已更新" : ` · 静息心率 ${number(d.recentRestingHrBpm)} 次/分`}`, tone: "autonomic" },
    { icon: Sunrise, label: "作息规律", value: signed(d.circadianScore), detail: circadianDetails.join(" · "), tone: "circadian" },
    { icon: Brain, label: "工作负担", value: d.cognitiveLoadDrainScore === 0 ? "0" : `−${number(Math.abs(d.cognitiveLoadDrainScore))}`, detail: loadDetail, tone: "load" },
    { icon: BatteryCharging, label: "休息补充", value: d.recoveryBufferBonusScore === 0 ? "0" : `+${number(Math.abs(d.recoveryBufferBonusScore))}`, detail: recoveryDetails.join(" · "), tone: "recovery" },
  ];
  return <article className="energy-drivers surface-card"><div className="energy-card-title"><div><h2>影响精力的因素</h2></div><span className="energy-diagnostic-symbol"><Activity size={19} /></span></div><div className="energy-driver-list">{drivers.map(({ icon: Icon, label, value, detail, tone }) => <div className={`energy-driver driver-${tone}`} key={label}><span className="energy-driver-icon"><Icon size={17} /></span><div><strong>{label}</strong><small>{detail}</small></div><b>{value}<small> 分</small></b></div>)}</div>{guest && <p className="energy-driver-summary">{d.summary}</p>}</article>;
}
