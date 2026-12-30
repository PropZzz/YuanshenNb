import { useEffect, useMemo, useRef, useState } from "react";
import * as m from "motion/react-m";
import { useReducedMotion } from "motion/react";
import { useMutation } from "@tanstack/react-query";
import { useSearchParams } from "react-router-dom";
import { ShieldCheck } from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { isProblemCode } from "@/api/errors";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { ErrorState, InlineError, LoadingState } from "@/components/ui/states";
import { useToast } from "@/components/ui/toast";
import { useEnergy } from "@/features/energy/queries";
import {
  dayRange,
  isValidDay,
  localDate,
  localTime,
  monthDays,
  shiftDay,
  shiftMonth,
  weekDays,
} from "@/lib/datetime";
import { useAuthStore } from "@/stores/auth-store";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { CalendarOptionsDrawer, useCalendarOptions } from "./calendar-options";
import { CalendarSummary } from "./calendar-summary";
import { RecentRemovals } from "./recent-removals";
import { CalendarToolbar, type CalendarView } from "./calendar-toolbar";
import { GanttMap, MonthMap } from "./calendar-views";
import { useInvalidateSchedule, useSchedules } from "./queries";
import { RescuePanel } from "./rescue-panel";
import { ScheduleDetail } from "./schedule-detail";
import { ScheduleEditor } from "./schedule-editor";
import { ScheduleImport } from "./schedule-import";
import { TimeMap } from "./time-map";
import "./calendar-drawers.css";

const secondaryKeys = [
  "time",
  "endTime",
  "new",
  "edit",
  "id",
  "detail",
  "options",
  "import",
  "rescue",
  "trigger",
  "return",
  "title",
  "duration",
  "notes",
  "category",
  "load",
  "deadline",
];

function useClosingValue(value: string | null) {
  const [retained, setRetained] = useState(value);
  useEffect(() => {
    if (value) {
      setRetained(value);
      return;
    }
    const timer = window.setTimeout(() => setRetained(null), 260);
    return () => window.clearTimeout(timer);
  }, [value]);
  return value ?? retained;
}

function supportsCalendarDate(value: string | null | undefined, timezone: string): value is string {
  if (!isValidDay(value)) return false;
  try {
    const dates = monthDays(value);
    dayRange(dates[0], timezone, dates.length);
    return true;
  } catch {
    return false;
  }
}

