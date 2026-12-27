import { RescueFlow } from "./rescue-flow";
import { Select } from "@/components/ui/select";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { useMutation } from "@tanstack/react-query";
import {
  ArrowRight,
  ChevronDown,
  History,

  RefreshCw,
  ShieldCheck,
  SlidersHorizontal,
  Sparkles,
  Undo2,
  X,
  Zap,
} from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { isProblemCode } from "@/api/errors";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { DateTimeField } from "@/components/ui/date-time-field";
import { Drawer } from "@/components/ui/drawer";
import { ErrorState, InlineError, LoadingState, Notice } from "@/components/ui/states";
import { useToast } from "@/components/ui/toast";
import { localDate, localDateTimeToISO, localInput, localTime, shiftDay } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { strategyLabels, useInvalidateSchedule, useRescueHistory } from "./queries";
import "@/features/planning/goal-decompose.css";

const descriptions: Record<ApiComponents["RescueStrategy"], string> = {
  protect_deadline: "优先保护截止时间，重排可移动日程。",
  protect_recovery: "保留恢复缓冲，降低连续高负荷。",
  minimize_changes: "尽量保留原有节奏，减少任务位移。",
};

const fatigueRiskLabels: Record<string, string> = {
  low: "节奏轻松",
  moderate: "稍微有点满",
  high: "容易累，记得歇歇",
};

const rescueTierLabels: Record<ApiComponents["EnergyTier"], string> = {
  peak: "精力充沛",
  steady: "状态平稳",
  strained: "有点累了",
  depleted: "该歇歇了",
};

function RescueAIInsightCard({
  response,
  selected,
  onSelectStrategy,
}: {
  response: ApiComponents["RescueOptionsResponse"];
  selected: ApiComponents["RescueStrategy"];
  onSelectStrategy: (strategy: ApiComponents["RescueStrategy"]) => void;
}) {
  const analysis = response.aiAnalysis;
  if (!analysis && response.currentEnergyScore === undefined) return null;
  const recStrategy = analysis?.recommendedStrategy;
  const recDiffers = recStrategy && recStrategy !== selected && response.options.some(o => o.strategy === recStrategy && o.feasible);
  return (
    <section className="rescue-ai-card" aria-label="精力与智能策略诊断">
      <div className="rescue-ai-head">
        <strong>
          <Sparkles size={14} />
          {analysis?.headline ?? "精力与策略评估"}
        </strong>
        <div className="flex flex-wrap items-center gap-1.5">
          {response.currentEnergyScore !== undefined && response.currentEnergyTier && (
            <span className="energy-tier-badge" data-tier={response.currentEnergyTier}>
              当前精力 {response.currentEnergyScore} 分 · {rescueTierLabels[response.currentEnergyTier]}
            </span>
          )}
          {analysis && (
            <span className="badge badge-info">
              {analysis.source === "llm"
                ? (analysis.model ? `AI 建议 · ${analysis.model}` : "AI 建议")
                : "贴心建议"}
            </span>
          )}
        </div>
      </div>
      {(analysis?.energyAssessment || analysis?.reasoning) && (
        <p>{[analysis?.energyAssessment, analysis?.reasoning].filter(Boolean).join(" ")}</p>
      )}
      {analysis && (analysis.taskInsights.length > 0 || analysis.suggestedAdjustments.length > 0) && (
        <ul className="rescue-ai-insights">
          {analysis.taskInsights.map((item, idx) => (
            <li key={`insight-${item.title}-${idx}`}>
              <strong>{item.title}</strong>：{item.recommendation}
            </li>
          ))}
          {analysis.suggestedAdjustments.map((tip, idx) => (
            <li key={`tip-${idx}`}>{tip}</li>
          ))}
        </ul>
      )}
      {recDiffers && recStrategy && (
        <div>
          <Button type="button" size="sm" variant="outline" onClick={() => onSelectStrategy(recStrategy)}>
            采用推荐方案「{strategyLabels[recStrategy]}」
          </Button>
        </div>
      )}
    </section>
  );
}

