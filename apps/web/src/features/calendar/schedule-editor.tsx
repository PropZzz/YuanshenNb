import { createLocalId } from "@/features/legacy/local-id";
import { ClockChoice, useScheduleClock } from "./schedule-clock";
import { isProblemCode } from "@/api/errors";
import { useRemoveSchedule } from "./recent-removals";
import { AuthModal } from "@/features/auth/auth-page";
import { useEffect, useId, useMemo, useRef, useState, type FormEvent } from "react";
import { useMutation } from "@tanstack/react-query";
import {
  AlarmClock,
  AlertTriangle,
  CalendarDays,
  CheckCheck,
  Clock3,
  FileUp,
  ShieldCheck,
  Tag,
  Trash2,
} from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { DateTimeField } from "@/components/ui/date-time-field";
import { Drawer } from "@/components/ui/drawer";
import { Dialog } from "@/components/ui/dialog";
import { InlineError, Notice } from "@/components/ui/states";
import { localDateTimeToISO, localInput, localTime, shiftDay } from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { categoryLabels, createScheduleItem, loadLabels, useInvalidateSchedule } from "./queries";
import { scheduleAttributes } from "./schedule-presentation";

type Item = ApiComponents["ScheduleItemDTO"];

// The query provider remounts on sign-in. Transfer only the open guest draft,
// to the authenticated user, without writing its contents to the URL or storage.
type Draft = {
  startInstant?: string; endInstant?: string; deadlineInstant?: string;
  title: string; start: string; end: string; notes: string; deadline: string;
  category: Item["category"]; load: Item["cognitiveLoad"]; protection: Item["flexibility"];
  reminder: number; attribute: string; allowOverlap: boolean;
};
let handoff: { userId: string; path: string; draft: Draft } | undefined;

export function nextStart(day: string, zone: string, minutes: number, busy: Item[], now: number) {
  const morning = Date.parse(localDateTimeToISO(day + "T09:00", zone));
  const step = 15 * 60_000;
  const today = localInput(new Date(now).toISOString(), zone).slice(0, 10);
  let start = day === today ? Math.max(morning, Math.ceil(now / step) * step) : morning;
  for (const item of [...busy].sort((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt))) {
    if (Date.parse(item.startAt) >= start + minutes * 60_000) break;
    if (Date.parse(item.endAt) > start) start = Math.ceil(Date.parse(item.endAt) / step) * step;
  }
  return localInput(new Date(start).toISOString(), zone);
}

function findSuggestedWindow(
  energy: ApiComponents["EnergyTodayResponse"] | undefined,
  durationMinutes: number,
  timezone: string,
): { start: string; end: string; score: number; label: string } | null {
  if (!energy) return null;
  if (energy.focusShields.length > 0) {
    const shield = [...energy.focusShields].sort((a, b) => b.avgScore - a.avgScore)[0];
    const startMs = Date.parse(shield.startAt);
    const endMs = Math.min(Date.parse(shield.endAt), startMs + durationMinutes * 60_000);
    if (endMs > startMs) {
      return {
        start: new Date(startMs).toISOString(),
        end: new Date(endMs).toISOString(),
        score: shield.avgScore,
        label: `${localTime(shield.startAt, timezone)}–${localTime(new Date(endMs).toISOString(), timezone)} 专注保护窗`,
      };
    }
  }
  const peak = [...energy.hourlyCurve]
    .filter(p => p.tier === "peak" || p.tier === "steady")
    .sort((a, b) => b.score - a.score)[0];
  if (!peak) return null;
  const startMs = Date.parse(peak.hourStartAt);
  const endMs = startMs + durationMinutes * 60_000;
  return {
    start: new Date(startMs).toISOString(),
    end: new Date(endMs).toISOString(),
    score: peak.score,
    label: `${localTime(peak.hourStartAt, timezone)}–${localTime(new Date(endMs).toISOString(), timezone)} 高精力时段`,
  };
}

