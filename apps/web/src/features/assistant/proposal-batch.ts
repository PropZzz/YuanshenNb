import { createContext } from "react";

export type BatchCard = { eligible: () => boolean; pending: () => boolean; busy: () => boolean; execute: () => Promise<void>; skipped: () => void };
export const ProposalBatchContext = createContext<{
  busy: boolean;
  isRunning: () => boolean;
  register: (id: string, card: BatchCard) => () => void;
  changed: () => void;
} | null>(null);
