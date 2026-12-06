import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { applyWithReceipt, getReceipt, revertWithReceipt, reconcileRevertWithReceipt } from "./receipts";
import { ApiError } from "@/api/errors";

beforeEach(() => sessionStorage.clear());
afterEach(() => vi.restoreAllMocks());

it("does not crash or write when receipt storage is blocked", async () => {
  vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => { throw new DOMException("blocked", "SecurityError"); });
  expect(() => getReceipt("a", "p")).not.toThrow();
  const write = vi.fn();
  await expect(applyWithReceipt("a", "p", write, vi.fn())).rejects.toThrow();
  expect(write).not.toHaveBeenCalled();
});

it("fails before business writes if the initial receipt cannot be saved", async () => {
  vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => { throw new DOMException("quota", "QuotaExceededError"); });
  const write = vi.fn();
  await expect(applyWithReceipt("a", "p", write, vi.fn())).rejects.toThrow();
  expect(write).not.toHaveBeenCalled();
});

it("keeps the successful write receipt when proposal marking fails and retries marking only", async () => {
  const write = vi.fn(async () => "resource-1"), mark = vi.fn().mockRejectedValueOnce(new Error("mark offline")).mockResolvedValue(undefined);
  await expect(applyWithReceipt("owner-a", "proposal-a", write, mark)).rejects.toThrow("mark offline");
  expect(getReceipt("owner-a", "proposal-a")).toEqual({ state: "saved", resourceId: "resource-1" });
  await applyWithReceipt("owner-a", "proposal-a", write, mark);
  expect(write).toHaveBeenCalledTimes(1);
  expect(mark).toHaveBeenLastCalledWith("resource-1");
  expect(getReceipt("owner-a", "proposal-a")?.state).toBe("marked");
});

it("records an uncertain write before sending and prevents a repeated mutation", async () => {
  const write = vi.fn(async () => { expect(getReceipt("a", "p")?.state).toBe("uncertain"); throw new TypeError("lost response"); });
  await expect(applyWithReceipt("a", "p", write, vi.fn())).rejects.toThrow();
  await expect(applyWithReceipt("a", "p", write, vi.fn())).rejects.toThrow(/日历/);
  expect(write).toHaveBeenCalledTimes(1);
});

it("scopes receipts to the owner and deduplicates simultaneous clicks", async () => {
  let resolve!: (id: string) => void;
  const write = vi.fn(() => new Promise<string>(done => { resolve = done; })), mark = vi.fn(async () => {});
  const first = applyWithReceipt("a", "p", write, mark);
  const second = applyWithReceipt("a", "p", write, mark);
  resolve("saved"); await Promise.all([first, second]);
  expect(write).toHaveBeenCalledTimes(1);
  expect(getReceipt("b", "p")).toBeUndefined();
});

it("persists undo success and retries only status synchronization across module reloads", async () => {
  const undo = vi.fn(async () => {}), mark = vi.fn().mockRejectedValueOnce(new Error("mark offline")).mockResolvedValue(undefined);
  await expect(revertWithReceipt("a", "p", "resource", undo, mark)).rejects.toThrow("mark offline");
  expect(getReceipt("a", "p")).toMatchObject({ state: "reverted_unsynced", resourceId: "resource" });
  vi.resetModules();
  const reloaded = await import("./receipts");
  await reloaded.revertWithReceipt("a", "p", "resource", undo, mark);
  expect(undo).toHaveBeenCalledTimes(1);
  expect(reloaded.getReceipt("a", "p")?.state).toBe("reverted");
  await reloaded.applyWithReceipt("a", "p", vi.fn(() => { throw new Error("must not recreate"); }), vi.fn());
});

it("does not repeat an undo whose business result is unknown", async () => {
  const undo = vi.fn(async () => { throw new TypeError("lost response"); });
  await expect(revertWithReceipt("a", "p", "resource", undo, vi.fn())).rejects.toThrow();
  await expect(revertWithReceipt("a", "p", "resource", undo, vi.fn())).rejects.toThrow(/核对/);
  expect(undo).toHaveBeenCalledTimes(1);
  expect(getReceipt("a", "p")?.state).toBe("revert_uncertain");
});

it("keeps created versions for undo and does not repeat concurrent undo clicks", async () => {
  await applyWithReceipt("a", "p", async () => ({ resourceId: "resource", resourceVersion: "version" }), async () => {});
  let release!: () => void;
  const undo = vi.fn(() => new Promise<void>(done => { release = done; }));
  const first = revertWithReceipt("a", "p", "resource", undo, async () => {});
  const second = revertWithReceipt("a", "p", "resource", undo, async () => {});
  release(); await Promise.all([first, second]);
  expect(undo).toHaveBeenCalledTimes(1);
  expect(getReceipt("a", "p")).toMatchObject({ state: "reverted", resourceVersion: "version" });
});

it("allows correcting a known rejected undo while preserving the original applied receipt", async () => {
  await applyWithReceipt("a", "p", async () => "resource", async () => {});
  const undo = vi.fn().mockRejectedValueOnce(new ApiError({ type: "about:blank", title: "Conflict", code: "CONFLICT", detail: "changed", status: 409 })).mockResolvedValue(undefined);
  await expect(revertWithReceipt("a", "p", "resource", undo, async () => {})).rejects.toThrow("changed");
  expect(getReceipt("a", "p")?.state).toBe("marked");
  await revertWithReceipt("a", "p", "resource", undo, async () => {});
  expect(getReceipt("a", "p")?.state).toBe("reverted");
});

it("reconciles an uncertain undo only from positive read-only proof and never repeats business undo", async () => {
  sessionStorage.setItem("shixu.assistant.receipt:a:p", JSON.stringify({ state: "revert_uncertain", resourceId: "snapshot" }));
  const mark = vi.fn(async () => {});
  await expect(reconcileRevertWithReceipt("a", "p", async () => false, mark)).rejects.toThrow(/未能确认/);
  expect(mark).not.toHaveBeenCalled();
  await reconcileRevertWithReceipt("a", "p", async () => true, mark);
  expect(mark).toHaveBeenCalledTimes(1);
  expect(getReceipt("a", "p")?.state).toBe("reverted");
});