export function CalendarPage() {
  const timezone = useAuthStore(s => s.user?.timezone ?? "Asia/Shanghai");
  const today = localDate(new Date(), timezone);
  const [params, setParams] = useSearchParams();
  const capturePrefill = useMemo<ApiComponents["UrgentTaskDTO"] | undefined>(() => {
    if (params.get("rescue") !== "1") return undefined;
    const title = params.get("title")?.trim(), durationMinutes = Number(params.get("duration")), cognitiveLoad = params.get("load"), deadlineAt = params.get("deadline");
    if (!title || title.length > 200 || !Number.isInteger(durationMinutes) || durationMinutes < 15 || durationMinutes > 480 || !["low", "medium", "high"].includes(cognitiveLoad ?? "") || !deadlineAt || !Number.isFinite(Date.parse(deadlineAt))) return undefined;
    return { title, notes: params.get("notes") ?? "", durationMinutes, cognitiveLoad: cognitiveLoad as ApiComponents["CognitiveLoad"], deadlineAt: new Date(deadlineAt).toISOString() };
  }, [params]);
  const toast = useToast();
  const invalidate = useInvalidateSchedule();

  const [defaultView] = useState<CalendarView>(() => (window.innerWidth < 780 ? "day" : "week"));
  const requestedDay = params.get("day");
  const day = supportsCalendarDate(requestedDay, timezone) ? requestedDay : today;
  const view = (["day", "week", "month", "gantt"].includes(params.get("view") ?? "")
    ? params.get("view")
    : defaultView) as CalendarView;
  const ganttScale = params.get("scale") === "day" ? "day" : "week";
  const previousView = useRef<CalendarView>(view);
  const viewOrder: Record<CalendarView, number> = { day: 0, week: 1, month: 2, gantt: 3 };
  const reduceMotion = useReducedMotion();
  const transitionDirection = viewOrder[view] >= viewOrder[previousView.current] ? 1 : -1;
  useEffect(() => {
    previousView.current = view;
  }, [view]);

  const [selectionError, setSelectionError] = useState("");
  const [editing, setEditing] = useState<ApiComponents["ScheduleItemDTO"]>();
  const [detailItem, setDetailItem] = useState<ApiComponents["ScheduleItemDTO"]>();
  const [deleteRequestId, setDeleteRequestId] = useState<string>();
  const [railOpen, setRailOpen] = useState(() => typeof window.matchMedia === "function" && window.matchMedia("(min-width: 1280px)").matches);
  const [rescuePreview, setRescuePreview] = useState<ApiComponents["RescueOptionPlan"]>();
  const [overlapPending, setOverlapPending] = useState<{
    item: ApiComponents["ScheduleItemDTO"];
    startAt: string;
    endAt: string;
    detail: string;
  } | null>(null);

  function navigateCalendar(change: { day?: string; view?: CalendarView; scale?: "day" | "week" }) {
    if (change.day !== undefined && !supportsCalendarDate(change.day, timezone)) {
      setSelectionError("该日期无法显示，请重新选择有效日期。");
      return;
    }
    setSelectionError("");
    const next = new URLSearchParams(params);
    next.set("day", change.day ?? day);
    next.set("view", change.view ?? view);
    next.set("scale", change.scale ?? ganttScale);
    if (next.toString() !== params.toString()) setParams(next);
  }

  const setDay = (value: string) => navigateCalendar({ day: value });
  const setView = (value: CalendarView) => navigateCalendar({ view: value });
  const setGanttScale = (value: "day" | "week") => navigateCalendar({ scale: value });

  const days =
    view === "month"
      ? monthDays(day)
      : view === "day" || (view === "gantt" && ganttScale === "day")
        ? [day]
        : weekDays(day);
  const range = dayRange(days[0], timezone, days.length);
  const schedule = useSchedules(range.from, range.to);
  const energy = useEnergy(day);
  const ownerId = useAuthStore(state => state.user?.id), sessionEpoch = useAuthStore(state => state.sessionEpoch);
  const calendarFocus = useAssistantBridgeStore(state => state.calendarFocus);
  const [savedFocus, setSavedFocus] = useState<{ id: string; itemId?: string; ownerId?: string; epoch: number }>();
  useEffect(() => {
    if (!calendarFocus) return;
    useAssistantBridgeStore.getState().consumeCalendarFocus(calendarFocus.id);
    if (!supportsCalendarDate(calendarFocus.day, timezone)) return;
    const next = new URLSearchParams(params);
    secondaryKeys.forEach(key => next.delete(key));
    next.set("day", calendarFocus.day);
    next.set("view", "day");
    setSavedFocus({ id: calendarFocus.id, itemId: calendarFocus.highlightItemId, ownerId, epoch: sessionEpoch });
    setParams(next);
  }, [calendarFocus, ownerId, sessionEpoch, timezone, params, setParams]);
  useEffect(() => {
    const bridge = useAssistantBridgeStore.getState();
    bridge.syncContext({ activeRoute: "/calendar", focusedDay: day, ...(bridge.uiContext.focusedDay && bridge.uiContext.focusedDay !== day ? { selectedItemId: undefined, selectedItemTitle: undefined } : {}) });
  }, [day, ownerId, sessionEpoch]);
  const displayOptions = useCalendarOptions();

  const newOpen = params.has("new");
  const rescueOpen = params.has("rescue");
  const detailId = params.get("detail");
  const selectedContextItem = schedule.data?.items.find(item => item.id === (detailId ?? params.get("edit"))) ?? (detailItem?.id === detailId ? detailItem : undefined);
  useEffect(() => {
    if (selectedContextItem) useAssistantBridgeStore.getState().syncContext({ activeRoute: "/calendar", selectedItemId: selectedContextItem.id, selectedItemTitle: selectedContextItem.title });
  }, [selectedContextItem?.id, selectedContextItem?.title, ownerId, sessionEpoch]);
  useEffect(() => {
    setDeleteRequestId(current => current === detailId ? current : undefined);
  }, [detailId]);
  const editId = params.get("edit") ?? (newOpen ? params.get("id") : null);
  const retainedDetail = useClosingValue(detailId);
  const retainedEditor = useClosingValue(
    newOpen ? editId ?? "new" : params.has("import") && params.get("return") === "new" ? "new" : null,
  );
  const retainedOptions = useClosingValue(params.has("options") ? "options" : null);
  const retainedImport = useClosingValue(params.has("import") ? "import" : null);
  const editorItem =
    retainedEditor && retainedEditor !== "new"
      ? editing?.id === retainedEditor
        ? editing
        : schedule.data?.items.find(item => item.id === retainedEditor)
      : undefined;
  const requestedTrigger = params.get("trigger");
  const initialTrigger =
    requestedTrigger === "wearable_fatigue" || requestedTrigger === "team_meeting_overload"
      ? requestedTrigger
      : "urgent_task";

  function openSecondary(name: string, value = "1", extra: Record<string, string> = {}) {
    setDeleteRequestId(undefined);
    setParams(previous => {
      const next = new URLSearchParams(previous);
      const handingOffDraft = (name === "import" && extra.return === "new")
        || (name === "new" && previous.has("import") && previous.get("return") === "new");
      const draftKeys = ["time", "endTime", "title", "duration", "notes", "category"];
      secondaryKeys.forEach(key => { if (!handingOffDraft || !draftKeys.includes(key)) next.delete(key); });
      next.set(name, value);
      Object.entries(extra).forEach(([k, v]) => next.set(k, v));
      return next;
    });
  }

  function closeSecondary() {
    setDeleteRequestId(undefined);
    setParams(
      previous => {
        const next = new URLSearchParams(previous);
        secondaryKeys.forEach(key => next.delete(key));
        return next;
      },
      { replace: true },
    );
  }

  function openDetail(item: ApiComponents["ScheduleItemDTO"], requestDelete = false) {
    setDetailItem(item);
    openSecondary("detail", item.id, { day: localDate(item.startAt, timezone), view, scale: ganttScale });
    setDeleteRequestId(requestDelete && !item.meetingProposalId ? item.id : undefined);
  }

  function edit(item: ApiComponents["ScheduleItemDTO"]) {
    setEditing(item);
    openSecondary("new", "1", { edit: item.id, day: localDate(item.startAt, timezone), view, scale: ganttScale });
  }

  function createAt(date: string, time = "09:00", endTime?: string) {
    openSecondary("new", "1", {
      day: date,
      time,
      ...(endTime ? { endTime } : {}),
      view,
      scale: ganttScale,
    });
  }

  function stepPeriod(direction: 1 | -1) {
    if (view === "month") setDay(shiftMonth(day, direction));
    else if (view === "day" || (view === "gantt" && ganttScale === "day")) setDay(shiftDay(day, direction));
    else setDay(shiftDay(day, direction * 7));
  }

  const moveOrResize = useMutation({
    mutationFn: async ({
      item,
      startAt,
      endAt,
      allowOverlap,
    }: {
      item: ApiComponents["ScheduleItemDTO"];
      startAt: string;
      endAt: string;
      allowOverlap?: boolean;
    }) =>
      unwrap(
        await apiClient.PATCH("/api/v1/schedule/items/{id}", {
          params: { path: { id: item.id }, header: { "X-Expected-Updated-At": item.updatedAt } },
          body: { startAt, endAt, ...(allowOverlap ? { allowOverlap: true } : {}) },
        }),
      ),
    onSuccess: async (_, vars) => {
      setOverlapPending(null);
      await invalidate();
      toast.push({
        tone: "success",
        title: `已调整「${vars.item.title}」`,
        description: `${localTime(vars.startAt, timezone)}–${localTime(vars.endAt, timezone)}`,
      });
    },
    onError: (err, vars) => {
      if (isProblemCode(err, "STALE_BASELINE_VERSION") || isProblemCode(err, "CONFLICT")) {
        setOverlapPending(null);
        void invalidate();
      }
      if (isProblemCode(err, "CONFLICT_SCHEDULE_OVERLAP") && !vars.allowOverlap) {
        setOverlapPending({
          item: vars.item,
          startAt: vars.startAt,
          endAt: vars.endAt,
          detail: err instanceof Error ? err.message : "新时段与锁定日程存在冲突",
        });
      }
    },
  });

  const periodUnit =
    view === "month" ? "月" : view === "day" || (view === "gantt" && ganttScale === "day") ? "天" : "周";

  return (
    <div className="calendar-page">
      <CalendarToolbar
        day={day}
        today={today}
        timezone={timezone}
        view={view}
        periodUnit={periodUnit}
        weekly={view === "week" || (view === "gantt" && ganttScale === "week")}
        options={displayOptions.options}
        railOpen={railOpen}
        error={selectionError || (requestedDay && !supportsCalendarDate(requestedDay, timezone) ? "日期无效或超出可显示范围，已显示今天，请重新选择。" : undefined)}
        onSelectDay={setDay}
        onChangeView={setView}
        onStepPeriod={stepPeriod}
        onChangeOptions={displayOptions.update}
        onOpen={openSecondary}
        onToggleRail={() => setRailOpen(open => !open)}
        onRefresh={() => void schedule.refetch()}
      />

      <RecentRemovals timezone={timezone} />
      {moveOrResize.error && !isProblemCode(moveOrResize.error, "CONFLICT_SCHEDULE_OVERLAP") && (
        <div className="my-3">
          {isProblemCode(moveOrResize.error, "STALE_BASELINE_VERSION") || isProblemCode(moveOrResize.error, "CONFLICT")
            ? <div className="inline-error" role="alert">日程已在其他位置更改，本次调整未保存。请核对最新日程后再试。</div>
            : <InlineError error={moveOrResize.error} />}
        </div>
      )}


      {energy.isError && <div className="calendar-energy-retry">
        <span role="status">{energy.data ? "精力更新失败，当前显示上次的预测。" : "所选日期的精力预测暂不可用。"}</span>
        <Button variant="outline" disabled={energy.isFetching} onClick={() => void energy.refetch()}>重试精力预测</Button>
      </div>}
      {!energy.isError && energy.data?.overloadAlert && <div className="overload-banner" role="status"><ShieldCheck size={16} /><span>{energy.data.overloadAlert.message}</span><Button variant="ghost" size="sm" onClick={() => useAssistantBridgeStore.getState().requestLaunch({ prompt: "请核对这天的精力过载和日程，帮我生成减负重排方案，先展示待确认提案。", autoSend: true, focusDay: day }, { activeRoute: "/calendar", focusedDay: day })}>让 AI 帮我减负重排</Button></div>}

      <div className="calendar-workspace" data-rail-open={railOpen}>
        <RescuePanel
          key={day}
          day={day}
          initialTrigger={initialTrigger}
          initialUrgentTask={capturePrefill}
          forceOpen={rescueOpen}
          onClose={closeSecondary}
          showSidebar={railOpen}
          energy={energy.data}
          sidebarHeader={<CalendarSummary
          day={day}
          today={today}
          timezone={timezone}
          items={schedule.data?.items}
          scheduleError={schedule.isError}
          energy={energy.data}
          energyError={energy.isError}
        />}
          onStageChange={setRescuePreview}
        />

        <div className="calendar-map-column calendar-map-transition">
          {schedule.isPending ? (
            <div className="surface-card">
              <LoadingState label="正在读取时间地图" />
            </div>
          ) : schedule.isError ? (
            <div className="surface-card">
              <ErrorState error={schedule.error} retry={() => void schedule.refetch()} />
            </div>
          ) : (
            <>
              <m.div
                key={`${view}-${days[0]}-${days.length}-${ganttScale}`}
                custom={transitionDirection}
                className="calendar-map-transition-surface"
                variants={{
                  initial: (direction: number) => ({ opacity: 0, x: direction * 22, scale: 0.985 }),
                  animate: { opacity: 1, x: 0, scale: 1 },
                }}
                initial={reduceMotion ? false : "initial"}
                animate="animate"
                exit="exit"
                transition={{ duration: 0.2, ease: [0.22, 1, 0.36, 1] }}
              >
                {view === "month" ? (
                  <MonthMap
                    onOpenDay={date => navigateCalendar({ day: date, view: "day" })}
                    selectedDay={day}
                    days={days}
                    items={schedule.data.items}
                    timezone={timezone}
                    options={displayOptions.options}
                    onSelectDay={setDay}
                    onEdit={openDetail}
                    onCreate={createAt}
                  />
                ) : view === "gantt" ? (
                  <GanttMap
                    selectedDay={day}
                    days={days}
                    items={schedule.data.items}
                    timezone={timezone}
                    ganttScale={ganttScale}
                    options={displayOptions.options}
                    onScaleChange={setGanttScale}
                    onSelectDay={setDay}
                    onEdit={openDetail}
                    onCreate={createAt}
                  />
                ) : (
                  <TimeMap
                    highlightItemId={savedFocus?.ownerId === ownerId && savedFocus?.epoch === sessionEpoch ? savedFocus?.itemId : undefined}
                    highlightRequestId={savedFocus?.id}
                    selectedDay={day}
                    onSelectDay={setDay}
                    days={days}
                    items={schedule.data.items}
                    timezone={timezone}
                    energy={energy.data}
                    showEnergy={displayOptions.options.energyBands}
                    options={displayOptions.options}
                    onEdit={openDetail}
                    onCreate={createAt}
                    onMoveOrResize={(item, startAt, endAt) => moveOrResize.mutate({ item, startAt, endAt })}
                    onRequestDelete={item => openDetail(item, true)}
                    rescuePreview={rescuePreview}
                  />
                )}
              </m.div>
            {schedule.data.items.length === 0 && view !== "gantt" && (
              <p className="calendar-empty-note">
                <ShieldCheck size={13} className="inline mr-1" />
                这段时间尚未安排日程。在时间地图空白处点击或上下拖拽，即可快速创建安排。
              </p>
            )}
            </>
          )}
        </div>
      </div>

      {retainedDetail && (
        <ScheduleDetail
          key={`detail-${retainedDetail}`}
          open={!!detailId}
          id={retainedDetail}
          initialConfirmDelete={!!detailId && deleteRequestId === detailId}
          item={
            detailItem?.id === retainedDetail
              ? detailItem
              : schedule.data?.items.find(item => item.id === retainedDetail)
          }
          loading={schedule.isPending}
          error={schedule.error}
          retry={() => void schedule.refetch()}
          onClose={closeSecondary}
          onEdit={edit}
        />
      )}

      {retainedEditor && (retainedEditor === "new" || editorItem) && (
        <ScheduleEditor
          key={`editor-${editorItem?.id ?? `new-${day}-${params.get("time") ?? ""}-${params.get("endTime") ?? ""}-${params.get("title") ?? ""}-${params.get("category") ?? ""}`}`}
          open={newOpen}
          onClose={closeSecondary}
          day={day}
          item={editorItem}
          energy={energy.data}
          initialTime={params.get("time") ?? undefined}
          busyItems={schedule.data?.items}
          initialEndTime={params.get("endTime") ?? undefined}
          initialTitle={params.get("title") ?? ""}
          initialDuration={Number(params.get("duration") || "") || undefined}
          initialNotes={params.get("notes") ?? ""}
          initialCategory={
            (["deep_work", "meeting", "recovery", "routine", "urgent"].includes(params.get("category") ?? "")
              ? (params.get("category") as ApiComponents["ScheduleItemDTO"]["category"])
              : undefined)
          }
          onImport={() => openSecondary("import", "1", { return: "new" })}
        />
      )}

      {retainedEditor && retainedEditor !== "new" && !editorItem && (
        <ScheduleDetail
          open={newOpen}
          id={retainedEditor}
          loading={schedule.isPending}
          error={schedule.error}
          retry={() => void schedule.refetch()}
          onClose={closeSecondary}
          onEdit={edit}
        />
      )}

      {retainedOptions && (
        <CalendarOptionsDrawer
          open={params.has("options")}
          options={displayOptions.options}
          onChange={displayOptions.update}
          storageError={displayOptions.storageError}
          onClose={closeSecondary}
        />
      )}

      {retainedImport && (
        <ScheduleImport
          open={params.has("import")}
          referenceDay={day}
          existing={schedule.data?.items}
          onClose={() => (params.get("return") === "new" ? openSecondary("new") : closeSecondary())}
        />
      )}

      <Dialog
        open={!!overlapPending}
        onOpenChange={open => {
          if (!open && !moveOrResize.isPending) setOverlapPending(null);
        }}
        title="新时段与锁定安排冲突"
        description={overlapPending?.detail}
      >
        <p className="text-sm text-on-surface-variant leading-relaxed">
          你可以取消本次拖动让日程回到原位，或者确认强制重叠保存。
        </p>
        <div className="form-actions">
          <Button variant="outline" disabled={moveOrResize.isPending} onClick={() => setOverlapPending(null)}>
            取消移动
          </Button>
          <Button
            variant="secondary"
            pending={moveOrResize.isPending}
            onClick={() => {
              if (!overlapPending) return;
              moveOrResize.mutate({
                item: overlapPending.item,
                startAt: overlapPending.startAt,
                endAt: overlapPending.endAt,
                allowOverlap: true,
              });
            }}
          >
            强制重叠保存
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
