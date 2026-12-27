import { useEffect, useRef } from "react";
import { skipToken, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient, type ApiComponents } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { Button } from "@/components/ui/button";
import { InlineError } from "@/components/ui/states";
import { useToast } from "@/components/ui/toast";
import { localDate, localTime } from "@/lib/datetime";
import { calendarUndoKey as storageKey, useAuthStore } from "@/stores/auth-store";
import { useInvalidateSchedule } from "./queries";

type Item = ApiComponents["ScheduleItemDTO"];
const key = (owner: string) => ["recent-removals", owner] as const;

export const removalWindow = 30 * 60 * 1000;
type Receipt = Pick<Item, "id" | "userId" | "startAt" | "endAt" | "status" | "updatedAt" | "meetingProposalId"> &
  { savedAt: number; title?: string };

function valid(row: Receipt, owner: string, now = Date.now()) {
  return !!owner && row?.userId === owner && typeof row.id === "string" && !!row.id &&
    !row.meetingProposalId && ["planned", "in_progress", "completed"].includes(row.status) &&
    typeof row.startAt === "string" && typeof row.endAt === "string" && Date.parse(row.startAt) < Date.parse(row.endAt) &&
    typeof row.updatedAt === "string" && Number.isFinite(Date.parse(row.updatedAt)) &&
    Number.isSafeInteger(row.savedAt) && row.savedAt >= 0 && row.savedAt <= now && now - row.savedAt < removalWindow;
}

// Exclude titles, notes, meeting details and credentials from tab storage.
function minimal({ id, userId, status, startAt, endAt, updatedAt, savedAt }: Receipt): Receipt {
  return { id, userId, status, startAt, endAt, updatedAt, savedAt };
}

function save(rows: Receipt[]) {
  try {
    if (rows.length) sessionStorage.setItem(storageKey, JSON.stringify(rows.map(minimal)));
    else sessionStorage.removeItem(storageKey);
    return true;
  } catch { return false; }
}

export function readReceipts(owner: string): Receipt[] {
  if (!owner) return [];
  try {
    const rows: unknown = JSON.parse(sessionStorage.getItem(storageKey) ?? "[]");
    const safe = Array.isArray(rows) ? rows.filter(r => valid(r, owner)).slice(0, 5).map(minimal) : [];
    save(safe);
    return safe;
  } catch { save([]); return []; }
}

export function useRemoveSchedule(item: Item | undefined, onClose: () => void) {
  const cache = useQueryClient();
  const invalidate = useInvalidateSchedule();
  const toast = useToast();
  return useMutation({
    mutationFn: async () => {
      const session = useAuthStore.getState();
      if (!item || session.status !== "authenticated" || session.user?.id !== item.userId ||
          item.meetingProposalId || item.status === "cancelled")
        throw new Error("请先核对所属账号和日程状态。团队会议请在团队页管理。");
      // A status update returns the server's precise cancellation version. DELETE only returns 204.
      const { item: row } = unwrap(await apiClient.PATCH("/api/v1/schedule/items/{id}", {
        params: { path: { id: item.id }, header: { "X-Expected-Updated-At": item.updatedAt } },
        body: { status: "cancelled" },
      }));
      if (row.id !== item.id || row.userId !== item.userId || row.meetingProposalId || row.status !== "cancelled" ||
          !Number.isFinite(Date.parse(row.updatedAt)) || row.updatedAt === item.updatedAt ||
          Date.parse(row.updatedAt) < Date.parse(item.updatedAt))
        throw new Error("未能确认删除版本，请核对日历后再操作。");
      return { receipt: { ...minimal({ ...row, status: item.status, savedAt: Date.now() }), title: item.title },
        epoch: session.sessionEpoch };
    },
    onSuccess: async ({ receipt, epoch }) => {
      const session = useAuthStore.getState();
      if (session.sessionEpoch !== epoch || session.user?.id !== receipt.userId) return;
      const prior = cache.getQueryData<Receipt[]>(key(receipt.userId)) ?? readReceipts(receipt.userId);
      const rows = [receipt, ...prior.filter(r => r.id !== receipt.id && valid(r, receipt.userId))].slice(0, 5);
      cache.setQueryData(key(receipt.userId), rows);
      const stored = save(rows);
      onClose();
      await invalidate();
      toast.push({ title: "已移除日程", description: stored ? "30 分钟内可在日历顶部撤销。" : "浏览器存储不可用，仅本次页面可撤销。" });
    },
  });
}

