import { useEffect, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import {
  CalendarPlus,
  CheckCircle2,
  ListTodo,
  RotateCcw,
  Sparkles,
  X,
} from "@/components/ui/reference-icons";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { InlineError, Notice } from "@/components/ui/states";
import { localDate, localTime } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import {
  useGoalDecomposeCommit,
  useGoalDecomposePreview,
  type Goal,
  type GoalDecomposeCommitResponse,
  type GoalDecomposePreviewResponse,
} from "./queries";
import "./goal-decompose.css";

const loadLabels = { high: "较费脑", medium: "适中", low: "轻松" } as const;
const tierLabels = { peak: "精力充沛", steady: "状态平稳", strained: "有点累了", depleted: "该歇歇了" } as const;
const periodLabels = { auto: "挑精力好的时候", morning: "上午", afternoon: "下午", evening: "晚上" } as const;

const DURATION_PRESETS = [25, 45, 60, 90] as const;
const HORIZON_PRESETS = [7, 14, 21] as const;

function clampInt(raw: string, min: number, max: number, fallback: number): number {
  const n = Number(raw.trim());
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

export function GoalDecomposeDrawer({
  goal,
  open,
  onClose,
}: {
  goal?: Goal;
  open: boolean;
  onClose: () => void;
}) {
  const timezone = useAuthStore(s => s.user?.timezone ?? "Asia/Shanghai");
  const isGuest = useAuthStore(s => s.status === "guest");
  const today = localDate(new Date(), timezone);

  const [cadenceMode, setCadenceMode] = useState<"daily" | "weekly_n">("weekly_n");
  const [timesPerWeek, setTimesPerWeek] = useState(3);
  const [durationMinutes, setDurationMinutes] = useState(45);
  const [customDurationOpen, setCustomDurationOpen] = useState(false);
  const [customDurationText, setCustomDurationText] = useState("45");
  const [horizonDays, setHorizonDays] = useState(14);
  const [customHorizonOpen, setCustomHorizonOpen] = useState(false);
  const [customHorizonText, setCustomHorizonText] = useState("14");
  const [preferredPeriod, setPreferredPeriod] = useState<"auto" | "morning" | "afternoon" | "evening">("auto");
  const [includeWeekends, setIncludeWeekends] = useState(true);
  const [extraContext, setExtraContext] = useState("");

  const [preview, setPreview] = useState<GoalDecomposePreviewResponse>();
  const [removedIndices, setRemovedIndices] = useState<Record<number, boolean>>({});
  const [editedTitles, setEditedTitles] = useState<Record<number, string>>({});
  const [stepsText, setStepsText] = useState("");
  const [editingSteps, setEditingSteps] = useState(false);
  const [committed, setCommitted] = useState<GoalDecomposeCommitResponse>();

  const previewMutation = useGoalDecomposePreview(goal?.id ?? "");
  const commitMutation = useGoalDecomposeCommit(goal?.id ?? "");

  useEffect(() => {
    if (!open) return;
    setPreview(undefined);
    setCommitted(undefined);
    setRemovedIndices({});
    setEditedTitles({});
    setStepsText("");
    setEditingSteps(false);
    previewMutation.reset();
    commitMutation.reset();
  }, [open, goal?.id]);

  const isCustomDuration =
    customDurationOpen || !(DURATION_PRESETS as readonly number[]).includes(durationMinutes);
  const isCustomHorizon =
    customHorizonOpen || !(HORIZON_PRESETS as readonly number[]).includes(horizonDays);

  function selectPresetDuration(minutes: number) {
    setDurationMinutes(minutes);
    setCustomDurationText(String(minutes));
    setCustomDurationOpen(false);
  }

  function handleCustomDurationChange(raw: string) {
    setCustomDurationText(raw);
    const n = Number(raw.trim());
    if (Number.isInteger(n) && n >= 15 && n <= 180) {
      setDurationMinutes(n);
    }
  }

  function commitCustomDurationBlur() {
    const next = clampInt(customDurationText, 15, 180, durationMinutes);
    setDurationMinutes(next);
    setCustomDurationText(String(next));
  }

  function selectPresetHorizon(days: number) {
    setHorizonDays(days);
    setCustomHorizonText(String(days));
    setCustomHorizonOpen(false);
  }

  function handleCustomHorizonChange(raw: string) {
    setCustomHorizonText(raw);
    const n = Number(raw.trim());
    if (Number.isInteger(n) && n >= 3 && n <= 28) {
      setHorizonDays(n);
    }
  }

  function commitCustomHorizonBlur() {
    const next = clampInt(customHorizonText, 3, 28, horizonDays);
    setHorizonDays(next);
    setCustomHorizonText(String(next));
  }

  async function runPreview(event: FormEvent) {
    event.preventDefault();
    if (!goal || previewMutation.isPending) return;
    const finalDuration = isCustomDuration
      ? clampInt(customDurationText, 15, 180, durationMinutes)
      : durationMinutes;
    const finalHorizon = isCustomHorizon
      ? clampInt(customHorizonText, 3, 28, horizonDays)
      : horizonDays;
    setDurationMinutes(finalDuration);
    setCustomDurationText(String(finalDuration));
    setHorizonDays(finalHorizon);
    setCustomHorizonText(String(finalHorizon));

    setCommitted(undefined);
    setEditingSteps(false);
    const result = await previewMutation.mutateAsync({
      startDay: today,
      cadenceMode,
      timesPerWeek: cadenceMode === "daily" ? 7 : timesPerWeek,
      sessionDurationMinutes: finalDuration,
      horizonDays: finalHorizon,
      includeWeekends,
      preferredPeriod,
      useAi: true,
      ...(extraContext.trim() ? { extraContext: extraContext.trim() } : {}),
    });
    setPreview(result);
    const nextTitles: Record<number, string> = {};
    result.sessions.forEach(s => {
      nextTitles[s.index] = s.title;
    });
    setRemovedIndices({});
    setEditedTitles(nextTitles);
    setStepsText(result.steps.map(st => st.title).join("\n"));
  }

  async function runCommit() {
    if (!goal || !preview || commitMutation.isPending) return;
    const active = preview.sessions.filter(s => !removedIndices[s.index]);
    const steps = stepsText
      .split(/\r?\n/)
      .map(line => line.trim())
      .filter(Boolean)
      .map(title => ({ title }));

    const result = await commitMutation.mutateAsync({
      syncGoalSteps: true,
      steps,
      createMicrotasks: true,
      createSchedules: true,
      allowOverlap: false,
      sessions: active.map(s => ({
        title: (editedTitles[s.index] ?? s.title).trim() || s.title,
        notes: s.notes || s.rationale,
        durationMinutes: s.durationMinutes,
        cognitiveLoad: s.cognitiveLoad,
        category: s.category,
        attributeTag: s.attributeTag || undefined,
        tags: s.phaseTitle ? [s.phaseTitle] : undefined,
        startAt: s.startAt ?? undefined,
        endAt: s.endAt ?? undefined,
      })),
    });
    setCommitted(result);
  }

  const activeSessions = preview ? preview.sessions.filter(s => !removedIndices[s.index]) : [];
  const removedCount = preview ? preview.sessions.length - activeSessions.length : 0;
  const stepLines = stepsText
    .split(/\r?\n/)
    .map(line => line.trim())
    .filter(Boolean);
  const canCommit = Boolean(preview) && !isGuest && activeSessions.length > 0;

  return (
    <Drawer
      open={open && Boolean(goal)}
      fitContent={!preview}
      onOpenChange={value => {
        if (!value && !commitMutation.isPending) onClose();
      }}
      title={goal ? `智能拆解 · ${goal.title}` : "目标智能拆解"}
      description={
        preview
          ? "已经结合你的精力状态和空档排好啦，看看顺不顺手，确认就能同步生效。"
          : "定个舒服的节奏，帮你把目标拆成好上手的小段，自动排进状态好的时段。"
      }
      width={preview ? 680 : 480}
      className="calendar-drawer goal-decompose-drawer"
    >
      {committed ? (
        <div className="decompose-success" role="status">
          <div className="decompose-success-head">
            <span className="decompose-success-icon">
              <CheckCircle2 size={18} />
            </span>
            <div>
              <h3>安排好啦，已经帮你同步过去</h3>
              <p>
                目标小步骤共 {committed.goal.steps.length} 项 · 新增 {committed.createdMicrotasks.length} 条微任务 · 排进日历 {committed.createdSchedules.length} 段
              </p>
            </div>
          </div>
          <div className="decompose-success-actions">
            <Link className="button button-secondary" to="/calendar" onClick={onClose}>
              <CalendarPlus size={15} /> 去日历看看
            </Link>
            <Link className="button button-outline" to="/microtasks" onClick={onClose}>
              <ListTodo size={15} /> 查看微任务
            </Link>
            <Button variant="ghost" onClick={onClose}>好哒</Button>
          </div>
        </div>
      ) : !preview ? (
        <form className="calendar-drawer-stack" onSubmit={runPreview}>
          {isGuest && (
            <Notice>游客预览可以先体验拆解效果，登录正式账号后就能保存下来啦。</Notice>
          )}

          <section className="calendar-field-group">
            <h3>推进频率</h3>
            <div className="calendar-pills" role="group" aria-label="推进频率">
              <button
                type="button"
                aria-pressed={cadenceMode === "weekly_n"}
                onClick={() => setCadenceMode("weekly_n")}
              >
                每周推进
              </button>
              <button
                type="button"
                aria-pressed={cadenceMode === "daily"}
                onClick={() => setCadenceMode("daily")}
              >
                每天推进
              </button>
            </div>
            {cadenceMode === "weekly_n" && (
              <div className="calendar-pills" role="group" aria-label="每周次数">
                {[1, 2, 3, 4, 5, 6].map(n => (
                  <button
                    key={n}
                    type="button"
                    aria-pressed={timesPerWeek === n}
                    onClick={() => setTimesPerWeek(n)}
                  >
                    {n} 次
                  </button>
                ))}
              </div>
            )}
          </section>

          <section className="calendar-field-group">
            <h3>单次时长</h3>
            <div className="calendar-pills" role="group" aria-label="单次时长">
              {DURATION_PRESETS.map(m => (
                <button
                  key={m}
                  type="button"
                  aria-pressed={!isCustomDuration && durationMinutes === m}
                  onClick={() => selectPresetDuration(m)}
                >
                  {m} 分钟
                </button>
              ))}
              <button
                type="button"
                aria-pressed={isCustomDuration}
                onClick={() => {
                  setCustomDurationText(String(durationMinutes));
                  setCustomDurationOpen(true);
                }}
              >
                {isCustomDuration && !(DURATION_PRESETS as readonly number[]).includes(durationMinutes)
                  ? `自定义 · ${durationMinutes} 分钟`
                  : "自定义"}
              </button>
            </div>
            {isCustomDuration && (
              <div className="decompose-custom-row">
                <label className="decompose-custom-label">
                  <span>自定义时长</span>
                  <div className="decompose-custom-input-wrap">
                    <input
                      type="number"
                      min={15}
                      max={180}
                      step={5}
                      inputMode="numeric"
                      aria-label="自定义单次时长（分钟）"
                      value={customDurationText}
                      onChange={e => handleCustomDurationChange(e.target.value)}
                      onBlur={commitCustomDurationBlur}
                    />
                    <span className="decompose-custom-unit">分钟</span>
                  </div>
                </label>
                <small>支持 15–180 分钟</small>
              </div>
            )}
          </section>

          <section className="calendar-field-group">
            <h3>排期周期</h3>
            <div className="calendar-pills" role="group" aria-label="排期周期">
              {HORIZON_PRESETS.map(d => (
                <button
                  key={d}
                  type="button"
                  aria-pressed={!isCustomHorizon && horizonDays === d}
                  onClick={() => selectPresetHorizon(d)}
                >
                  {d} 天
                </button>
              ))}
              <button
                type="button"
                aria-pressed={isCustomHorizon}
                onClick={() => {
                  setCustomHorizonText(String(horizonDays));
                  setCustomHorizonOpen(true);
                }}
              >
                {isCustomHorizon && !(HORIZON_PRESETS as readonly number[]).includes(horizonDays)
                  ? `自定义 · ${horizonDays} 天`
                  : "自定义"}
              </button>
            </div>
            {isCustomHorizon && (
              <div className="decompose-custom-row">
                <label className="decompose-custom-label">
                  <span>自定义周期</span>
                  <div className="decompose-custom-input-wrap">
                    <input
                      type="number"
                      min={3}
                      max={28}
                      step={1}
                      inputMode="numeric"
                      aria-label="自定义排期天数"
                      value={customHorizonText}
                      onChange={e => handleCustomHorizonChange(e.target.value)}
                      onBlur={commitCustomHorizonBlur}
                    />
                    <span className="decompose-custom-unit">天</span>
                  </div>
                </label>
                <small>支持 3–28 天</small>
              </div>
            )}
          </section>

          <details className="decompose-more">
            <summary>
              更多偏好 · {periodLabels[preferredPeriod]} · {includeWeekends ? "含周末" : "仅工作日"}
              {extraContext.trim() ? " · 已填说明" : ""}
            </summary>
            <div className="decompose-more-body">
              <div className="decompose-sub-field">
                <span>偏好时段</span>
                <div className="calendar-pills" role="group" aria-label="偏好时段">
                  {([
                    ["auto", "挑精力好的时候"],
                    ["morning", "上午"],
                    ["afternoon", "下午"],
                    ["evening", "晚上"],
                  ] as const).map(([value, label]) => (
                    <button
                      key={value}
                      type="button"
                      aria-pressed={preferredPeriod === value}
                      onClick={() => setPreferredPeriod(value)}
                    >
                      {label}
                    </button>
                  ))}
                </div>
              </div>
              <div className="decompose-sub-field">
                <span>周末安排</span>
                <div className="calendar-pills" role="group" aria-label="周末安排">
                  <button
                    type="button"
                    aria-pressed={includeWeekends}
                    onClick={() => setIncludeWeekends(true)}
                  >
                    包含周末
                  </button>
                  <button
                    type="button"
                    aria-pressed={!includeWeekends}
                    onClick={() => setIncludeWeekends(false)}
                  >
                    仅工作日
                  </button>
                </div>
              </div>
              <label className="field">
                想告诉我的小偏好（选填）
                <textarea
                  rows={2}
                  value={extraContext}
                  onChange={e => setExtraContext(e.target.value)}
                  placeholder="比如：工作日晚上更容易静下心、想先从轻松的部分开始…"
                />
              </label>
            </div>
          </details>

          <InlineError error={previewMutation.error} />
          <div className="calendar-drawer-actions">
            <Button type="submit" pending={previewMutation.isPending}>
              <Sparkles size={15} /> 生成智能拆解方案
            </Button>
            <Button variant="ghost" onClick={onClose}>先不了</Button>
          </div>
        </form>
      ) : (
        <div className="decompose-preview">
          <section className="decompose-summary-card">
            <div className="decompose-summary-head">
              <div>
                <div className="decompose-summary-title">
                  <Sparkles size={14} />
                  <h3>{preview.source === "llm_hybrid" ? "为你定制的推进计划" : "按你的节奏排好的计划"}</h3>
                  <span className="badge badge-info">
                    {preview.model || (preview.source === "llm_hybrid" ? "AI 建议" : "贴心排期")}
                  </span>
                </div>
                <p>{preview.overview}</p>
              </div>
              <Button
                variant="ghost"
                size="sm"
                onClick={() => {
                  setPreview(undefined);
                  commitMutation.reset();
                }}
              >
                调整节奏
              </Button>
            </div>

            <div className="decompose-kpi-strip" aria-label="规划评估指标">
              <div>
                <span>状态契合</span>
                <strong>
                  {preview.metrics.avgEnergyMatchScore}
                  <small>分</small>
                </strong>
              </div>
              <div>
                <span>间隔节奏</span>
                <strong>
                  {preview.metrics.spacingScore}
                  <small>分</small>
                </strong>
              </div>
              <div>
                <span>已排好</span>
                <strong>
                  {preview.metrics.scheduledCount}/{preview.metrics.totalSessions}
                  <small>项</small>
                </strong>
              </div>
            </div>

            {(preview.scientificPrinciples.length > 0 || preview.metrics.explanationTags.length > 0) && (
              <div className="decompose-tags">
                {preview.scientificPrinciples.map(item => (
                  <span key={item} className="badge badge-info">{item}</span>
                ))}
                {preview.metrics.explanationTags.map(tag => (
                  <span
                    key={tag.code}
                    className={`badge ${
                      tag.tone === "positive"
                        ? "badge-positive"
                        : tag.tone === "warning"
                          ? "badge-warning"
                          : ""
                    }`}
                  >
                    {tag.label}
                  </span>
                ))}
              </div>
            )}
          </section>

          <section className="decompose-steps-section">
            <header className="decompose-section-head">
              <strong>阶段小目标（{stepLines.length} 步）</strong>
              <div className="decompose-section-meta">
                <span>{preview.startDay} 至 {preview.endDay}</span>
                <button
                  type="button"
                  className="decompose-text-btn"
                  onClick={() => setEditingSteps(v => !v)}
                >
                  {editingSteps ? "改好啦" : "编辑步骤"}
                </button>
              </div>
            </header>
            {editingSteps ? (
              <textarea
                className="decompose-steps-textarea"
                rows={3}
                aria-label="建议目标步骤"
                value={stepsText}
                onChange={e => setStepsText(e.target.value)}
                placeholder="每行写一个小步骤就好"
              />
            ) : (
              <ol className="decompose-step-list">
                {stepLines.map((line, idx) => (
                  <li key={`${idx}-${line}`}>
                    <span className="decompose-step-index">{idx + 1}</span>
                    <span>{line}</span>
                  </li>
                ))}
              </ol>
            )}
          </section>

          <section className="decompose-timeline">
            <header className="decompose-section-head">
              <strong>帮你排好的时间（{activeSessions.length} 次）</strong>
              {removedCount > 0 && (
                <button
                  type="button"
                  className="decompose-text-btn"
                  onClick={() => setRemovedIndices({})}
                >
                  <RotateCcw size={12} /> 恢复已移除 ({removedCount})
                </button>
              )}
            </header>

            {activeSessions.length === 0 ? (
              <div className="decompose-empty-sessions">
                <p>现在都先拿掉啦，要不要恢复出来再看看？</p>
                <Button variant="outline" size="sm" onClick={() => setRemovedIndices({})}>
                  恢复全部任务
                </Button>
              </div>
            ) : (
              <div className="decompose-session-list">
                {activeSessions.map(session => {
                  const tier = session.scheduled ? (session.energyTier ?? "steady") : "unscheduled";
                  return (
                    <article
                      key={session.index}
                      className="decompose-session-card"
                      data-tier={tier}
                    >
                      <div className="decompose-session-time">
                        {session.scheduled && session.startAt && session.endAt ? (
                          <>
                            <span className="decompose-session-date">
                              {localDate(session.startAt, timezone).slice(5).replace("-", "/")}
                            </span>
                            <strong className="tabular-nums">
                              {localTime(session.startAt, timezone)}–{localTime(session.endAt, timezone)}
                            </strong>
                            {session.energyScore !== undefined && session.energyTier && (
                              <span className="energy-tier-badge" data-tier={session.energyTier}>
                                精力 {session.energyScore} · {tierLabels[session.energyTier]}
                              </span>
                            )}
                          </>
                        ) : (
                          <>
                            <span className="decompose-session-date">暂未排进</span>
                            <strong className="text-error">待安排</strong>
                          </>
                        )}
                      </div>

                      <div className="decompose-session-body">
                        <input
                          className="decompose-session-title"
                          aria-label={`编辑任务 ${session.index + 1} 标题`}
                          value={editedTitles[session.index] ?? session.title}
                          onChange={e =>
                            setEditedTitles(prev => ({ ...prev, [session.index]: e.target.value }))
                          }
                        />
                        <div className="decompose-session-meta">
                          <span>{session.phaseTitle || "推进阶段"}</span>
                          <span>·</span>
                          <span>{loadLabels[session.cognitiveLoad]}</span>
                          <span>·</span>
                          <span className="tabular-nums">{session.durationMinutes} 分钟</span>
                        </div>
                        <p className="decompose-session-reason">
                          {session.scheduled
                            ? (session.slotReasonLabel || session.rationale)
                            : (session.unscheduledReason || "这几天排得有点满，可以手动挑个空档")}
                        </p>
                      </div>

                      <button
                        type="button"
                        className="decompose-remove-btn"
                        aria-label={`移除任务：${editedTitles[session.index] ?? session.title}`}
                        title="拿掉这一项"
                        onClick={() =>
                          setRemovedIndices(prev => ({ ...prev, [session.index]: true }))
                        }
                      >
                        <X size={14} />
                      </button>
                    </article>
                  );
                })}
              </div>
            )}
          </section>

          <InlineError error={commitMutation.error} />
          <div className="form-actions">
            <Button
              variant="outline"
              onClick={() => setPreview(undefined)}
              disabled={commitMutation.isPending}
            >
              返回修改
            </Button>
            <Button
              variant="secondary"
              disabled={!canCommit}
              pending={commitMutation.isPending}
              onClick={() => void runCommit()}
            >
              <CheckCircle2 size={15} /> 确认应用方案
            </Button>
          </div>
          {isGuest && (
            <p className="decompose-guest-note">游客预览模式只能先看看效果，登录正式账号后就能保存啦。</p>
          )}
        </div>
      )}
    </Drawer>
  );
}
