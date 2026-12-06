import { useCallback, useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { queryKeys } from "@/api/query-keys";
import { useInvalidateSchedule } from "@/features/calendar/queries";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { ProposalCard } from "./proposal-card";
import { ProposalBatchContext, type BatchCard } from "./proposal-batch";
import { useAssistantIdentity, type Proposal } from "./queries";

export function ProposalGroup({ proposals, sessionId, messageId, timezone, reviewedAt, onAskRefresh }: {
  proposals: Proposal[]; sessionId: string; messageId: string; timezone: string; reviewedAt: string; onAskRefresh: (text: string) => void;
}) {
  const identity = useAssistantIdentity(), cache = useQueryClient(), invalidate = useInvalidateSchedule();
  const cards = useRef(new Map<string, BatchCard>()), running = useRef(false), alive = useRef(true);
  const [counts, setCounts] = useState({ eligible: 0, pending: 0, busy: false });
  const [progress, setProgress] = useState<{ current: number; total: number }>(), [result, setResult] = useState("");
  useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);
  const changed = useCallback(() => {
    const all = [...cards.current.values()], next = { eligible: all.filter(card => card.eligible()).length, pending: all.filter(card => card.pending()).length, busy: all.some(card => card.busy()) };
    setCounts(previous => previous.eligible === next.eligible && previous.pending === next.pending && previous.busy === next.busy ? previous : next);
  }, []);
  const register = useCallback((id: string, card: BatchCard) => { cards.current.set(id, card); changed(); return () => { cards.current.delete(id); changed(); }; }, [changed]);
  async function confirmBatch() {
    if (running.current || counts.busy) return;
    identity.assertCurrent();
    const candidates = proposals.filter(proposal => cards.current.get(proposal.id)?.eligible());
    if (candidates.length < 2) return;
    running.current = true; setResult(""); setProgress({ current: 0, total: candidates.length });
    let success = 0, failed = 0;
    try {
      for (const [index, proposal] of candidates.entries()) {
        if (!alive.current) break;
        identity.assertCurrent();
        setProgress({ current: index + 1, total: candidates.length });
        const card = cards.current.get(proposal.id);
        if (!card?.eligible()) { card?.skipped(); failed++; continue; }
        try { await card.execute(); success++; } catch { failed++; }
      }
      identity.assertCurrent();
      if (alive.current) setResult(failed ? `已确认 ${success} 项，${failed} 项未完成` : `已确认 ${success} 项`);
    } catch { /* Account switches stop the remaining writes and all late UI work. */ }
    finally {
      running.current = false;
      if (alive.current) {
        try {
          identity.assertCurrent(); setProgress(undefined); changed();
          useAssistantBridgeStore.getState().clearGhostPreview();
          void invalidate();
          void cache.invalidateQueries({ queryKey: queryKeys.goals.all(identity.ownerId!, identity.epoch) });
          void cache.invalidateQueries({ queryKey: queryKeys.microtasks.all(identity.ownerId!, identity.epoch) });
          void cache.invalidateQueries({ queryKey: ["workspace"] });
          void cache.invalidateQueries({ queryKey: [...identity.root, "messages", sessionId] });
        } catch { /* The new account owns its own caches. */ }
      }
    }
  }
  const busy = !!progress;
  return <ProposalBatchContext.Provider value={{ busy, isRunning: () => running.current, register, changed }}>
    {(counts.eligible >= 2 || busy || result) && <div className="assistant-batch-bar">
      {busy ? <p role="status">正在确认 {progress.current} / {progress.total}…</p> : counts.eligible >= 2 && <Button variant="secondary" size="sm" disabled={counts.busy} onClick={() => void confirmBatch()}>一键确认 {counts.eligible} 项无冲突提案</Button>}
      {counts.pending > counts.eligible && <small>已跳过 {counts.pending - counts.eligible} 项需单独核对</small>}
      {result && <p role="status">{result}</p>}
    </div>}
    {proposals.map(proposal => <ProposalCard key={proposal.id} proposal={proposal} sessionId={sessionId} messageId={messageId} timezone={timezone} reviewedAt={reviewedAt} onAskRefresh={onAskRefresh} />)}
  </ProposalBatchContext.Provider>;
}
