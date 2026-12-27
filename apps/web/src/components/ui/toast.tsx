import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, useIsPresent, useReducedMotion } from "motion/react";
import * as m from "motion/react-m";
import { AlertCircle, AlertTriangle, CheckCircle2, Info, X } from "@/components/ui/reference-icons";
import { cn } from "@/lib/utils";

export type ToastTone = "info" | "success" | "warning" | "error";

export interface ToastAction {
  label: string;
  onClick: () => void | Promise<void>;
}

export interface ToastInput {
  title: string;
  description?: string;
  tone?: ToastTone;
  durationMs?: number;
  action?: ToastAction;
}

interface ToastRecord extends ToastInput {
  id: string;
  tone: ToastTone;
}

interface ToastContextValue {
  push: (toast: ToastInput) => string;
  dismiss: (id: string) => void;
}

const ToastContext = createContext<ToastContextValue>({
  push: () => "",
  dismiss: () => {},
});

const toneIcons: Record<ToastTone, typeof Info> = {
  info: Info,
  success: CheckCircle2,
  warning: AlertTriangle,
  error: AlertCircle,
};

const toneStyles: Record<ToastTone, string> = {
  info: "border-outline-variant bg-surface-container-lowest text-on-surface",
  success: "border-energy-peak/30 bg-surface-container-lowest text-on-surface",
  warning: "border-energy-strained/40 bg-surface-container-lowest text-on-surface",
  error: "border-error/40 bg-error-container text-on-error-container",
};

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastRecord[]>([]);
  const [regionOpen, setRegionOpen] = useState(false);
  const toastsCountRef = useRef(0);
  const timers = useRef(new Map<string, number>());

  const dismiss = useCallback((id: string) => {
    const timer = timers.current.get(id);
    if (timer) {
      window.clearTimeout(timer);
      timers.current.delete(id);
    }
    setToasts(current => {
      const next = current.filter(item => item.id !== id);
      toastsCountRef.current = next.length;
      return next;
    });
  }, []);

  const push = useCallback(
    (input: ToastInput) => {
      const id =
        typeof globalThis.crypto?.randomUUID === "function"
          ? globalThis.crypto.randomUUID()
          : `toast-${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
      const tone = input.tone ?? "info";
      setRegionOpen(true);
      setToasts(current => {
        const next = [...current.slice(-3), { ...input, id, tone }];
        toastsCountRef.current = next.length;
        return next;
      });
      const duration = input.durationMs ?? (input.action ? 8000 : 4500);
      if (duration > 0) {
        const timer = window.setTimeout(() => dismiss(id), duration);
        timers.current.set(id, timer);
      }
      return id;
    },
    [dismiss],
  );

  useEffect(() => {
    const currentTimers = timers.current;
    return () => {
      currentTimers.forEach(timer => window.clearTimeout(timer));
      currentTimers.clear();
    };
  }, []);

  return (
    <ToastContext.Provider value={{ push, dismiss }}>
      {children}
      {(regionOpen || toasts.length > 0) && (
        <div
          className="fixed bottom-5 right-5 z-50 flex w-[min(390px,calc(100vw-24px))] flex-col gap-2.5 pointer-events-none"
          aria-live="polite"
          aria-label="操作提示"
        >
          <AnimatePresence
            initial={false}
            onExitComplete={() => {
              if (toastsCountRef.current === 0) setRegionOpen(false);
            }}
          >
            {toasts.map(item => (
              <ToastItem key={item.id} item={item} onDismiss={dismiss} />
            ))}
          </AnimatePresence>
        </div>
      )}
    </ToastContext.Provider>
  );
}

function ToastItem({ item, onDismiss }: { item: ToastRecord; onDismiss: (id: string) => void }) {
  const present = useIsPresent();
  const reduced = useReducedMotion();
  const Icon = toneIcons[item.tone];
  return (
    <m.div
      role={item.tone === "error" ? "alert" : "status"}
      aria-hidden={present ? undefined : true}
      inert={present ? undefined : true}
      initial={reduced ? { opacity: 0 } : { opacity: 0, y: 12, scale: 0.96 }}
      animate={{ opacity: 1, y: 0, scale: 1 }}
      exit={reduced ? { opacity: 0, transition: { duration: 0 } } : { opacity: 0, y: -8, scale: 0.98, transition: { duration: 0.15, ease: "easeOut" } }}
      transition={reduced ? { duration: 0.08 } : { type: "spring", duration: 0.28, bounce: 0 }}
      className={cn(
        present ? "pointer-events-auto" : "pointer-events-none",
        "flex items-start gap-3 rounded-2xl border p-3 tabular-nums shadow-[var(--rc-card-shadow)]",
        item.tone === "info" && "border-transparent",
        item.tone === "success" && "border-energy-peak/25",
        toneStyles[item.tone],
      )}
    >
      <Icon
        size={18}
        className={cn(
          "mt-0.5 shrink-0",
          item.tone === "success" && "text-energy-peak",
          item.tone === "warning" && "text-energy-strained",
          item.tone === "info" && "text-secondary",
        )}
        aria-hidden="true"
      />
      <div className="min-w-0 flex-1">
        <p className="text-[13px] font-semibold leading-snug">{item.title}</p>
        {item.description && (
          <p className="mt-1 text-xs opacity-85 leading-relaxed">{item.description}</p>
        )}
        {item.action && (
          <button
            type="button"
            className="mt-2 inline-flex min-h-11 items-center rounded-lg bg-secondary px-3 py-1 text-sm font-semibold text-on-secondary transition-[transform,filter] duration-150 ease-out hover:brightness-110 active:scale-[0.96]"
            onClick={() => {
              void item.action?.onClick();
              onDismiss(item.id);
            }}
          >
            {item.action.label}
          </button>
        )}
      </div>
      <button
        type="button"
        aria-label="关闭提示"
        onClick={() => onDismiss(item.id)}
        className="relative rounded-lg p-1 text-on-surface-variant transition-[transform,background-color] duration-150 ease-out hover:bg-surface-container active:scale-[0.96] after:absolute after:-inset-2"
      >
        <X size={14} aria-hidden="true" />
      </button>
    </m.div>
  );
}

export function useToast() {
  return useContext(ToastContext);
}