export async function restoreSchedule(before: Receipt) {
  const session = useAuthStore.getState();
  function checkOwner() {
    if (!valid(before, before.userId)) throw new Error("撤销已过期或记录无效，未更改日程。");
    const current = useAuthStore.getState();
    if (current.status !== "authenticated" || current.user?.id !== before.userId ||
        current.sessionEpoch !== session.sessionEpoch || before.meetingProposalId || before.status === "cancelled")
      throw new Error("账号或日程已变化，请返回当前账号的日历。");
  }
  checkOwner();
  // Read the cancelled row first. Never re-create a copy or overwrite a concurrent edit.
  const rows = unwrap(await apiClient.GET("/api/v1/schedule/items", {
    params: { query: { from: before.startAt, to: new Date(Date.parse(before.startAt) + 60000).toISOString(), includeCancelled: true } },
  }));
  checkOwner();
  const row = rows.items.find(candidate => candidate.id === before.id);
  if (!row || row.userId !== before.userId || row.meetingProposalId || !row.updatedAt)
    throw new Error("未找到属于当前账号的原日程，请重新核对云端记录。");
  if (row.status !== "cancelled") return "日程已恢复，无需重复操作";
  if ((before.title != null && row.title !== before.title) || Date.parse(row.startAt) !== Date.parse(before.startAt) ||
      Date.parse(row.endAt) !== Date.parse(before.endAt) || row.updatedAt !== before.updatedAt)
    throw new Error("日程内容已经变化，未覆盖云端修改。请重新核对云端记录。");
  unwrap(await apiClient.PATCH("/api/v1/schedule/items/{id}", {
    params: { path: { id: before.id }, header: {
      "X-Expected-Updated-At": row.updatedAt, "X-Require-Conflict-Free": true,
    } },
    body: { status: before.status },
  }));
  return "已恢复日程和原完成状态";
}

function RemovalSummary({ row, timezone, position }: { row: Receipt; timezone: string; position: number }) {
  const start = localDate(row.startAt, timezone);
  const end = localDate(row.endAt, timezone);
  const deadline = row.savedAt + removalWindow;
  const state = row.status === "completed" ? "已完成" : row.status === "in_progress" ? "进行中" : "计划中";
  const seconds = String(new Date(row.savedAt).getUTCSeconds()).padStart(2, "0");
  const crossMidnight = localDate(row.savedAt, timezone) !== localDate(deadline, timezone);
  return <div className="removal-summary">
    <strong>{row.title ?? (position === 1 ? "最近删除的日程" : "删除记录 " + position)}</strong>
    <p>{start} · {localTime(row.startAt, timezone)}–{end === start ? "" : end + " "}{localTime(row.endAt, timezone)}</p>
    <p>原状态为{state} · {localTime(row.savedAt, timezone)}:{seconds} 删除</p>
    <span>{crossMidnight ? localDate(deadline, timezone).slice(5) + " " : ""}{localTime(deadline, timezone)} 前可撤销</span>
  </div>;
}

export function RecentRemovals({ timezone }: { timezone: string }) {
  const owner = useAuthStore(state => state.status === "authenticated" ? state.user?.id ?? "" : "");
  return owner ? <AccountRemovals key={owner} owner={owner} timezone={timezone} /> : null;
}