function secureOperationId() {
  const source = globalThis.crypto;
  if (typeof source?.randomUUID === "function") return source.randomUUID();
  if (typeof source?.getRandomValues !== "function") {
    throw new Error("浏览器不支持安全请求标识，请使用支持加密随机数的浏览器");
  }
  const bytes = source.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  const hex = Array.from(bytes, value => value.toString(16).padStart(2, "0")).join("");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

export interface RescueStagingController {
  activeOption?: ApiComponents["RescueOptionPlan"];
  stagingBar: React.ReactNode;
}

// A suggested deadline is not a reservation. The server checks work hours and conflicts.
export function suggestedDeadline(day: string, timezone: string, now: number, minutes: number) {
  const today = localDate(now, timezone);
  const date = day > today ? day : today;
  const earliest = Math.ceil((now + (minutes + 30) * 60_000) / 900_000) * 900_000;
  const evening = date + "T18:00";
  if (Date.parse(localDateTimeToISO(evening, timezone)) >= earliest) return evening;
  return shiftDay(date, 1) + "T18:00";
}

export function RescuePanel({
  day,
  forceOpen,
  onClose,
  initialTrigger = "urgent_task",
  initialUrgentTask,
  showSidebar = true,
  sidebarHeader,
  energy,
  onStageChange,
}: {
  day: string;
  forceOpen: boolean;
  onClose: () => void;
  initialTrigger?: ApiComponents["RescueTriggerReason"];
  initialUrgentTask?: ApiComponents["UrgentTaskDTO"];
  showSidebar?: boolean;
  sidebarHeader?: React.ReactNode;
  energy?: ApiComponents["EnergyTodayResponse"];
  onStageChange?: (plan: ApiComponents["RescueOptionPlan"] | undefined) => void;
}) {
  const timezone = useAuthStore(s => s.user?.timezone ?? "Asia/Shanghai");
  const history = useRescueHistory();
  const invalidate = useInvalidateSchedule();
  const toast = useToast();

  const [open, setOpen] = useState(forceOpen);
  const [request, setRequest] = useState<ApiComponents["RescueOptionsRequest"]>();
  const [selected, setSelected] = useState<ApiComponents["RescueStrategy"]>("protect_deadline");
  const [validation, setValidation] = useState<unknown>(null);
  const [undoId, setUndoId] = useState<string>();
  const [notice, setNotice] = useState("");
  const [triggerReason, setTriggerReason] = useState<ApiComponents["RescueTriggerReason"]>(initialTrigger);
  const [title, setTitle] = useState("");
  const [notes, setNotes] = useState("");
  const [duration, setDuration] = useState(75);
  const [durationText, setDurationText] = useState("75");
  const quickMinutes = [30, 45, 75, 90];
  const [load, setLoad] = useState<ApiComponents["CognitiveLoad"]>("high");
  const [manualDeadline, setDeadline] = useState<string>();
  const [openedAt, setOpenedAt] = useState(Date.now);
  const deadline = manualDeadline ?? suggestedDeadline(day, timezone, openedAt, duration);
  const [now, setNow] = useState(Date.now());
  const [showDiffList, setShowDiffList] = useState(false);

  const operation = useRef<{ fingerprint: string; key: string } | null>(null);
  const requestSeq = useRef(0);

  const options = useMutation({
    mutationFn: async ({ body }: { body: ApiComponents["RescueOptionsRequest"]; seq: number }) =>
      unwrap(await apiClient.POST("/api/v1/schedule/rescue/options", { body })),
    onSuccess: (data, variables) => {
      if (variables.seq !== requestSeq.current) {
        options.reset();
        return;
      }
      const recommended = data.options.find(opt => opt.recommended && opt.feasible)?.strategy
        ?? data.options.find(opt => opt.feasible)?.strategy
        ?? data.options[0]?.strategy;
      if (recommended) setSelected(recommended);
      if (onStageChange) {
        setOpen(false);
      }
    },
  });

  const undoById = useMutation({
    mutationFn: async (snapshotId: string) =>
      unwrap(await apiClient.POST("/api/v1/schedule/rescue/undo", { body: { snapshotId } })),
    onSuccess: async () => {
      await invalidate();
      setUndoId(undefined);
      setNotice("已恢复调整前的日程。");
      toast.push({ tone: "info", title: "已撤销本次调整", description: "原有日程已恢复。" });
    },
  });

  const apply = useMutation({
    mutationFn: async () => {
      const option = options.data?.options.find(item => item.strategy === selected);
      if (!option?.feasible || !request || !options.data) {
        throw new Error("请先生成可执行的救援方案");
      }
      const body: ApiComponents["RescueApplyRequest"] = {
        ...request,
        strategy: selected,
        baselineVersion: options.data.baselineVersion,
        expectedOptionHash: option.optionHash,
      };
      const fingerprint = JSON.stringify(body);
      if (operation.current?.fingerprint !== fingerprint) {
        operation.current = { fingerprint, key: secureOperationId() };
      }
      return unwrap(
        await apiClient.POST("/api/v1/schedule/rescue/apply", {
          params: { header: { "Idempotency-Key": operation.current.key } },
          body,
        }),
      );
    },
    onSuccess: async result => {
      await invalidate();
      operation.current = null;
      setNotice("已应用救援方案。再次修改日程前可以撤销。");
      setOpen(false);
      options.reset();
      setRequest(undefined);
      onStageChange?.(undefined);
      onClose();
      toast.push({
        tone: "success",
        title: `已应用「${strategyLabels[result.strategy]}」`,
        description: `已调整 ${result.appliedItems.length} 项日程。`,
        action: {
          label: "撤销本次调整",
          onClick: async () => {
            await undoById.mutateAsync(result.snapshotId);
          },
        },
      });
    },
  });

  const current = options.data?.options.find(option => option.strategy === selected);
  const staleConflict = isProblemCode(apply.error, "STALE_BASELINE_VERSION");

  useEffect(() => {
    onStageChange?.(options.data ? current : undefined);
  }, [current, onStageChange, options.data]);

  function resetPreview() {
    requestSeq.current++;
    options.reset();
    apply.reset();
    setRequest(undefined);
    setValidation(null);
    operation.current = null;
  }

  useEffect(() => {
    setOpen(forceOpen);
    if (forceOpen) {
      setTriggerReason(initialTrigger);
      if (initialUrgentTask) {
        setTitle(initialUrgentTask.title);
        setNotes(initialUrgentTask.notes ?? "");
        setDuration(initialUrgentTask.durationMinutes);
        setDurationText(String(initialUrgentTask.durationMinutes));
        setLoad(initialUrgentTask.cognitiveLoad);
        setDeadline(localInput(initialUrgentTask.deadlineAt, timezone));
      }
      resetPreview();
    }
  }, [forceOpen, initialTrigger, initialUrgentTask, timezone]);

  useEffect(() => {
    if (!open) return;
    setOpenedAt(Date.now());
    setNow(Date.now());
    const timer = window.setInterval(() => setNow(Date.now()), 60_000);
    return () => window.clearInterval(timer);
  }, [open]);

  function closeDrawer() {
    if (!apply.isPending) {
      setOpen(false);
      if (!options.data) {
        onClose();
      }
    }
  }

  function exitStaging() {
    if (apply.isPending) return;
    resetPreview();
    setOpen(false);
    onStageChange?.(undefined);
    onClose();
  }

  let remaining: number | undefined;
  try {
    remaining = Math.floor((Date.parse(localDateTimeToISO(deadline, timezone)) - now) / 60_000);
  } catch {
    // Validated at submit
  }

  const shortBy = remaining !== undefined && remaining > 0 ? duration - remaining : 0;
  const shorter = Math.min(480, Math.floor((remaining ?? 0) / 15) * 15);
  function preview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setValidation(null);
    apply.reset();
    operation.current = null;
    try {
      let urgentTask: ApiComponents["UrgentTaskDTO"] | undefined;
      if (triggerReason === "urgent_task") {
        const deadlineAt = localDateTimeToISO(deadline, timezone);
        const trimmedTitle = title.trim();
        if (!trimmedTitle) throw new Error("请填写紧急任务名称");
        if (Date.parse(deadlineAt) <= Date.now()) throw new Error("截止时间必须晚于现在");
        const parsedDuration = Number(durationText.trim());
        const effectiveDuration = Number.isInteger(parsedDuration) && parsedDuration >= 15 && parsedDuration <= 480
          ? parsedDuration
          : duration;
        if (!Number.isInteger(parsedDuration) || parsedDuration < 15 || parsedDuration > 480) {
          throw new Error("请选择 15 至 480 分钟的任务时长");
        }
        setDuration(effectiveDuration);
        setDurationText(String(effectiveDuration));
        urgentTask = {
          title: trimmedTitle,
          durationMinutes: effectiveDuration,
          cognitiveLoad: load,
          deadlineAt,
          notes,
        };
      }
      const body: ApiComponents["RescueOptionsRequest"] = {
        day,
        triggerReason,
        ...(urgentTask ? { urgentTask } : {}),
      };
      const seq = ++requestSeq.current;
      setRequest(body);
      options.mutate({ body, seq });
    } catch (error) {
      setValidation(error);
    }
  }

  function recomputeStale() {
    if (!request) return;
    apply.reset();
    operation.current = null;
    const seq = ++requestSeq.current;
    options.mutate({ body: request, seq });
  }

  const deferredItems = current?.diffItems.filter(diff => diff.op === "defer") ?? [];

  return (
    <>
      {/* Visual Ghost-Timeline Staging Comparison Bar (renders above calendar grid when options exist and input drawer is collapsed) */}
      {!open && options.data && (
        <section className="rescue-staging-bar surface-card" aria-label="救援方案推演对比">
          <div className="rescue-staging-head">
            <div>

              <h2>
                {request?.urgentTask?.title ??
                  (triggerReason === "wearable_fatigue" ? "疲劳恢复与精力保护" : "团队会议后的负荷调整")}
              </h2>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <Button variant="outline" size="sm" disabled={apply.isPending} onClick={() => setOpen(true)}>
                修改条件
              </Button>
              <Button variant="ghost" size="sm" disabled={apply.isPending} onClick={exitStaging}>
                <X size={14} /> 保留原日程
              </Button>
              <Button
                variant="secondary"
                size="sm"
                disabled={!current?.feasible}
                pending={apply.isPending}
                onClick={() => apply.mutate()}
              >
                <Zap size={14} /> 确认调整日程
              </Button>
            </div>
          </div>

          <p className="notice">先看看调整后的样子，觉得顺手再点确认就行。</p>
          <div className="rescue-option-grid" role="radiogroup" aria-label="选择安排方案">
            {options.data.options.map((option, index) => (
              <button
                key={option.strategy}
                type="button"
                className={`rescue-option ${selected === option.strategy ? "selected" : ""}`}
                aria-pressed={selected === option.strategy}
                disabled={apply.isPending}
                onClick={() => {
                  setSelected(option.strategy);
                  apply.reset();
                }}
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="rescue-option-meta">
                    方案 {String.fromCharCode(65 + index)} · {option.feasible ? "可安排" : "暂不可安排"}
                  </span>
                  <div className="flex items-center gap-1.5">
                    {option.recommended && <span className="rescue-recommended-pill">推荐</span>}
                    <span className="text-[12px] font-semibold">改到之后 {option.deferredCount} 项</span>
                  </div>
                </div>
                <h3>{strategyLabels[option.strategy]}</h3>
                <div className="rescue-option-metrics">
                  <span>
                    <strong>{option.movedCount}</strong>调整时间
                  </span>
                  <span>
                    <strong>
                      {option.recoveryMinutes}
                      <small>分钟</small>
                    </strong>
                    休息时间
                  </span>
                  <span>
                    <strong>{option.energyMatchScore}<small>分</small></strong>精力匹配
                  </span>
                  <span>
                    <strong>{option.overdueRiskCount}</strong>可能延期
                  </span>
                </div>
                <p>{option.summary}</p>
                <div className="rescue-option-tags">
                  <span className={`badge ${option.fatigueRiskLevel === "high" ? "badge-warning" : option.fatigueRiskLevel === "low" ? "badge-positive" : ""}`}>
                    {fatigueRiskLabels[option.fatigueRiskLevel] ?? option.fatigueRiskLevel}
                  </span>
                  {option.explanationTags.map(tag => (
                    <span key={tag.code} className={`badge ${tag.tone === "positive" ? "badge-positive" : tag.tone === "warning" ? "badge-warning" : ""}`}>
                      {tag.label}
                    </span>
                  ))}
                </div>
              </button>
            ))}
          </div>

          {deferredItems.length > 0 && (
            <div className="rescue-deferred-tray">
              <strong>顺延至后续工作日 ({deferredItems.length})</strong>
              <div className="flex flex-wrap gap-2">
                {deferredItems.map((diff, index) => (
                  <span key={`${diff.itemId ?? diff.title}-${index}`} className="badge badge-warning">
                    {diff.title} → {localDate(diff.afterStartAt, timezone).slice(5)}{" "}
                    {localTime(diff.afterStartAt, timezone)}
                  </span>
                ))}
              </div>
            </div>
          )}

          {staleConflict && (
            <div role="alert" className="inline-error items-center justify-between">
              <span>日程刚刚发生变化（版本已更新），需要按最新日程重新计算三方案对比。</span>
              <Button size="sm" variant="secondary" pending={options.isPending} onClick={recomputeStale}>
                <RefreshCw size={13} /> 重新计算最新方案
              </Button>
            </div>
          )}
          {!staleConflict && <InlineError error={apply.error} />}

          <div className="flex items-center justify-between gap-2 pt-1">
            <span className="text-xs text-on-surface-variant">
              时间地图已投影虚线「原时段」幽灵块与实线「调整后」落位块；切换上方策略可即时比对。
            </span>
            <button
              type="button"
              className="inline-flex shrink-0 whitespace-nowrap items-center gap-1 text-xs font-semibold text-secondary"
              onClick={() => setShowDiffList(v => !v)}
            >
              {showDiffList ? "收起明细列表" : `展开调整明细 (${current?.diffItems.length ?? 0})`}
              <ChevronDown size={14} className={showDiffList ? "rotate-180 transition-transform" : "transition-transform"} />
            </button>
          </div>

          <div className="rescue-preview-column">
            <RescueAIInsightCard response={options.data} selected={selected} onSelectStrategy={strategy => { setSelected(strategy); apply.reset(); }} />
            {current && <RescueFlow plan={current} timezone={timezone} energy={energy} />}
          {showDiffList && current && (
            <div className="rescue-diff">
              {current.diffItems.length === 0 ? (
                <p className="notice">此方案没有需要调整的日程。</p>
              ) : (
                current.diffItems.map((diff, index) => (
                  <div key={`${diff.itemId ?? diff.title}-${index}`}>
                    <strong>{diff.title}</strong>
                    <span>
                      {diff.beforeStartAt ? localTime(diff.beforeStartAt, timezone) : "新增"}
                      <ArrowRight size={12} />
                      {localTime(diff.afterStartAt, timezone)}–{localTime(diff.afterEndAt, timezone)}
                      {diff.beforeEnergyScore !== undefined && diff.afterEnergyScore !== undefined
                        ? ` · 精力 ${diff.beforeEnergyScore}→${diff.afterEnergyScore}分`
                        : diff.afterEnergyScore !== undefined
                          ? ` · 精力 ${diff.afterEnergyScore}分`
                          : ""}
                    </span>
                    <small>{diff.reasonLabel}</small>
                  </div>
                ))
              )}
            </div>
          )}
          </div>
        </section>
      )}

      {/* Collapsible Context Rail */}
      {showSidebar && (
        <aside className="rescue-sidebar">{sidebarHeader}
          <section className="surface-card rescue-summary">
            <div className="flex items-start gap-2.5">
              <span className="rescue-icon">
                <ShieldCheck size={20} />
              </span>
              <div>
                <h2>调整方案预览</h2>
              </div>
            </div>
            <div className="rescue-explanation">
              <ShieldCheck size={15} />
              <p>先比较休息时间和截止风险。确认后才会调整，固定安排会保留。</p>
            </div>
            <details className="copy-details"><summary>查看三种调整方式</summary><div className="rescue-strategies">
              {Object.entries(strategyLabels).map(([key, label], index) => (
                <div key={key} className={index === 0 ? "strategy-preview featured" : "strategy-preview"}>
                  <strong>
                    <span>{String.fromCharCode(65 + index)}</span>
                    {label}
                  </strong>
                  <p>{descriptions[key as ApiComponents["RescueStrategy"]]}</p>
                </div>
              ))}
            </div></details>
            <Button variant="secondary" className="w-full" onClick={() => setOpen(true)}>
              <SlidersHorizontal size={15} /> 计算并比较救援方案
            </Button>

          </section>

          <section className="surface-card p-5">
            <h3 className="card-title flex items-center gap-2">
              <History size={16} /> 调整记录与撤销
            </h3>
            {notice && (
              <div className="mt-3">
                <Notice>{notice}</Notice>
              </div>
            )}
            {history.isPending ? (
              <LoadingState label="读取调整历史" />
            ) : history.isError ? (
              <ErrorState error={history.error} retry={() => void history.refetch()} />
            ) : history.data.snapshots.length === 0 ? (
              <p className="py-5 text-xs text-outline leading-6">
                还没有应用过救援方案。确认方案后，会在这里保留可追溯的调整记录。
              </p>
            ) : (
              <div className="rescue-history">
                {history.data.snapshots.slice(0, 5).map(snapshot => (
                  <div key={snapshot.id}>
                    <span className="badge">{snapshot.localDay}</span>
                    <strong>{strategyLabels[snapshot.strategy]}</strong>
                    <small>{snapshot.status === "reverted" ? "已撤销" : "已应用，保留前后快照"}</small>
                    {snapshot.status === "applied" && (
                      <Button variant="ghost" size="sm" onClick={() => setUndoId(snapshot.id)}>
                        <Undo2 size={12} /> 撤销本次调整
                      </Button>
                    )}
                  </div>
                ))}
              </div>
            )}
          </section>
        </aside>
      )}

      {/* Rescue Input & Optional Drawer Preview */}
      <Drawer
        fitContent={!options.data}
        open={open}
        onOpenChange={value => {
          if (!value) closeDrawer();
        }}
        title="调整日程安排"
        description={
          options.data
            ? "选择方案并查看具体变化，确认后才会调整日历。"
            : "填写紧急任务和最晚完成时间，查看可行安排。"
        }
        width={options.data ? 960 : 480}
        className={`calendar-drawer calendar-rescue-drawer ${options.data ? "has-options" : ""}`}
      >
        <form onSubmit={preview} className="calendar-drawer-stack">
          <fieldset disabled={apply.isPending} className="calendar-drawer-stack">
            <label className="field">
              救援原因
              <Select variant="soft" value={triggerReason} onValueChange={value => {
                  setTriggerReason(value as ApiComponents["RescueTriggerReason"]);
                  resetPreview();
                }} options={[{ value: "urgent_task", label: "插入紧急任务" }, { value: "wearable_fatigue", label: "疲劳恢复与精力保护" }, { value: "team_meeting_overload", label: "团队会议后的负荷调整" }]} />
            </label>

            {triggerReason === "urgent_task" ? (
              <>
                <div className="rescue-request-grid">
                  <section className="calendar-field-group">

                    <label className="field">
                      紧急任务
                      <textarea
                        autoFocus
                        name="title"
                        required
                        maxLength={200}
                        value={title}
                        onChange={event => {
                          setTitle(event.target.value);
                          resetPreview();
                        }}
                        placeholder="输入紧急任务名称…"
                        rows={1}
                      />
                    </label>

                  </section>

                  <section className="calendar-field-group">

                    <span className="duration-heading">需要时长</span>
                    <div className="calendar-pills">
                      {quickMinutes.map(minutes => (
                        <button
                          type="button"
                          key={minutes}
                          aria-pressed={duration === minutes && durationText.trim() === String(minutes)}
                          onClick={() => {
                            setDuration(minutes);
                            setDurationText(String(minutes));
                            resetPreview();
                          }}
                        >
                          {minutes} 分钟
                        </button>
                      ))}
                    </div>
                    <div className="rescue-custom-duration">
                      <label htmlFor="rescue-custom-duration-input">自定义时长</label>
                      <div className="rescue-custom-duration-input">
                        <input
                          id="rescue-custom-duration-input"
                          type="number"
                          name="duration"
                          min={15}
                          max={480}
                          step={5}
                          inputMode="numeric"
                          aria-label="需要时长"
                          data-value={String(duration)}
                          value={durationText}
                          onChange={event => {
                            const raw = event.target.value;
                            setDurationText(raw);
                            const n = Number(raw.trim());
                            if (Number.isInteger(n) && n >= 15 && n <= 480) {
                              setDuration(n);
                            }
                            resetPreview();
                          }}
                          onBlur={() => {
                            const n = Number(durationText.trim());
                            const clamped = Number.isFinite(n)
                              ? Math.max(15, Math.min(480, Math.round(n)))
                              : duration;
                            setDuration(clamped);
                            setDurationText(String(clamped));
                          }}
                        />
                        <span>分钟</span>
                      </div>
                      <small>15–480 分钟</small>
                    </div>
                  </section>



                  <section className="calendar-field-group">
                    <h3>
                      <span className="calendar-urgent-countdown" data-safe={remaining !== undefined && remaining >= duration}>
                        {remaining === undefined
                          ? "待选择"
                          : remaining <= 0
                            ? "时间已过"
                            : remaining < 60 ? `还剩 ${remaining} 分钟` : `还剩 ${Math.floor(remaining / 60)} 小时 ${remaining % 60} 分钟`}
                      </span>
                    </h3>
                    <DateTimeField
                      timezone={timezone}
                      name="deadline"
                      label="最晚完成时间"
                      type="datetime-local"
                      required
                      value={deadline}
                      onChange={value => {
                        setDeadline(value);
                        resetPreview();
                      }}
                    />
                    {remaining !== undefined && (remaining <= 0 || shortBy > 0) && (
                      <div className="rescue-deadline-warning" role="status">
                        <p>{remaining <= 0 ? "截止时间已过，请重新选择。" :
                          "任务需要 " + duration + " 分钟，距截止还剩 " + remaining + " 分钟，差 " + shortBy + " 分钟。"}</p>
                        {shorter >= 15 && <Button type="button" variant="outline" onClick={() => { setDuration(shorter); setDurationText(String(shorter)); resetPreview(); }}>改为 {shorter} 分钟</Button>}
                        <Button type="button" variant="outline" onClick={() => {
                          const time = Math.ceil((Date.now() + (duration + 30) * 60_000) / 900_000) * 900_000;
                          setDeadline(localInput(new Date(time).toISOString(), timezone));
                          resetPreview();
                        }}>延后截止时间</Button>
                      </div>
                    )}
                  </section>
                  <details className="rescue-more">
                    <summary>更多选项 · {load === "high" ? "较费脑" : load === "low" ? "轻松" : "适中"}{notes.trim() && " · 已填说明"}</summary>
                    <section className="calendar-field-group">
                    <h3>费脑程度</h3>
                    <div className="calendar-pills" role="group" aria-label="紧急任务认知负荷">
                      {(
                        [
                          ["low", "轻松"],
                          ["medium", "适中"],
                          ["high", "较费脑"],
                        ] as const
                      ).map(([value, label]) => (
                        <button
                          type="button"
                          key={value}
                          aria-pressed={load === value}
                          onClick={() => {
                            setLoad(value);
                            resetPreview();
                          }}
                        >
                          {label}
                        </button>
                      ))}
                    </div>
                    <input name="load" type="hidden" value={load} />
                  </section>
                    <label className="field">
                      补充说明（可选）
                      <textarea
                        name="notes"
                        rows={2}
                        value={notes}
                        onChange={event => {
                          setNotes(event.target.value);
                          resetPreview();
                        }}
                        placeholder="需要保留的背景、准备事项或交付要求"
                      />
                    </label>
                  </details>
                </div>
              </>
            ) : (
              <Notice>
                {triggerReason === "wearable_fatigue"
                  ? "按已同步的精力与日程计算恢复方案，无需新增任务。"
                  : "根据会议后的日程负荷比较调整方案，固定会议会保持原位。"}
                方案仍需明确确认才会应用。
              </Notice>
            )}
          </fieldset>

          <InlineError error={validation ?? options.error} />
          <div className="calendar-drawer-actions">
            <Button type="submit" aria-label="生成三套方案" pending={options.isPending} disabled={apply.isPending}>
              <Zap size={15} /> 查看调整方案
            </Button>
          </div>
        </form>

        {options.data && (
          <section className="calendar-rescue-comparison">
            <header>

              <h2>选择一种安排</h2>
              <p>
                {request?.urgentTask?.title ??
                  (triggerReason === "wearable_fatigue" ? "疲劳恢复与精力保护" : "会议后的负荷调整")}
              </p>
            </header>
            <RescueAIInsightCard response={options.data} selected={selected} onSelectStrategy={strategy => { setSelected(strategy); apply.reset(); }} />
            <div className="rescue-option-grid">
              {options.data.options.map((option, index) => (
                <button
                  type="button"
                  key={option.strategy}
                  className={`rescue-option ${selected === option.strategy ? "selected" : ""}`}
                  aria-pressed={selected === option.strategy}
                  disabled={apply.isPending}
                  onClick={() => {
                    setSelected(option.strategy);
                    apply.reset();
                  }}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="rescue-option-meta">
                      方案 {String.fromCharCode(65 + index)} · {option.feasible ? "可安排" : "暂不可安排"}
                    </span>
                    {option.recommended && <span className="rescue-recommended-pill">推荐</span>}
                  </div>
                  <h3>{strategyLabels[option.strategy]}</h3>
                  <div className="rescue-option-metrics">
                    <span>
                      <strong>{option.movedCount}</strong>调整时间
                    </span>
                    <span>
                      <strong>
                        {option.recoveryMinutes}
                        <small>分钟</small>
                      </strong>
                      休息时间
                    </span>
                    <span>
                      <strong>
                        {option.energyMatchScore}
                        <small>分</small>
                      </strong>
                      精力匹配
                    </span>
                    <span>
                      <strong>{option.overdueRiskCount}</strong>可能延期
                    </span>
                  </div>
                  <p>{option.summary}</p>
                  <div className="rescue-option-tags">
                    <span className={`badge ${option.fatigueRiskLevel === "high" ? "badge-warning" : option.fatigueRiskLevel === "low" ? "badge-positive" : ""}`}>
                      {fatigueRiskLabels[option.fatigueRiskLevel] ?? option.fatigueRiskLevel}
                    </span>
                    {option.explanationTags.map(tag => (
                      <span key={tag.code} className={`badge ${tag.tone === "positive" ? "badge-positive" : tag.tone === "warning" ? "badge-warning" : ""}`}>
                        {tag.label}
                      </span>
                    ))}
                  </div>
                </button>
              ))}
            </div>
            {current && <RescueFlow plan={current} timezone={timezone} energy={energy} />}
            {current && (
              <div className="rescue-diff">
                <h3>调整前后 · {strategyLabels[current.strategy]}</h3>
                {current.diffItems.length === 0 ? (
                  <p className="notice">此方案没有需要调整的日程。</p>
                ) : (
                  current.diffItems.map((diff, index) => (
                    <div key={`${diff.itemId ?? diff.title}-${index}`}>
                      <strong>{diff.title}</strong>
                      <span>
                        {diff.beforeStartAt ? localTime(diff.beforeStartAt, timezone) : "新增"}
                        <ArrowRight size={12} />
                        {localTime(diff.afterStartAt, timezone)}–{localTime(diff.afterEndAt, timezone)}
                        {diff.beforeEnergyScore !== undefined && diff.afterEnergyScore !== undefined
                          ? ` · 精力 ${diff.beforeEnergyScore}→${diff.afterEnergyScore}分`
                          : diff.afterEnergyScore !== undefined
                            ? ` · 精力 ${diff.afterEnergyScore}分`
                            : ""}
                      </span>
                      <small>{diff.reasonLabel}</small>
                    </div>
                  ))
                )}
              </div>
            )}
            <InlineError error={apply.error} />
            <div className="form-actions">
              <Button variant="outline" onClick={() => setOpen(false)} disabled={apply.isPending}>
                在日历中预览
              </Button>
              <Button
                variant="secondary"
                disabled={!current?.feasible}
                pending={apply.isPending}
                onClick={() => apply.mutate()}
              >
                确认调整日程
              </Button>
            </div>
          </section>
        )}
      </Drawer>

      <Drawer
        open={!!undoId}
        onOpenChange={value => {
          if (!value && !undoById.isPending) setUndoId(undefined);
        }}
        title="撤销这次日程调整？"
        description="如果这些日程之后又被修改，将无法撤销，以免覆盖你新做的安排。"
        className="calendar-drawer"
      >
        <InlineError error={undoById.error} />
        <div className="calendar-drawer-actions">
          <Button
            variant="secondary"
            pending={undoById.isPending}
            onClick={() => undoId && undoById.mutate(undoId)}
          >
            <Undo2 size={15} /> 确认撤销本次调整
          </Button>
          <Button variant="ghost" onClick={() => setUndoId(undefined)} disabled={undoById.isPending}>
            保留调整
          </Button>
        </div>
      </Drawer>
    </>
  );
}
