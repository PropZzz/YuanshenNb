import { ApiError } from "@/api/errors";

export type ActionReceipt = { state: "uncertain" | "saved" | "marked" | "reverting" | "revert_uncertain" | "reverted_unsynced" | "reverted"; resourceId?: string; resourceVersion?: string };
const flights = new Map<string, Promise<void>>();
function key(owner: string, proposal: string) { return `shixu.assistant.receipt:${owner}:${proposal}`; }
export function getReceipt(owner: string, proposal: string): ActionReceipt | undefined {
  try {
    const raw = sessionStorage.getItem(key(owner, proposal));
    if (!raw) return undefined;
    const value = JSON.parse(raw) as ActionReceipt;
    if (["uncertain", "saved", "marked", "reverting", "revert_uncertain", "reverted_unsynced", "reverted"].includes(value.state)) return value;
  } catch { /* Preserve an ambiguous receipt instead of enabling another write. */ }
  return { state: "uncertain" };
}

function saveReceipt(storageKey: string, receipt: ActionReceipt) {
  try { sessionStorage.setItem(storageKey, JSON.stringify(receipt)); }
  catch { throw new Error("无法保存确认回执，请允许此网站使用会话存储后重试；已发送的操作请先核对日历"); }
}

// Store only IDs and outcomes. Never store message contents, media, or API keys.
export function applyWithReceipt(owner: string, proposal: string, write: () => Promise<string | { resourceId: string; resourceVersion?: string }>, mark: (id: string) => Promise<void>): Promise<void> {
  const storageKey = key(owner, proposal), existing = flights.get(storageKey);
  if (existing) return existing;
  const run = async () => {
    let receipt = getReceipt(owner, proposal);
    if (receipt?.state === "marked" || receipt?.state === "reverted") return;
    if (receipt && ["reverting", "revert_uncertain", "reverted_unsynced"].includes(receipt.state)) throw new Error("此提案已进入撤销流程，请先核对撤销结果");
    if (receipt?.state === "uncertain") throw new Error("保存结果尚未确认，请先查看日历核对；为避免重复写入，此提案已暂停执行");
    if (!receipt) {
      // Persist before sending so reloads cannot turn an unknown outcome into a retry.
      saveReceipt(storageKey, { state: "uncertain" });
      let outcome: string | { resourceId: string; resourceVersion?: string };
      try { outcome = await write(); }
      catch (error) {
        if (error instanceof ApiError && error.status >= 400 && error.status < 500 && error.status !== 408) sessionStorage.removeItem(storageKey);
        throw error;
      }
      receipt = { state: "saved", ...(typeof outcome === "string" ? { resourceId: outcome } : outcome) };
      saveReceipt(storageKey, receipt);
    }
    await mark(receipt.resourceId ?? "");
    saveReceipt(storageKey, { ...receipt, state: "marked" });
  };
  const result = run().finally(() => flights.delete(storageKey));
  flights.set(storageKey, result);
  return result;
}

// Undo shares the apply lock. A lost response must never enable a second delete or snapshot rollback.
export function revertWithReceipt(owner: string, proposal: string, resourceId: string, undo: () => Promise<void>, mark: () => Promise<void>): Promise<void> {
  const storageKey = key(owner, proposal), existing = flights.get(storageKey);
  if (existing) return existing;
  const run = async () => {
    let receipt = getReceipt(owner, proposal);
    if (receipt?.state === "reverted") return;
    if (receipt && ["uncertain", "saved", "reverting", "revert_uncertain"].includes(receipt.state)) throw new Error("撤销结果尚未确认，请先查看日历与救援历史核对；不会自动重复撤销");
    if (receipt?.state !== "reverted_unsynced") {
      const previous = receipt;
      receipt = { ...receipt, state: "reverting", resourceId };
      saveReceipt(storageKey, receipt);
      try { await undo(); }
      catch (error) {
        if (error instanceof ApiError && error.status >= 400 && error.status < 500 && error.status !== 408) saveReceipt(storageKey, previous ?? { state: "marked", resourceId });
        else saveReceipt(storageKey, { ...receipt, state: "revert_uncertain" });
        throw error;
      }
      receipt = { ...receipt, state: "reverted_unsynced" };
      saveReceipt(storageKey, receipt);
    }
    await mark();
    saveReceipt(storageKey, { ...receipt, state: "reverted" });
  };
  const result = run().finally(() => flights.delete(storageKey));
  flights.set(storageKey, result);
  return result;
}

export function reconcileRevertWithReceipt(owner: string, proposal: string, verify: () => Promise<boolean>, mark: () => Promise<void>): Promise<void> {
  const storageKey = key(owner, proposal), existing = flights.get(storageKey);
  if (existing) return existing;
  const run = async () => {
    let receipt = getReceipt(owner, proposal);
    if (receipt?.state === "reverted") return;
    if (!receipt || !["reverting", "revert_uncertain", "reverted_unsynced"].includes(receipt.state)) throw new Error("没有可核对的撤销回执");
    if (receipt.state !== "reverted_unsynced") {
      if (!await verify()) throw new Error("未能确认已撤销，请到日历与救援历史核对；不会重复发送撤销");
      receipt = { ...receipt, state: "reverted_unsynced" };
      saveReceipt(storageKey, receipt);
    }
    await mark();
    saveReceipt(storageKey, { ...receipt, state: "reverted" });
  };
  const result = run().finally(() => flights.delete(storageKey));
  flights.set(storageKey, result);
  return result;
}
