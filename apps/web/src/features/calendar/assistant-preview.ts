import type { ApiComponents } from "@/api/client";
import type { GhostItem, GhostPreview } from "@/stores/assistant-bridge-store";

/** Copies server proposal intervals for display; never infers conflicts or new scheduling. */
export function buildGhostPreview(proposal: ApiComponents["AssistantActionProposal"], draft = proposal.createDraft, rescue?: ApiComponents["RescueOptionPlan"]): GhostPreview | null {
  if (proposal.status !== "pending") return null;
  const items: GhostItem[] = [];
  const add = (key: string, title: string, startAt: string, endAt: string, variant: GhostItem["variant"]) => {
    if (Number.isFinite(Date.parse(startAt)) && Date.parse(endAt) > Date.parse(startAt)) items.push({ key, title, startAt, endAt, variant });
  };
  if (proposal.kind === "create_schedule" && draft) add("create", draft.title, draft.startAt, draft.endAt, "create");
  if (proposal.kind === "confirm_meeting" && proposal.meeting) add("meeting", proposal.meeting.title, proposal.meeting.startAt, proposal.meeting.endAt, "create");
  if (proposal.item && proposal.kind === "cancel_schedule") add("cancel", proposal.item.title, proposal.item.startAt, proposal.item.endAt, "cancel");
  if (proposal.item && proposal.update && proposal.kind === "update_schedule") {
    add("before", proposal.item.title, proposal.item.startAt, proposal.item.endAt, "move_from");
    add("after", proposal.update.title ?? proposal.item.title, proposal.update.startAt ?? proposal.item.startAt, proposal.update.endAt ?? proposal.item.endAt, "move_to");
  }
  if (proposal.kind === "apply_rescue" && rescue?.feasible) rescue.diffItems.forEach((diff, index) => {
    if (diff.beforeStartAt && diff.beforeEndAt) add(`${index}-before`, diff.title, diff.beforeStartAt, diff.beforeEndAt, "move_from");
    add(`${index}-after`, diff.title, diff.afterStartAt, diff.afterEndAt, "move_to");
  });
  return items.length ? { proposalId: proposal.id, kind: proposal.kind, items } : null;
}
