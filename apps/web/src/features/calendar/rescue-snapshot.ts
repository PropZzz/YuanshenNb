import type { ApiComponents } from "@/api/client";
import { localDate, localTime } from "@/lib/datetime";

type Snapshot = ApiComponents["RescueSnapshotRecord"];
type Item = Snapshot["afterItems"][number];

// The server stores the complete window, including untouched appointments.
export function snapshotChanges(snapshot: Snapshot) {
  const before = new Map(snapshot.beforeItems?.map(item => [item.id, item]));
  return snapshot.afterItems.flatMap(item => {
    const old = before.get(item.id);
    if (old && old.title === item.title && Date.parse(old.startAt) === Date.parse(item.startAt) &&
        Date.parse(old.endAt) === Date.parse(item.endAt)) return [];
    return [{ item, old }];
  });
}

export function snapshotRange(item: Item, timezone: string) {
  const start = localDate(item.startAt, timezone);
  const end = localDate(item.endAt, timezone);
  return `${start} ${localTime(item.startAt, timezone)}–${start === end ? "" : end + " "}${localTime(item.endAt, timezone)}`;
}
