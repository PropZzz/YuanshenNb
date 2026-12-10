import { AnimatePresence, useIsPresent, useReducedMotion } from "motion/react";
import * as m from "motion/react-m";
import { createPortal } from "react-dom";
import { useCallback, useEffect, useRef, useState, type CSSProperties, type ReactNode, type RefObject } from "react";
import { cn } from "@/lib/utils";
import { useFloatingPosition, type FloatingPositionOptions } from "./use-floating-position";
import { useFocusScopeBranch } from "@radix-ui/react-focus-scope";

export function preventFloatingOutside(event: { target: EventTarget | null; preventDefault: () => void }) {
  if ((event.target as Element | null)?.closest?.('[data-floating-menu="true"]')) event.preventDefault();
}

/** Capture Escape before Radix's document listener, but only for the topmost menu. */
export function useFloatingDismiss(open: boolean, trigger: RefObject<HTMLElement | null>, panel: RefObject<HTMLElement | null>, onClose: () => void, restoreOnEscape = true) {
  const close = useRef(onClose); close.current = onClose;
  useEffect(() => {
    if (!open) return;
    const outside = (event: Event) => {
      const target = event.target as Node;
      if (!trigger.current?.contains(target) && !panel.current?.contains(target)) close.current();
    };
    const escape = (event: KeyboardEvent) => {
      if (event.key !== "Escape") return;
      const menus = document.querySelectorAll('[data-floating-menu="true"][data-floating-open="true"]');
      if (menus[menus.length - 1] !== panel.current) return;
      event.preventDefault(); event.stopPropagation(); close.current();
      if (restoreOnEscape) trigger.current?.focus({ preventScroll: true });
    };
    document.addEventListener("pointerdown", outside);
    document.addEventListener("mousedown", outside);
    window.addEventListener("keydown", escape, true);
    return () => { document.removeEventListener("pointerdown", outside); document.removeEventListener("mousedown", outside); window.removeEventListener("keydown", escape, true); };
  }, [open, trigger, panel, restoreOnEscape]);
}

interface FloatingMenuProps extends FloatingPositionOptions {
  children: ReactNode; className?: string; id?: string; role?: string; label?: string; focusOnOpen?: boolean;
}

export function FloatingMenu({ children, className, id, role, label, focusOnOpen = false, ...options }: FloatingMenuProps) {
  const { position, side, transformOrigin } = useFloatingPosition(options);
  if (typeof document === "undefined") return null;
  return createPortal(<AnimatePresence>{options.open && <FloatingPanel key={id ?? "floating"}
    {...options} id={id} role={role} label={label} className={className} focusOnOpen={focusOnOpen}
    position={position} side={side} transformOrigin={transformOrigin}>{children}</FloatingPanel>}</AnimatePresence>, document.body);
}

function FloatingPanel({ children, className, id, role, label, position, side, transformOrigin, panelRef, triggerRef, onClose, focusOnOpen }: FloatingMenuProps & {
  position: CSSProperties; side: "top" | "bottom"; transformOrigin: string;
}) {
  const present = useIsPresent();
  const reduced = useReducedMotion();
  const [node, setNode] = useState<HTMLDivElement | null>(null);
  const bindPanel = useCallback((next: HTMLDivElement | null) => { panelRef.current = next; setNode(next); }, [panelRef]);
  // Dialog already supplies this registry. Registration keeps portals inside
  // its focus boundary and scroll-lock shards without adding a focus trap.
  useFocusScopeBranch(present ? node : null);
  useEffect(() => {
    if (!present || !node || !focusOnOpen) return;
    const frame = requestAnimationFrame(() => {
      const first = node.querySelector<HTMLElement>('button:not(:disabled),input:not(:disabled),textarea:not(:disabled),[tabindex="0"]');
      (first ?? node).focus({ preventScroll: true });
    });
    return () => cancelAnimationFrame(frame);
  }, [present, node, focusOnOpen]);
  return <m.div
    ref={bindPanel} id={id} role={role} aria-label={label} aria-hidden={present ? undefined : true} inert={present ? undefined : true} tabIndex={focusOnOpen ? -1 : undefined}
    data-floating-menu="true" data-floating-open={present} data-side={side}
    className={cn("ui-floating-menu", className)} style={{ ...position, transformOrigin, pointerEvents: present ? "auto" : "none" }}
    initial={reduced ? { opacity: 0 } : { opacity: 0, scale: 0.96, y: side === "bottom" ? -6 : 6 }}
    animate={{ opacity: 1, scale: 1, y: 0 }}
    transition={reduced ? { duration: 0.08 } : { type: "spring", bounce: 0, visualDuration: 0.18 }}
    exit={{ ...(reduced ? { opacity: 0 } : { opacity: 0, scale: 0.97, y: side === "bottom" ? -4 : 4 }), transition: reduced ? { duration: 0.06 } : { duration: 0.12, ease: [0.4, 0, 1, 1] } }}
    onKeyDown={event => { if (focusOnOpen && event.key === "Tab") {
      const items = Array.from(node?.querySelectorAll<HTMLElement>('button:not(:disabled),input:not(:disabled),textarea:not(:disabled),[tabindex="0"]') ?? []);
      const boundary = event.shiftKey ? items[0] : items[items.length - 1];
      if (event.target === boundary) { onClose(); triggerRef.current?.focus({ preventScroll: true }); }
    } }}
  >{children}</m.div>;
}
