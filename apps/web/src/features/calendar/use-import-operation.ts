import { useRef } from "react";
import type { ImportPreviewRow } from "./schedule-import-parser";
import { secureOperationId } from "./secure-operation-id";

// Row objects belong to a single parsed preview. A new preview or session
// must never inherit the old request, even if row numbers match.
export function useImportOperation() {
  type Operation = { body: NonNullable<ImportPreviewRow["payload"]>; params: { header: { "Idempotency-Key": string } } };
  const operations = useRef(new WeakMap<ImportPreviewRow, Operation>());
  return (row: ImportPreviewRow, retry: boolean) => {
    const previous = operations.current.get(row);
    if (previous) return previous;
    if (retry || !row.payload) throw new Error("无法恢复原请求，请先核对日历。");
    const operation = {
      body: structuredClone(row.payload),
      params: { header: { "Idempotency-Key": secureOperationId() } },
    };
    operations.current.set(row, operation);
    return operation;
  };
}