function AccountRemovals({ owner, timezone }: { owner: string; timezone: string }) {
  const cache = useQueryClient();
  const invalidate = useInvalidateSchedule();
  const toast = useToast();
  const { data = [] } = useQuery<Receipt[]>({
    queryKey: key(owner), queryFn: skipToken, gcTime: Infinity, initialData: () => readReceipts(owner),
  });
  const forget = (item?: Receipt) => {
    if (useAuthStore.getState().user?.id !== owner) return false;
    const rows = (cache.getQueryData<Receipt[]>(key(owner)) ?? []).filter(r =>
      valid(r, owner) && !(r.id === item?.id && r.updatedAt === item.updatedAt));
    cache.setQueryData(key(owner), rows);
    return save(rows);
  };
  function dismissReceipt(row: Receipt) {
    const { sessionEpoch, user } = useAuthStore.getState();
    if (user?.id !== owner) return;
    restore.reset();
    const saved = forget(row);
    const deadline = Math.min(row.savedAt + removalWindow, Date.now() + 12_000);
    toast.push({
      title: "已移除撤销记录",
      description: saved ? "日程仍处于删除状态。" : "浏览器存储不可用，刷新后记录可能再次出现。",
      durationMs: 12_000,
      action: { label: "找回记录", onClick: () => {
        const auth = useAuthStore.getState();
        if (auth.status !== "authenticated" || auth.user?.id !== owner || auth.sessionEpoch !== sessionEpoch) return;
        if (Date.now() >= deadline || !valid(row, owner)) {
          toast.push({title: "找回时间已过，未更改日程。"});
          return;
        }
        const current = (cache.getQueryData<Receipt[]>(key(owner)) ?? []).filter(r => valid(r, owner));
        if (current.some(r => r.id === row.id) || current.length >= 5) {
          toast.push({ title: "记录已更新，未替换现有记录。" });
          return;
        }
        const rows = [...current, row].sort((a, b) => b.savedAt - a.savedAt);
        cache.setQueryData(key(owner), rows);
        const stored = save(rows);
        toast.push({ title: "已找回撤销记录", description: stored ? "如需恢复日程，请点击撤销删除。" : "仅本次页面可用，刷新后可能丢失。" });
      } },
    });
  }
  useEffect(() => {
    if (!data.length) return;
    let timer: number;
    const recheck = () => {
      window.clearTimeout(timer);
      const now = Date.now();
      if (data.some(item => !valid(item, owner, now))) {
        forget();
        return;
      }
      const remaining = Math.min(...data.map(r => r.savedAt)) + removalWindow - now;
      timer = window.setTimeout(recheck, Math.min(remaining, 30_000));
    };
    recheck();
    window.addEventListener("pageshow", recheck);
    document.addEventListener("visibilitychange", recheck);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener("pageshow", recheck);
      document.removeEventListener("visibilitychange", recheck);
    };
  }, [data, owner]);
  const lastResult = useRef<string | null>(null);
  const restore = useMutation({
    mutationFn: restoreSchedule, retry: false,
    onMutate: () => {
      if (lastResult.current) toast.dismiss(lastResult.current);
      lastResult.current = null;
    },
    onSuccess: async (title, item) => {
      forget(item);
      await invalidate();
      lastResult.current = toast.push({ title, tone: "success" });
    },
  });
  if (!data.length) return null;
  const row = data[0];
  return <section className="recent-removals" aria-label="最近删除">
    <div role="status">
      <RemovalSummary row={row} timezone={timezone} position={1} />
    </div>
    <div className="removal-controls">
      <Button pending={restore.isPending} onClick={() => restore.mutate(row)}>撤销删除</Button>
      <Button variant="ghost" disabled={restore.isPending} onClick={() => dismissReceipt(row)}>移除此记录</Button>
    </div>
    {data.length > 1 && <details><summary>其他删除记录（{data.length - 1}）</summary>
      {data.slice(1).map((item, index) => <div className="removal-controls" key={item.id}>
        <RemovalSummary row={item} timezone={timezone} position={index + 2} />
        <Button variant="outline" disabled={restore.isPending} onClick={() => restore.mutate(item)}>恢复</Button>
      </div>)}
    </details>}
    <small>此标签页保留最近 5 条，刷新后隐藏标题，退出账号后清空。</small>
    {restore.isError && data.includes(restore.variables) && <div role="group"><InlineError error={restore.error} />
      <p>{restore.error instanceof TypeError
        ? "恢复结果尚未确认。重试会先核对云端，已恢复的日程不会重复提交。"
        : "请核对原时段是否空闲。无需刷新浏览器，重试不会清空其他记录。"}</p>
      <Button variant="outline" onClick={() => restore.mutate(restore.variables)}>重新核对并恢复</Button>
    </div>}
  </section>;
}