export function ScheduleEditor({
  open,
  onClose,
  day,
  item: sourceItem,
  energy,
  onImport,
  initialTime,
  busyItems = [],
  initialEndTime,
  initialTitle = "",
  initialDuration,
  initialNotes = "",
  initialCategory,
}: {
  open: boolean;
  onClose: () => void;
  day: string;
  item?: Item;
  energy?: ApiComponents["EnergyTodayResponse"];
  onImport?: () => void;
  initialTime?: string;
  busyItems?: Item[];
  initialEndTime?: string;
  initialTitle?: string;
  initialDuration?: number;
  initialNotes?: string;
  initialCategory?: Item["category"];
}) {
  // Keep the form, the edited version and its display zone together across refetches.
  const [item] = useState(sourceItem);
  const [formNode,setFormNode] = useState<HTMLFormElement | null>(null);
  useEffect(() => {
    const panel = formNode?.closest<HTMLElement>(".schedule-editor-drawer");
    const viewport = window.visualViewport;
    if (!open || !panel || !viewport) return;
    let frame = 0;
    const update = () => {
      cancelAnimationFrame(frame);
      const inset = Math.max(0,window.innerHeight - viewport.height - viewport.offsetTop);
      if (window.innerWidth > 600 || viewport.scale !== 1 || window.innerHeight - viewport.height < 80) {
        panel.style.removeProperty("--panel-bottom");
        panel.style.removeProperty("--panel-height");
        return;
      }
      panel.style.setProperty("--panel-bottom", `${inset + 8}px`);
      panel.style.setProperty("--panel-height", `${Math.max(0,viewport.height - 16)}px`);
      frame = requestAnimationFrame(() => {
        const body = panel.querySelector<HTMLElement>(".dialog-body");
        const field = document.activeElement;
        if (!body || !(field instanceof HTMLElement) || !body.contains(field)) return;
        const visible = body.getBoundingClientRect(), rect = field.getBoundingClientRect();
        if (rect.bottom > visible.bottom - 8) body.scrollTop += rect.bottom - visible.bottom + 8;
        else if (rect.top < visible.top + 8) body.scrollTop += rect.top - visible.top - 8;
      });
    };
    update();
    panel.addEventListener("focusin",update);
    viewport.addEventListener("resize",update);
    viewport.addEventListener("scroll",update);
    return () => {
      cancelAnimationFrame(frame);
      panel.removeEventListener("focusin",update);
      viewport.removeEventListener("resize",update);
      viewport.removeEventListener("scroll",update);
      panel.style.removeProperty("--panel-bottom");
      panel.style.removeProperty("--panel-height");
    };
  },[formNode,open]);
  const createKeys = useRef(new Map<string,string>());
  const [timezone] = useState(() => useAuthStore.getState().user?.timezone ?? "Asia/Shanghai");
  const guest = useAuthStore(s => s.status === "guest");
  const userId = useAuthStore(s => s.user?.id);
  const [login, setLogin] = useState<"login" | "register" | null>(null);
  const [draft] = useState(() => !item && handoff && handoff.userId === userId &&
    handoff.path === location.href ? handoff.draft : undefined);
  useEffect(() => {
    if (draft && handoff?.draft === draft) handoff = undefined;
  }, [draft]);
  const invalidate = useInvalidateSchedule();
  const choiceName = useId();
  const [attribute, setAttribute] = useState(draft?.attribute ?? item?.presentation?.attributeTag ?? "");

  const safeTime = initialTime && /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(initialTime) ? initialTime : "09:00";
  const defaultMinutes =
    initialDuration && Number.isInteger(initialDuration) && initialDuration >= 5 && initialDuration <= 1440
      ? initialDuration
      : 60;
  const [initialStart] = useState(() => item ? localInput(item.startAt, timezone)
    : initialTime || initialEndTime ? `${day}T${safeTime}`
    : nextStart(day, timezone, defaultMinutes, busyItems, Date.now()));
  const [start, setStart] = useState(draft?.start ?? initialStart);
  const startClock = useScheduleClock(start, timezone, draft?.startInstant ?? item?.startAt);
  const [initialEndInstant] = useState(() => {
    if (draft || item) return draft?.endInstant ?? item?.endAt;
    if (initialEndTime || !startClock.instant) return;
    return new Date(Date.parse(startClock.instant) + defaultMinutes * 60_000).toISOString();
  });
  const [end, setEnd] = useState(() => {
    if (draft) return draft.end;
    if (initialEndInstant) return localInput(initialEndInstant, timezone);
    if (initialEndTime === "24:00") return `${shiftDay(day, 1)}T00:00`;
    if (initialEndTime && /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(initialEndTime)) return `${day}T${initialEndTime}`;
    return startClock.instant ? localInput(new Date(Date.parse(startClock.instant) + defaultMinutes * 60_000).toISOString(), timezone) : "";
  });
  const endClock = useScheduleClock(end, timezone, initialEndInstant);
  const [title, setTitle] = useState(draft?.title ?? item?.title ?? initialTitle);
  const [notes, setNotes] = useState(draft?.notes ?? item?.notes ?? initialNotes);
  const [deadline, setDeadline] = useState(draft?.deadline ?? (item?.deadlineAt ? localInput(item.deadlineAt, timezone) : ""));
  const deadlineClock = useScheduleClock(deadline, timezone, draft?.deadlineInstant ?? item?.deadlineAt);
  const [allowOverlap, setAllowOverlap] = useState(draft?.allowOverlap ?? false);
  const [category, setCategory] = useState<Item["category"]>(draft?.category ?? item?.category ?? initialCategory ?? "deep_work");
  const [load, setLoad] = useState<Item["cognitiveLoad"]>(draft?.load ?? item?.cognitiveLoad ?? "medium");
  const [protection, setProtection] = useState<Item["flexibility"]>(draft?.protection ?? item?.flexibility ?? "flexible");
  const [reminder, setReminder] = useState(draft?.reminder ?? item?.reminderMinutes ?? 30);
  const [validation, setValidation] = useState<unknown>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [invalid, setInvalid] = useState<Record<string, boolean>>({});
  const [confirmDiscard, setConfirmDiscard] = useState(false);
  const instants = { startInstant:startClock.instant, endInstant:endClock.instant, deadlineInstant:deadlineClock.instant };
  const snapshot = JSON.stringify({ ...instants, start, end, title, notes, deadline, allowOverlap, category, load, protection, reminder, attribute });
  const [original] = useState(draft ? "" : snapshot);
  function requestClose() {
    if (pending) return;
    if (snapshot !== original) setConfirmDiscard(true);
    else onClose();
  }
  function clearInvalid(name: string) { setInvalid(previous => ({ ...previous, [name]: false })); setValidation(null); }

  function createOnce(body: ApiComponents["CreateScheduleItemRequest"]) {
    // One key per submitted payload in this editor, including an A → B → A retry.
    const signature = JSON.stringify([userId,body]);
    const key = createKeys.current.get(signature) ?? createLocalId();
    createKeys.current.set(signature,key);
    return createScheduleItem(body,key);
  }
  const save = useMutation({
    mutationFn: async (body: ApiComponents["CreateScheduleItemRequest"]) =>
      item
        ? unwrap(
            await apiClient.PATCH("/api/v1/schedule/items/{id}", {
              params: { path: { id: item.id }, header: { "X-Expected-Updated-At": item.updatedAt } },
              body: { ...body, ...(!body.deadlineAt ? { clearDeadline: true } : {}) },
            }),
          )
        : createOnce(body),
    onError: error => { if (isProblemCode(error, "STALE_BASELINE_VERSION")) void invalidate(); },
    onSuccess: async () => {
      await invalidate();
      onClose();
    },
  });

  const remove = useRemoveSchedule(item, onClose);
  const complete = useMutation({
    mutationFn: async () => {
      if (item) {
        unwrap(
          await apiClient.PATCH("/api/v1/schedule/items/{id}", {
            params: { path: { id: item.id }, header: { "X-Expected-Updated-At": item.updatedAt } },
            body: { status: item.status === "completed" ? "planned" : "completed" },
          }),
        );
      }
    },
    onError: error => { if (isProblemCode(error, "STALE_BASELINE_VERSION")) void invalidate(); },
    onSuccess: async () => {
      await invalidate();
      onClose();
    },
  });

  const pending = save.isPending || remove.isPending || complete.isPending;

  let duration = 0;
  try {
    duration = Math.round(
      (Date.parse(endClock.resolve()) - Date.parse(startClock.resolve())) / 60_000,
    );
  } catch {
    // Incomplete input stays editable; submit handles validation
  }

  function setDuration(minutes: number) {
    try {
      if (minutes >= 5 && minutes <= 1440) {
        const target = new Date(Date.parse(startClock.resolve()) + minutes * 60_000).toISOString();
        endClock.choose(target);
        setEnd(localInput(target, timezone));
      }
    } catch {
      setValidation(new Error("请先填写完整的开始时间"));
    }
  }

  // Non-blocking lookup against server energy curve for high-load tasks in low-energy windows
  const lowEnergyAdvice = useMemo(() => {
    if (load !== "high" || !energy || !energy.hourlyCurve.length) return null;
    try {
      const startMs = Date.parse(startClock.resolve());
      const endMs = Date.parse(endClock.resolve());
      if (!Number.isFinite(startMs) || !Number.isFinite(endMs) || endMs <= startMs) return null;
      const startDay = start.slice(0, 10);
      if (energy.localDay !== startDay) return null;

      const overlappingPoints = energy.hourlyCurve.filter(point => {
        const ptStart = Date.parse(point.hourStartAt);
        const ptEnd = ptStart + 3_600_000;
        return ptStart < endMs && ptEnd > startMs;
      });
      const strained = overlappingPoints.filter(p => p.tier === "strained" || p.tier === "depleted");
      if (strained.length === 0) return null;

      const lowest = [...strained].sort((a, b) => a.score - b.score)[0];
      const suggestion = findSuggestedWindow(energy, Math.max(15, Math.min(180, duration || 60)), timezone);
      return {
        lowestScore: lowest.score,
        lowestTime: localTime(lowest.hourStartAt, timezone),
        suggestion,
      };
    } catch {
      return null;
    }
  }, [duration, end, energy, load, start, timezone, startClock.instant, endClock.instant]);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending) return;
    if (guest) { setLogin("login"); return; }
    setValidation(null);
    const form = new FormData(event.currentTarget);
    let field = "startAt";
    setInvalid({});
    try {
      const startAt = startClock.resolve();
      field = "endAt";
      const endAt = endClock.resolve();
      if (Date.parse(endAt) <= Date.parse(startAt)) throw new Error("结束时间需要晚于开始时间");
      field = "title";
      const trimmedTitle = String(form.get("title") ?? "").trim();
      if (!trimmedTitle) throw new Error("请填写日程标题");
      field = "deadlineAt";
      const rawDeadline = String(form.get("deadlineAt") ?? "");

      const presentation: ApiComponents["SchedulePresentation"] = {
        ...(attribute ? { attributeTag: attribute as NonNullable<Item["presentation"]>["attributeTag"] } : {}),
        ...(item?.presentation?.goalId && item.presentation.goalTitle
          ? { goalId: item.presentation.goalId, goalTitle: item.presentation.goalTitle }
          : {}),
      };

      save.mutate({
        title: trimmedTitle,
        notes: String(form.get("notes") ?? ""),
        category,
        cognitiveLoad: load,
        flexibility: protection,
        startAt,
        endAt,
        ...(rawDeadline ? { deadlineAt: deadlineClock.resolve() } : {}),
        reminderMinutes: reminder,
        allowOverlap: form.get("allowOverlap") === "on",
        presentation,
      });
    } catch (error) {
      const formNode = event.currentTarget;
      setInvalid({ [field]: true });
      requestAnimationFrame(() => formNode.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus());
      setValidation(error);
    }
  }

  return (
    <><Drawer
      open={open}
      onOpenChange={value => {
        if (!value) requestClose();
      }}
      title={item ? "编辑日程" : "新增日程"}
      footer={<div className="editor-commit">
        {guest && <p>当前为只读预览。{item ? "示例日程无法修改。" : "登录后保留此草稿，确认后再保存。"}</p>}
        {isProblemCode(save.error ?? complete.error, "STALE_BASELINE_VERSION")
          ? <div role="alert" className="inline-error">日程已在其他位置更改。请保留需要的内容，再关闭并重新打开最新日程。</div>
          : <InlineError error={validation ?? save.error ?? remove.error ?? complete.error} />}
        <div className="calendar-drawer-actions">
          <Button form={choiceName + "-form"} type={guest ? "button" : "submit"} onClick={guest ? () => setLogin("login") : undefined} pending={pending}>
            <CalendarDays size={16} />
            {guest ? (item ? "登录正式账号" : "登录后保存") : item ? "保存修改" : "保存日程"}
          </Button>
          <Button variant="ghost" onClick={requestClose} disabled={pending}>
            取消
          </Button>
          {item && !guest && (
            <div className="calendar-editor-secondary">
              <Button
                variant={confirmDelete ? "danger" : "ghost"}
                size="sm"
                disabled={pending || !!item.meetingProposalId}
                onClick={() => (confirmDelete ? remove.mutate() : setConfirmDelete(true))}
              >
                <Trash2 size={14} />
                {confirmDelete ? "确认删除" : "删除"}
              </Button>
              <Button variant="ghost" size="sm" disabled={pending} onClick={() => complete.mutate()}>
                <CheckCheck size={14} />
                {item.status === "completed" ? "重新打开" : "标记完成"}
              </Button>
            </div>
          )}
        </div></div>}
      className="calendar-drawer schedule-editor-drawer"
    >
      <form ref={setFormNode} id={choiceName + "-form"} onSubmit={submit} className="calendar-drawer-stack schedule-editor-form"
        onInvalidCapture={event => { const field = event.target as HTMLInputElement; if (field.name) setInvalid(previous => ({ ...previous, [field.name]: true })); }}
        onChangeCapture={event => { const field = event.target; if ((field instanceof HTMLInputElement || field instanceof HTMLTextAreaElement || field instanceof HTMLSelectElement) && field.name) clearInvalid(field.name); }}>
        <fieldset disabled={pending} className="calendar-drawer-stack">
          {draft && <Notice>已恢复预览时填写的草稿。请核对日期和时间，再保存到当前账号。</Notice>}
          {!item && !draft && !initialTime && start === initialStart && start.slice(0, 10) !== day &&
            <Notice>所选日期剩余时间不足，已将开始时间移至 {start.slice(0, 10)}，可自行调整。</Notice>}
          {onImport && !item && (
            <button type="button" className="calendar-import-shortcut" onClick={onImport}>
              <FileUp size={16} />
              导入课表或已有日程
              <span>Excel / CSV / ICS</span>
            </button>
          )}

          <section className="calendar-schedule-title">
            <label className="calendar-title-label" htmlFor="schedule-editor-title">
              <span>日程主题</span>
              <small>必填项</small>
            </label>
            <div className="calendar-field-group">
              <div className="field schedule-title-field">
                <textarea
                  id="schedule-editor-title"
                  name="title"
                  aria-label="日程标题"
                  required
                  aria-invalid={!!invalid.title}
                  maxLength={200}
                  value={title}
                  onChange={event => setTitle(event.target.value)}
                  placeholder="输入日程名称…"
                  rows={2}
                  autoFocus
                />
              </div>
            </div>
          </section>

          <details className="schedule-note-options" open={Boolean(!item && initialNotes)}><summary>备注（可选）{notes && <span className="schedule-saved-summary">{notes.length > 28 ? notes.slice(0,28) + "…" : notes}</span>}</summary>          <label className="field">
            备注（可选）
            <textarea
              name="notes"
              rows={2}
              maxLength={4000}
              value={notes}
              onChange={event => setNotes(event.target.value)}
              placeholder="地点、准备事项或其他说明…"
            />
          </label></details>

          <section className="calendar-field-group calendar-editor-time">
            <h3>
              <Clock3 size={16} /> 日期、时间与时长
            </h3>
            <DateTimeField
              timezone={timezone}
              label="开始时间"
              name="startAt"
              aria-invalid={!!invalid.startAt}
              type="datetime-local"
              required
              value={start}
              onChange={value => { setStart(value); clearInvalid("startAt"); }}
            />
            <ClockChoice label="开始时间" clock={startClock} />
            <div className="calendar-editor-end-duration">
              <DateTimeField
                timezone={timezone}
                label="结束时间"
                name="endAt"
                aria-invalid={!!invalid.endAt}
                type="datetime-local"
                required
                value={end}
                onChange={value => { setEnd(value); clearInvalid("endAt"); }}
              />
              <label className="field">
                时长（分钟）
                <input
                  type="number"
                  name="duration"
                  aria-invalid={!!invalid.duration}
                  aria-label="时长（分钟）"
                  min={5}
                  max={1440}
                  step={5}
                  value={duration || ""}
                  onChange={event => setDuration(Number(event.target.value))}
                />
              </label>
            </div>
            <ClockChoice label="结束时间" clock={endClock} />
            <p className="calendar-field-note">{timezone} · 完整起止日期支持跨天</p>
          </section>

          <section className="calendar-option-section">
            <details className="schedule-scene-options" open={Boolean(attribute)}><summary><Tag size={15} /> 日程场景（可选）</summary>
            <div className="calendar-category-chips calendar-reference-tags" role="group" aria-label="日程场景（可选）">
              {scheduleAttributes.map(tag => (
                <button
                  type="button"
                  key={tag.id}
                  data-attribute={tag.id}
                  aria-pressed={attribute === tag.id}
                  onClick={() => {
                    setAttribute(attribute === tag.id ? "" : tag.id);
                    setCategory(tag.category);
                  }}
                  style={{ "--event-accent": tag.color } as import("react").CSSProperties}
                >
                  <i style={{ background: tag.color }} />
                  {tag.label}
                </button>
              ))}
            </div>
            </details><h3>任务类型（单选）</h3>
            <div className="calendar-category-chips calendar-persisted-categories" role="radiogroup" aria-label="日程类型">
              {Object.entries(categoryLabels).map(([value, label]) => (
                <button
                  type="button"
                  key={value}
                  data-category={value}
                  role="radio"
                  aria-checked={category === value}
                  tabIndex={category === value ? 0 : -1}
                  onKeyDown={event => {
                    const keys = ["ArrowLeft", "ArrowUp", "ArrowRight", "ArrowDown", "Home", "End"];
                    if (!keys.includes(event.key)) return;
                    event.preventDefault();
                    const group = Array.from(event.currentTarget.parentElement!.querySelectorAll("button"));
                    const next = event.key === "Home" ? 0 : event.key === "End" ? group.length - 1 :
                      (group.indexOf(event.currentTarget) + (keys.indexOf(event.key) < 2 ? -1 : 1) + group.length) % group.length;
                    group[next].focus();
                    group[next].click();
                  }}
                  onClick={() => {
                    setCategory(value as Item["category"]);
                    if (scheduleAttributes.find(tag => tag.id === attribute)?.category !== value) {
                      setAttribute("");
                    }
                  }}
                >
                  {label}
                </button>
              ))}
            </div>
            <input type="hidden" name="category" value={category} />
          </section>

          <details className="schedule-advanced-options" open={Boolean(invalid.deadlineAt) || undefined}><summary>更多安排选项<span>{loadLabels[load]} · {protection === "hard_locked" ? "时间固定" : protection === "focus_shield" ? "专注保护" : "允许调整时间"} · {reminder ? `提前 ${reminder} 分钟提醒` : "不提醒"}{deadline ? " · 有截止时间" : ""}</span></summary>
          <section className="calendar-field-group calendar-load-assessment">
            <div className="calendar-load-heading">
              <h3>用脑强度</h3>
              <strong>
                {load === "high" ? "高负荷 (5/5)" : load === "medium" ? "中等 (3/5)" : "低负荷 (1/5)"}
              </strong>
            </div>
            <div className="calendar-load-gauge" aria-label={`自选认知负荷：${loadLabels[load]}`}>
              {Array.from({ length: 5 }, (_, index) => (
                <i
                  key={index}
                  data-filled={index < (load === "high" ? 5 : load === "medium" ? 3 : 1)}
                  data-index={index}
                />
              ))}
            </div>
            <div className="calendar-pills" role="group" aria-label="认知负荷">
              {Object.entries(loadLabels).map(([value, label]) => (
                <button
                  type="button"
                  key={value}
                  aria-label={label}
                  aria-pressed={load === value}
                  onClick={() => setLoad(value as Item["cognitiveLoad"])}
                >
                  {value === "high" ? "高负荷" : value === "medium" ? "中负荷" : "低负荷"}
                </button>
              ))}
            </div>
            <input type="hidden" name="cognitiveLoad" value={load} />

            {lowEnergyAdvice && (
              <div
                role="status"
                className="mt-2 rounded-xl border border-energy-strained/35 bg-energy-strained-bg p-3 text-xs text-energy-strained"
              >
                <div className="flex items-start gap-2">
                  <AlertTriangle size={15} className="mt-0.5 shrink-0" aria-hidden="true" />
                  <div className="flex-1">
                    <strong>精力低谷提醒</strong>
                    <p className="mt-0.5 leading-relaxed opacity-90">
                      所选时段在 {lowEnergyAdvice.lowestTime} 左右预测精力偏低（{lowEnergyAdvice.lowestScore} 分），安排高负荷任务容易加速疲劳。
                      {lowEnergyAdvice.suggestion ? `建议改至 ${lowEnergyAdvice.suggestion.label}（${lowEnergyAdvice.suggestion.score} 分）。` : ""}
                    </p>
                    {lowEnergyAdvice.suggestion && (
                      <button
                        type="button"
                        className="mt-2 inline-flex items-center gap-1 rounded-lg bg-surface-container-lowest px-2.5 py-1 text-xs font-semibold text-primary shadow-xs hover:bg-surface-container"
                        onClick={() => {
                          const suggestion = lowEnergyAdvice.suggestion!;
                          startClock.choose(suggestion.start);
                          endClock.choose(suggestion.end);
                          setStart(localInput(suggestion.start, timezone));
                          setEnd(localInput(suggestion.end, timezone));
                        }}
                      >
                        <Clock3 size={12} /> 采用建议时段
                      </button>
                    )}
                  </div>
                </div>
              </div>
            )}
          </section>

          <fieldset className="calendar-field-group calendar-constraints">
            <legend>
              <ShieldCheck size={16} /> 排期约束（单选）
            </legend>
            {(
              [
                { value: "flexible", label: "允许调整时间", note: "允许在你确认的救援方案中调整时间" },
                { value: "hard_locked", label: "时间固定", note: "保持原定时段，重排时锁定不移动" },
                { value: "focus_shield", label: "深度专注保护", note: "标记为专注保护时段，团队排会尽量避开" },
              ] as const
            ).map(mode => (
              <label
                className="calendar-constraint-choice"
                key={mode.value}
                data-selected={protection === mode.value}
              >
                <input
                  type="radio"
                  name={choiceName}
                  value={mode.value}
                  checked={protection === mode.value}
                  onChange={() => setProtection(mode.value)}
                />
                <span>
                  <strong>{mode.label}</strong>
                  <small>{mode.note}</small>
                </span>
              </label>
            ))}
            <input name="flexibility" type="hidden" value={protection} />
          </fieldset>

          <section className="calendar-option-section">
            <h3>
              <AlarmClock size={15} /> 提前提醒
            </h3>
            <div className="calendar-pills" role="group" aria-label="提前提醒">
              {[10, 30, 0].map(minutes => (
                <button
                  type="button"
                  key={minutes}
                  aria-pressed={reminder === minutes}
                  onClick={() => setReminder(minutes)}
                >
                  {minutes ? `提前 ${minutes} 分钟` : "不提醒"}
                </button>
              ))}
            </div>
            {![0, 10, 30].includes(reminder) && (
              <p className="calendar-field-note">当前提醒：提前 {reminder} 分钟，保存时保留。</p>
            )}
            <input name="reminderMinutes" type="hidden" value={reminder} />
          </section>

          <DateTimeField
            timezone={timezone}
            label="截止时间（可选）"
            name="deadlineAt"
            aria-invalid={!!invalid.deadlineAt}
            type="datetime-local"
            value={deadline}
            onChange={value => { setDeadline(value); clearInvalid("deadlineAt"); }}
          />

          <ClockChoice label="截止时间" clock={deadlineClock} />
          <label className="calendar-overlap">
            <input
              type="checkbox"
              name="allowOverlap"
              checked={allowOverlap}
              onChange={event => setAllowOverlap(event.target.checked)}
            />
            我确认允许与已有日程重叠
          </label>
          </details>
        </fieldset>

        {confirmDelete && <Notice>删除后 30 分钟内可在此标签页撤销，最多保留 5 条。团队会议请在团队页取消或拒绝。</Notice>}

      </form>
    </Drawer>
    {login && <AuthModal open mode={login} blocking={false} onModeChange={setLogin}
      onClose={() => setLogin(null)}
      beforeSessionChange={id => {
        if (item) return;
        const transfer = { userId: id, path: location.href, draft: {
          ...instants, title, start, end, notes, deadline, category, load, protection, reminder, attribute, allowOverlap,
        } };
        handoff = transfer;
        window.setTimeout(() => { if (handoff === transfer) handoff = undefined; }, 15000);
      }} />}
    <Dialog open={confirmDiscard} onOpenChange={setConfirmDiscard} title="放弃未保存的修改？" description="关闭后，本次修改将不会保存。你也可以返回继续编辑。"><div className="form-actions"><Button variant="outline" onClick={() => setConfirmDiscard(false)}>继续编辑</Button><Button variant="danger" onClick={() => { setConfirmDiscard(false); onClose(); }}>放弃修改</Button></div></Dialog></>
  );
}
