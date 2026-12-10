import { useId, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";
import { FloatingMenu, useFloatingDismiss } from "./floating-menu";

export function Popover({ trigger, children, open: controlledOpen, onOpenChange, align = "end", className, panelClassName, label }: {
  trigger: (props: { open: boolean; toggle: () => void; "aria-expanded": boolean; "aria-controls": string; "aria-haspopup": "dialog" }) => ReactNode;
  children: (close: () => void) => ReactNode;
  open?: boolean; onOpenChange?: (open: boolean) => void; align?: "start" | "end"; className?: string; panelClassName?: string; label?: string;
}) {
  const [internalOpen, setInternalOpen] = useState(false), open = controlledOpen ?? internalOpen;
  const root = useRef<HTMLDivElement>(null), anchor = useRef<HTMLElement | null>(null), panel = useRef<HTMLDivElement>(null), id = useId();
  function setOpen(next: boolean) { if (controlledOpen === undefined) setInternalOpen(next); onOpenChange?.(next); }
  const close = () => setOpen(false);
  useLayoutEffect(() => { anchor.current = root.current?.querySelector<HTMLElement>("button,[tabindex]") ?? null; }, [open]);
  useFloatingDismiss(open, anchor, panel, close);
  return <div ref={root} className={cn("relative inline-block", className)}>
    {trigger({ open, toggle: () => { anchor.current = root.current?.querySelector<HTMLElement>("button,[tabindex]") ?? null; setOpen(!open); }, "aria-expanded": open, "aria-controls": id, "aria-haspopup": "dialog" })}
    <FloatingMenu focusOnOpen open={open} triggerRef={anchor} panelRef={panel} onClose={close} align={align} id={id} role="dialog" label={label} className={cn("ui-popover-panel", panelClassName)}>
      {children(close)}
    </FloatingMenu>
  </div>;
}
