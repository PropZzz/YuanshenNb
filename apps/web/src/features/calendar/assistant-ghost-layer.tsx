import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { localTime } from "@/lib/datetime";
import { projectDayInterval } from "./calendar-layout";
import "./assistant-ghost.css";

const labels = { create: "拟新增", move_from: "原时段", move_to: "拟调整", cancel: "拟取消" };
export function AssistantGhostLayer({ day, timezone, startHour, endHour, hourHeight }: { day: string; timezone: string; startHour: number; endHour: number; hourHeight: number }) {
  const preview = useAssistantBridgeStore(state => state.ghostPreview);
  return <>{preview?.items.map(item => {
    const position = projectDayInterval(item, day, timezone);
    if (!position) return null;
    const from = Math.max(startHour * 60, position.startMinute), to = Math.min(endHour * 60, position.endMinute);
    if (to <= from) return null;
    return <div key={item.key} className="assistant-calendar-ghost" data-kind={preview.kind} data-variant={item.variant} aria-label={`${labels[item.variant]} · ${item.title} · ${localTime(item.startAt, timezone)}–${localTime(item.endAt, timezone)}`}
      style={{ pointerEvents: "none", top: (from / 60 - startHour) * hourHeight, height: (to - from) / 60 * hourHeight }}>
      <span>{labels[item.variant]}</span><strong>{item.title}</strong><time>{localTime(item.startAt, timezone)}–{localTime(item.endAt, timezone)}</time>
    </div>;
  })}</>;
}
