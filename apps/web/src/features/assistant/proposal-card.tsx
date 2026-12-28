import { useContext, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router-dom";
import { ArrowRight, CalendarCheck, CalendarPlus, CalendarX, RefreshCw, ShieldCheck } from "lucide-react";
import { apiClient, type ApiComponents } from "@/api/client";
import { assertSuccess, errorMessage, unwrap } from "@/api/unwrap";
import { ApiError } from "@/api/errors";
import { Button } from "@/components/ui/button";
import { CaptureDraftCard, type DraftRow } from "@/features/capture/capture-draft-card";
import { useParseCapture } from "@/features/capture/queries";
import { strategyLabels, useInvalidateSchedule } from "@/features/calendar/queries";
import { dayRange, localDate, localTime } from "@/lib/datetime";
import { queryKeys } from "@/api/query-keys";
import { freshnessLabels } from "@/features/energy/queries";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { buildGhostPreview } from "@/features/calendar/assistant-preview";
import { applyWithReceipt, getReceipt, revertWithReceipt, reconcileRevertWithReceipt } from "./receipts";
import { ProposalBatchContext, type BatchCard } from "./proposal-batch";
import { markProposal, useAssistantIdentity, type Proposal } from "./queries";
import { shiftDraftTime } from "./experience";
import "@/features/capture/capture.css";

const kindLabels: Record<Proposal["kind"], string> = { create_schedule: "新建日程", update_schedule: "调整日程", cancel_schedule: "取消日程", apply_rescue: "应用救援重排", confirm_meeting: "确认团队会议" };
const kindIcons = { create_schedule: CalendarPlus, update_schedule: RefreshCw, cancel_schedule: CalendarX, apply_rescue: ShieldCheck, confirm_meeting: CalendarCheck };
const energyLabels = { peak: "高峰期", steady: "平稳期", strained: "吃紧", depleted: "低电量" };
function TimeMigration({ before, after, reason }: { before?: string; after: string; reason?: string }) {
  return <div className="assistant-time-migration">{before ? <><s>{before}</s><ArrowRight size={14} aria-label="调整至" /></> : <span className="assistant-muted">新增</span>}<strong>{after}</strong>{reason && <small>{reason}</small>}</div>;
}
function createBody(draft: ApiComponents["CaptureDraft"]): ApiComponents["CreateScheduleItemRequest"] {
  return { title: draft.title, notes: draft.notes, category: draft.category, cognitiveLoad: draft.cognitiveLoad, flexibility: draft.flexibility, startAt: draft.startAt, endAt: draft.endAt, deadlineAt: draft.deadlineAt, reminderMinutes: draft.reminderMinutes, presentation: draft.presentation, allowOverlap: !!draft.allowOverlap };
}
function actionError(cause: unknown) { return cause instanceof ApiError && cause.detail ? cause.detail : errorMessage(cause); }

export function ProposalCard({ proposal, sessionId, messageId, timezone, reviewedAt, onAskRefresh }: {
  proposal: Proposal; sessionId: string; messageId: string; timezone: string; reviewedAt: string; onAskRefresh: (text: string) => void;
}) {
  const identity = useAssistantIdentity(), cache = useQueryClient(), invalidate = useInvalidateSchedule(), parse = useParseCapture();
  const group = useContext(ProposalBatchContext), operation = useRef(false), mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  function assertActive() { identity.assertCurrent(); if (!mounted.current) throw new Error("此提案已关闭，请重新打开后核对"); }
  const navigate = useNavigate();
  const ghost = useAssistantBridgeStore(state => state.ghostPreview);
  const [previewPinned, setPreviewPinned] = useState(false);
  const [status, setStatus] = useState(proposal.status), [error, setError] = useState("");
  const [undoConfirm, setUndoConfirm] = useState(false), [notice, setNotice] = useState("");
  const [appliedFocus, setAppliedFocus] = useState<{ startAt: string; endAt: string; itemId: string }>();
  const [row, setRow] = useState<DraftRow | undefined>(() => proposal.createDraft ? { id: proposal.id, draft: proposal.createDraft, selected: true, changed: false } : undefined);
  const createSnapshot = proposal.status === "applied" && proposal.createDraft ? proposal.createDraft : row?.draft ?? proposal.createDraft;
  useEffect(() => {
    // A remote application finalizes the draft. Pending updates must preserve local edits.
    if (proposal.status === "applied" && proposal.createDraft) setRow({ id: proposal.id, draft: proposal.createDraft, selected: true, changed: false });
  }, [proposal.status, proposal.createDraft, proposal.id]);
  const [rescue, setRescue] = useState(proposal.rescueOptions), [strategy, setStrategy] = useState<ApiComponents["RescueStrategy"] | undefined>(proposal.rescueOptions?.options.find(option => option.feasible)?.strategy);
  const [checked, setChecked] = useState(false), [freshAt, setFreshAt] = useState(Date.parse(reviewedAt));
  const [clock, setClock] = useState(Date.now);
  useEffect(() => { const timer = window.setInterval(() => setClock(Date.now()), 15_000); return () => window.clearInterval(timer); }, []);
  const workspaces = useSyncExternalStore(
    listener => cache.getQueryCache().subscribe(listener),
    () => cache.getQueryData<ApiComponents["WorkspaceListResponse"]>(queryKeys.workspaces.all),
  );
  const workspaceName = workspaces?.workspaces?.find(workspace => workspace.id === proposal.workspaceId)?.name ?? "当前团队工作区";
  const receipt = identity.ownerId ? getReceipt(identity.ownerId, proposal.id) : undefined;
  const reverting = receipt?.state === "reverting" || receipt?.state === "revert_uncertain", revertedUnsynced = receipt?.state === "reverted_unsynced";
  // A lost status response can leave a local receipt unsynced even after history shows reverted.
  const reverted = !revertedUnsynced && (status === "reverted" || proposal.status === "reverted" || receipt?.state === "reverted");
  const saved = receipt?.state === "saved", uncertain = receipt?.state === "uncertain";
  const applied = !reverted && !saved && (status === "applied" || proposal.status === "applied" || receipt?.state === "marked" || reverting || revertedUnsynced), dismissed = status === "dismissed" || proposal.status === "dismissed";
  const [reviewRequired, setReviewRequired] = useState(false);
  const stale = reviewRequired || !Number.isFinite(freshAt) || clock - freshAt > 5 * 60_000;
  const refresh = useMutation({ retry: false, mutationFn: async (changedRow?: DraftRow) => {
    assertActive(); if (operation.current || group?.isRunning()) return; operation.current = true; setError("");
    try {
    const draftRow = changedRow ?? row;
    if (draftRow) {
      const out = await parse.mutateAsync({ previousDrafts: [draftRow.draft], clientNow: new Date().toISOString(), timezone });
      assertActive(); if (!out.drafts[0]) throw new Error("未收到核对后的草稿，请重试"); setRow({ ...draftRow, draft: out.drafts[0], changed: false }); setReviewRequired(false); setFreshAt(Date.now());
    } else if (proposal.rescueRequest) {
      const out = unwrap(await apiClient.POST("/api/v1/schedule/rescue/options", { body: proposal.rescueRequest }));
      assertActive(); setRescue(out); setReviewRequired(false); setStrategy(out.options.find(option => option.feasible)?.strategy); setFreshAt(Date.now());
    } else onAskRefresh(`请重新查询当前日程与团队情况，重新生成“${proposal.summary}”的待确认提案。`);
    } finally { operation.current = false; }
  }, onError: cause => { try { assertActive(); setError(errorMessage(cause)); } catch { /* Ignore late work. */ } } });
  const apply = useMutation({ retry: false, networkMode: "always", mutationFn: async (batch: boolean) => {
    assertActive();
    if (operation.current || !batch && group?.isRunning()) throw new Error("此提案正在处理，请等待完成");
    if (batch && !isBatchEligible(true)) throw new Error("此项已变化或需要单独核对，已跳过批量确认");
    operation.current = true; setError("");
    try {
    if (!identity.ownerId) throw new Error("请先登录");
    if (!saved && status !== "pending" || dismissed || applied || reverted) return;
    if (!saved) {
      if (reviewRequired || !Number.isFinite(freshAt) || Date.now() - freshAt > 5 * 60_000) throw new Error("建议已有一段时间，请刷新方案后重新确认");
      if (hard) throw new Error("存在硬冲突，请重新安排时间或请求救援");
      if (unavailable) throw new Error("请先核对草稿或时间重叠，再确认执行");
      if (proposal.item) {
        const list = unwrap(await apiClient.GET("/api/v1/schedule/items", { params: { query: { from: proposal.item.startAt, to: proposal.item.endAt } } }));
        assertActive();
        const current = list.items.find(item => item.id === proposal.item?.id);
        if (!current || current.updatedAt !== proposal.item.updatedAt) throw new Error("原日程已变化，请让助手重新查询并生成提案");
      }
    }
    // No async boundary follows this final review before the receipt reserves the business write.
    // A local rejection is known not to have sent a request and must not become an uncertain receipt.
    if (batch && !isBatchEligible(true)) throw new Error("此项已变化或需要单独核对，已跳过批量确认");
    await applyWithReceipt(identity.ownerId, proposal.id, async () => {
      assertActive();
      switch (proposal.kind) {
        case "create_schedule": {
          if (!row || row.changed) throw new Error("请先更新草稿");
          const allowOverlap = !batch && row.draft.conflicts.length > 0 && row.draft.allowOverlap === true;
          const out = unwrap(await apiClient.POST("/api/v1/schedule/items", {
            body: { ...createBody(row.draft), allowOverlap },
            params: { header: { "Idempotency-Key": proposal.id, ...(!allowOverlap ? { "X-Require-Conflict-Free": true } : {}) } },
          }));
          if (!out.item?.id) throw new Error("未收到保存回执，请核对日历");
          setAppliedFocus({ startAt: out.item.startAt ?? row.draft.startAt, endAt: out.item.endAt ?? row.draft.endAt, itemId: out.item.id });
          return { resourceId: out.item.id, ...(out.item.updatedAt ? { resourceVersion: out.item.updatedAt } : {}) };
        }
        case "update_schedule": {
          if (!proposal.item || !proposal.update) throw new Error("缺少调整信息");
          const out = unwrap(await apiClient.PATCH("/api/v1/schedule/items/{id}", { params: { path: { id: proposal.item.id }, header: { "X-Expected-Updated-At": proposal.item.updatedAt, ...(batch || !needsOverlap || !checked ? { "X-Require-Conflict-Free": true } : {}) } }, body: { ...proposal.update, allowOverlap: checked } }));
          setAppliedFocus({ startAt: out.item.startAt ?? proposal.update.startAt ?? proposal.item.startAt, endAt: out.item.endAt ?? proposal.update.endAt ?? proposal.item.endAt, itemId: out.item.id });
          return out.item.id;
        }
        case "cancel_schedule": {
          if (!proposal.item) throw new Error("缺少待取消的日程");
          assertSuccess(await apiClient.DELETE("/api/v1/schedule/items/{id}", { params: { path: { id: proposal.item.id }, header: { "X-Expected-Updated-At": proposal.item.updatedAt } } }));
          return proposal.item.id;
        }
        case "apply_rescue": {
          const option = rescue?.options.find(item => item.strategy === strategy);
          if (!rescue || !option?.feasible || !proposal.rescueRequest) throw new Error("请先选择可执行的救援策略");
          const out = unwrap(await apiClient.POST("/api/v1/schedule/rescue/apply", { body: { ...proposal.rescueRequest, baselineVersion: rescue.baselineVersion, expectedOptionHash: option.optionHash, strategy: option.strategy }, params: { header: { "Idempotency-Key": proposal.id } } }));
          const appliedItem = out.appliedItems?.find(item => item.userId === identity.ownerId && item.status !== "cancelled");
          if (appliedItem) setAppliedFocus({ startAt: appliedItem.startAt, endAt: appliedItem.endAt, itemId: appliedItem.id });
          return out.snapshotId;
        }
        case "confirm_meeting": {
          if (!proposal.workspaceId || !proposal.meeting) throw new Error("缺少团队会议方案");
          const out = unwrap(await apiClient.POST("/api/v1/workspaces/{id}/meetings/confirm", { params: { path: { id: proposal.workspaceId }, header: { "Idempotency-Key": proposal.id } }, body: proposal.meeting }));
          return out.proposal.id;
        }
      }
    }, async resourceId => { assertActive(); await markProposal(sessionId, messageId, proposal.id, { status: "applied", appliedResourceId: resourceId }); assertActive(); });
    assertActive(); setStatus("applied");
    } finally { operation.current = false; }
  }, onSuccess: (_, batch) => { if (!batch) refreshCaches(); }, onError: (cause, batch) => {
    try {
      assertActive();
      if (cause instanceof ApiError && !saved && (cause.code === "CONFLICT_SCHEDULE_OVERLAP" || cause.code === "STALE_BASELINE_VERSION")) {
        setReviewRequired(true);
        setChecked(false);
        setError(row ? "日历已有变化，本次没有新建日程。请重新核对时段。" : "日历已有变化，本次未执行。请刷新方案。");
      } else setError(actionError(cause));
      if (!batch) refreshCaches();
    } catch { /* Ignore late work. */ }
  } });
  const dismiss = useMutation({ retry: false, mutationFn: async () => {
    assertActive(); if (operation.current || group?.isRunning() || status !== "pending" || identity.ownerId && getReceipt(identity.ownerId, proposal.id)) return;
    operation.current = true;
    try { await markProposal(sessionId, messageId, proposal.id, { status: "dismissed" }); assertActive(); setStatus("dismissed"); }
    finally { operation.current = false; }
  }, onError: cause => { try { assertActive(); setError(errorMessage(cause)); } catch { /* Ignore late work. */ } } });
  const undo = useMutation({ retry: false, networkMode: "always", mutationFn: async () => {
    assertActive(); if (operation.current || group?.isRunning()) return;
    const resourceId = receipt?.resourceId ?? proposal.appliedResourceId;
    if (!identity.ownerId || !resourceId || !applied || reverting) return;
    operation.current = true; setError("");
    try {
      let expected = receipt?.resourceVersion, alreadyCancelled = false;
      // Only a retained creation version authorizes undo; the range read can confirm cancellation.
      if (!revertedUnsynced && proposal.kind === "create_schedule") {
        const draft = appliedFocus ?? createSnapshot;
        if (!draft) throw new Error("缺少原日程时间，请先到日历核对撤销对象");
        const list = unwrap(await apiClient.GET("/api/v1/schedule/items", { params: { query: { from: draft.startAt, to: draft.endAt, includeCancelled: true } } }));
        assertActive(); const current = list.items.find(item => item.id === resourceId && item.userId === identity.ownerId);
        if (current) {
          alreadyCancelled = current.status === "cancelled";
          if (!alreadyCancelled && !expected) throw new Error("缺少本次执行的原始日程版本，请到日历核对后处理");
          if (!alreadyCancelled && expected && expected !== current.updatedAt) throw new Error("此日程在执行后已修改，请到日历核对后处理");
          expected = current.updatedAt;
        }
        if (!expected) throw new Error("未在原时间找到日程，可能已移动；请到日历核对后处理");
      }
      await revertWithReceipt(identity.ownerId, proposal.id, resourceId, async () => {
        assertActive();
        if (proposal.kind === "create_schedule") {
          if (alreadyCancelled) { setNotice("日程已被删除，已同步撤销状态。"); return; }
          try { assertSuccess(await apiClient.DELETE("/api/v1/schedule/items/{id}", { params: { path: { id: resourceId }, header: { "X-Expected-Updated-At": expected! } } })); }
          catch (cause) { if (!(cause instanceof ApiError && cause.status === 404)) throw cause; assertActive(); setNotice("日程已被删除，已同步撤销状态。"); }
        } else if (proposal.kind === "apply_rescue") unwrap(await apiClient.POST("/api/v1/schedule/rescue/undo", { body: { snapshotId: resourceId } }));
        else throw new Error("此类提案不支持原位撤销");
      }, async () => { assertActive(); await markProposal(sessionId, messageId, proposal.id, { status: "reverted" }); assertActive(); });
      assertActive(); setStatus("reverted"); setUndoConfirm(false);
    } finally { operation.current = false; }
  }, onSuccess: () => refreshCaches(), onError: cause => { try { assertActive(); setError(actionError(cause)); refreshCaches(); } catch { /* Ignore late work. */ } } });
  const reconcile = useMutation({ retry: false, networkMode: "always", mutationFn: async () => {
    assertActive(); if (operation.current || group?.isRunning() || !identity.ownerId || !reverting) return;
    const resourceId = receipt?.resourceId ?? proposal.appliedResourceId;
    if (!resourceId) return;
    operation.current = true; setError("");
    try {
      await reconcileRevertWithReceipt(identity.ownerId, proposal.id, async () => {
        assertActive();
        const draft = appliedFocus ?? createSnapshot;
        if (proposal.kind === "create_schedule" && draft) {
          const list = unwrap(await apiClient.GET("/api/v1/schedule/items", { params: { query: { from: draft.startAt, to: draft.endAt, includeCancelled: true } } }));
          assertActive();
          return list.items.some(item => item.id === resourceId && item.userId === identity.ownerId && item.status === "cancelled");
        }
        if (proposal.kind === "apply_rescue") {
          const history = unwrap(await apiClient.GET("/api/v1/schedule/rescue/history", { params: { query: { limit: 50 } } }));
          assertActive();
          return history.snapshots.some(snapshot => snapshot.id === resourceId && snapshot.status === "reverted");
        }
        return false;
      }, async () => { assertActive(); await markProposal(sessionId, messageId, proposal.id, { status: "reverted" }); assertActive(); });
      assertActive(); setStatus("reverted"); setNotice("已核对真实记录并同步撤销状态。");
    } finally { operation.current = false; }
  }, onSuccess: () => refreshCaches(), onError: cause => { try { assertActive(); setError(actionError(cause)); } catch { /* Ignore late work. */ } } });
  function refreshCaches() {
    try { assertActive(); } catch { return; }
    useAssistantBridgeStore.getState().clearGhostPreview(proposal.id);
    void invalidate(); void cache.invalidateQueries({ queryKey: queryKeys.goals.all(identity.ownerId!, identity.epoch) }); void cache.invalidateQueries({ queryKey: queryKeys.microtasks.all(identity.ownerId!, identity.epoch) });
    void cache.invalidateQueries({ queryKey: ["workspace"] }); void cache.invalidateQueries({ queryKey: [...identity.root, "messages", sessionId] });
  }
  const busy = apply.isPending || undo.isPending || reconcile.isPending || dismiss.isPending || refresh.isPending || !!group?.busy;
  const hard = (row ? row.draft.conflicts : proposal.conflicts).some(conflict => conflict.isHardConflict);
  const needsOverlap = proposal.kind === "update_schedule" && proposal.conflicts.length > 0;
  const unavailable = hard || (row ? row.changed || row.draft.suggestedAction === "trigger_rescue" || row.draft.suggestedAction === "confirm_overlap" && !row.draft.allowOverlap : needsOverlap && !checked);
  function isBatchEligible(ignoreOwnBusy = false) {
    if (!identity.ownerId || !mounted.current || status !== "pending" || proposal.status !== "pending" || applied || dismissed || reverted || (!ignoreOwnBusy && (operation.current || apply.isPending)) || refresh.isPending || dismiss.isPending || undo.isPending || reconcile.isPending) return false;
    if (reviewRequired || !Number.isFinite(freshAt) || Date.now() - freshAt > 5 * 60_000 || proposal.conflicts.length || getReceipt(identity.ownerId, proposal.id)) return false;
    if (proposal.kind === "create_schedule") return !!row && !row.changed && !row.draft.conflicts.length && row.draft.suggestedAction === "create_direct";
    return proposal.kind === "update_schedule" && !!proposal.item && !!proposal.update;
  }
  const batchCard = useRef<BatchCard>(null!);
  batchCard.current = { eligible: () => isBatchEligible(), pending: () => status === "pending" && !applied && !dismissed && !reverted, busy: () => operation.current || apply.isPending || undo.isPending || reconcile.isPending || dismiss.isPending || refresh.isPending, execute: () => apply.mutateAsync(true), skipped: () => setError("此项已过期、已变化或需要单独核对，已跳过批量确认") };
  useEffect(() => group?.register(proposal.id, { eligible: () => batchCard.current.eligible(), pending: () => batchCard.current.pending(), busy: () => batchCard.current.busy(), execute: () => batchCard.current.execute(), skipped: () => batchCard.current.skipped() }), [group?.register, proposal.id]);
  useEffect(() => { group?.changed(); });
  const when = (start: string, end: string) => `${localDate(start, timezone)} ${localTime(start, timezone)}–${localTime(end, timezone)}`;
  const Icon = kindIcons[proposal.kind];
  const preview = !reviewRequired && !applied && !reverted && !dismissed && !saved && !uncertain ? buildGhostPreview(proposal, row?.draft, rescue?.options.find(option => option.strategy === strategy)) : null;
  useEffect(() => {
    const bridge = useAssistantBridgeStore.getState();
    if (preview && bridge.ghostPreview?.proposalId === proposal.id) bridge.setGhostPreview(preview);
  }, [row?.draft, strategy, rescue, proposal.id]);
  useEffect(() => {
    if (reviewRequired || applied || reverted || dismissed || saved || uncertain) { useAssistantBridgeStore.getState().clearGhostPreview(proposal.id); setPreviewPinned(false); }
  }, [reviewRequired, applied, reverted, dismissed, saved, uncertain, proposal.id]);
  useEffect(() => () => { useAssistantBridgeStore.getState().clearGhostPreview(proposal.id); }, [proposal.id]);
  function showPreview(pin = false) {
    if (!preview) return;
    useAssistantBridgeStore.getState().setGhostPreview(preview);
    if (pin) {
      setPreviewPinned(true);
      const target = preview.items.find(item => item.variant === "move_to" || item.variant === "create") ?? preview.items[0];
      navigate(`/calendar?day=${localDate(target.startAt, timezone)}&view=day`);
    }
  }
  function quickShift(offset: number | "tomorrow") {
    if (!row || busy || applied || saved || uncertain || dismissed || reverted || operation.current) return;
    try {
      const changedRow = { ...row, changed: true, draft: { ...row.draft, ...shiftDraftTime(row.draft, offset, timezone), allowOverlap: false } };
      setRow(changedRow); setChecked(false); refresh.mutate(changedRow);
    } catch (cause) { setError(errorMessage(cause)); }
  }
  async function viewApplied() {
    let startAt = createSnapshot?.startAt ?? proposal.update?.startAt ?? proposal.item?.startAt ?? proposal.meeting?.startAt;
    if (proposal.kind === "apply_rescue") startAt = undefined;
    if (appliedFocus) startAt = appliedFocus.startAt;
    const day = startAt ? localDate(startAt, timezone) : proposal.rescueRequest?.day;
    if (!day) return;
    let highlightItemId = appliedFocus?.itemId ?? (proposal.kind === "create_schedule" || proposal.kind === "update_schedule" ? receipt?.resourceId ?? proposal.appliedResourceId ?? proposal.item?.id : undefined);
    if (proposal.kind === "confirm_meeting") {
      try {
        assertActive();
        const out = unwrap(await apiClient.GET("/api/v1/schedule/items", { params: { query: dayRange(day, timezone) } }));
        assertActive();
        const resourceId = receipt?.resourceId ?? proposal.appliedResourceId;
        highlightItemId = out.items.find(item => item.userId === identity.ownerId && item.meetingProposalId === resourceId && item.status !== "cancelled")?.id;
      } catch { try { assertActive(); setNotice("日程暂时未同步，已定位到会议日期，可稍后刷新查看。"); } catch { return; } }
    }
    useAssistantBridgeStore.getState().requestCalendarFocus({ day, ...(highlightItemId ? { highlightItemId } : {}) });
    navigate("/calendar");
  }
  return <article className="assistant-proposal" data-kind={proposal.kind} aria-label={kindLabels[proposal.kind]}
    onMouseEnter={() => showPreview()} onMouseLeave={() => { if (!previewPinned) useAssistantBridgeStore.getState().clearGhostPreview(proposal.id); }}>
    <header><strong><Icon size={16} aria-hidden="true" />{kindLabels[proposal.kind]}</strong><span>{reverted ? "已撤销" : revertedUnsynced ? "已撤销 · 待同步状态" : reverting ? "撤销结果待核对" : applied ? "已执行" : dismissed ? "已忽略" : saved ? "已保存 · 待同步状态" : "待你确认"}</span></header>
    <p className="assistant-proposal-summary">{proposal.summary}</p>
    {row && !applied && !reverted && !dismissed && !saved && !uncertain && <div className="assistant-quick-shifts" aria-label="快捷调整时间"><Button variant="outline" size="sm" disabled={busy} onClick={() => quickShift(30)}>推后 30 分钟</Button><Button variant="outline" size="sm" disabled={busy} onClick={() => quickShift(60)}>推后 1 小时</Button><Button variant="outline" size="sm" disabled={busy} onClick={() => quickShift("tomorrow")}>挪到明天此时</Button></div>}
    {row && <div className="assistant-create-summary"><strong>{row.draft.title}</strong><p>{when(row.draft.startAt, row.draft.endAt)}</p>{row.draft.energyAdvice && <div className="assistant-energy-advice"><span className="assistant-energy-badge" data-tier={row.draft.energyAdvice.tier}>精力 {row.draft.energyAdvice.predictedScore} · {energyLabels[row.draft.energyAdvice.tier]}</span><p className="assistant-muted">{freshnessLabels[row.draft.energyAdvice.dataFreshness]} · {row.draft.energyAdvice.summary}</p></div>}{row.draft.conflicts.length > 0 && <p className="assistant-error">时间重叠：{row.draft.conflicts.map(conflict => `${conflict.title}${conflict.isHardConflict ? "（硬冲突）" : ""}`).join("、")}，请展开核对。</p>}<details><summary>微调日程</summary><CaptureDraftCard row={{ ...row, status: applied || reverted || saved ? "saved" : uncertain ? "uncertain" : undefined }} index={0} timezone={timezone} busy={busy || dismissed || reverted} onChange={setRow} onRescue={() => onAskRefresh(`请为这个任务计算救援方案：${JSON.stringify(row.draft.rescuePrefill ?? createBody(row.draft))}`)} onError={cause => setError(errorMessage(cause))} /></details></div>}
    {proposal.item && <div className="assistant-proposal-summary"><strong>{proposal.update?.title ?? proposal.item.title}</strong>{proposal.update ? <TimeMigration before={when(proposal.item.startAt, proposal.item.endAt)} after={when(proposal.update.startAt ?? proposal.item.startAt, proposal.update.endAt ?? proposal.item.endAt)} /> : <p>{when(proposal.item.startAt, proposal.item.endAt)}</p>}</div>}
    {needsOverlap && <div className="assistant-error">{proposal.conflicts.map(conflict => <p key={conflict.itemId}>{conflict.title} · {conflict.isHardConflict ? "硬冲突" : "时间重叠"}</p>)}{!hard && <label><input type="checkbox" checked={checked} disabled={busy || applied || saved || dismissed} onChange={event => setChecked(event.target.checked)} />我已核对，允许此次时间重叠</label>}</div>}
    {rescue && <div className="assistant-strategies">{rescue.options.map(option => <div key={option.strategy}><label><input type="radio" name={`strategy-${proposal.id}`} checked={strategy === option.strategy} disabled={busy || applied || saved || dismissed || !option.feasible} onChange={() => setStrategy(option.strategy)} /><span><strong>{strategyLabels[option.strategy]}</strong> · {option.feasible ? `移动 ${option.movedCount} 项 · 恢复 ${option.recoveryMinutes} 分钟` : "当前不可执行"}<br />{option.summary}</span></label><details><summary>查看日程变化</summary>{option.diffItems.map((diff, index) => <div className="assistant-rescue-diff" key={index}><strong>{diff.title}</strong><TimeMigration before={diff.beforeStartAt && diff.beforeEndAt ? when(diff.beforeStartAt, diff.beforeEndAt) : undefined} after={when(diff.afterStartAt, diff.afterEndAt)} reason={diff.reasonLabel} /></div>)}</details></div>)}</div>}
    {proposal.meeting && <div className="assistant-proposal-summary"><strong>{proposal.meeting.title}</strong><p>{when(proposal.meeting.startAt, proposal.meeting.endAt)} · {proposal.meeting.participantIds.length} 位必需参会人</p><p className="assistant-workspace-name">{workspaceName}</p></div>}
    {saved && <p role="status" className="assistant-muted">业务已保存，重试只同步执行状态。</p>}
    {uncertain && <p role="alert" className="assistant-error">保存结果尚未确认，请查看日历核对，避免重复操作。</p>}
    {error && <p role="alert" className="assistant-error">{error}</p>}
    {notice && <p role="status" className="assistant-muted">{notice}</p>}
    {applied && !reverting && !revertedUnsynced && proposal.kind !== "cancel_schedule" && <Button variant="outline" size="sm" onClick={() => void viewApplied()}>在日历中查看</Button>}
    {reverting && <div><p role="alert" className="assistant-error">撤销结果尚未确认，请先核对日历与救援历史，不会自动重复撤销。</p><div className="assistant-actions"><Button variant="outline" size="sm" pending={reconcile.isPending} disabled={busy} onClick={() => reconcile.mutate()}>核对撤销结果</Button><Button variant="ghost" size="sm" onClick={() => navigate("/calendar")}>到日历核对</Button></div></div>}
    {applied && !reverting && (receipt?.resourceId || proposal.appliedResourceId) && ["create_schedule", "apply_rescue"].includes(proposal.kind) && <div className="assistant-undo">
      {revertedUnsynced ? <><p className="assistant-muted">业务已撤销，重试只同步撤销状态。</p><Button variant="outline" size="sm" pending={undo.isPending} disabled={busy} onClick={() => undo.mutate()}>仅重试撤销状态同步</Button></> : undoConfirm ? <><p>{proposal.kind === "create_schedule" ? "撤销会删除本次新建的日程。" : "撤销会按事务快照恢复本次救援前的日程。"}</p><div className="assistant-actions"><Button variant="outline" size="sm" pending={undo.isPending} disabled={busy} onClick={() => undo.mutate()}>确认撤销</Button><Button variant="ghost" size="sm" disabled={busy} onClick={() => setUndoConfirm(false)}>保留执行</Button></div></> : <Button variant="ghost" size="sm" disabled={busy} onClick={() => setUndoConfirm(true)}>撤销本次执行</Button>}
    </div>}
    {!applied && !reverted && !dismissed && <div className="assistant-actions">
      {preview && <Button variant="ghost" size="sm" aria-pressed={previewPinned && ghost?.proposalId === proposal.id} onClick={() => {
        if (previewPinned && ghost?.proposalId === proposal.id) { setPreviewPinned(false); useAssistantBridgeStore.getState().clearGhostPreview(proposal.id); }
        else showPreview(true);
      }}>{previewPinned && ghost?.proposalId === proposal.id ? "关闭日历预览" : "在日历预览"}</Button>}
      <Button variant="secondary" pending={apply.isPending} disabled={busy || uncertain || (!saved && (unavailable || stale || proposal.kind === "apply_rescue" && !strategy))} onClick={() => apply.mutate(false)}>{saved ? "同步执行状态" : "确认执行"}</Button>
      {!saved && !uncertain && <><Button variant={reviewRequired || row?.changed ? "secondary" : "outline"} pending={refresh.isPending} disabled={busy} onClick={() => refresh.mutate()}>{reviewRequired && row ? "重新核对时段" : row?.changed ? "核对冲突并更新" : row ? "更新草稿" : "刷新方案"}</Button><Button variant="ghost" disabled={busy} onClick={() => dismiss.mutate()}>忽略</Button></>}
      {stale && !reviewRequired && !saved && <p className="assistant-muted">建议已过期，刷新后再确认。</p>}
    </div>}
  </article>;
}

