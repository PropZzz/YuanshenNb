import { useEffect, useRef, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";

export function AssistantPopover({ label, trigger, children, disabled, className = "", align = "right" }: {
  label: string; trigger: ReactNode; children: (close: () => void) => ReactNode; disabled?: boolean; className?: string; align?: "left" | "right";
}) {
  const [open, setOpen] = useState(false), root = useRef<HTMLDivElement>(null), button = useRef<HTMLButtonElement>(null);
  function close(focus = false) { setOpen(false); if (focus) button.current?.focus(); }
  useEffect(() => {
    if (!open) return;
    const outside = (event: PointerEvent) => { if (!root.current?.contains(event.target as Node)) setOpen(false); };
    document.addEventListener("pointerdown", outside);
    return () => document.removeEventListener("pointerdown", outside);
  }, [open]);
  useEffect(() => { if (disabled) setOpen(false); }, [disabled]);
  return <div ref={root} className={`assistant-popover ${className}`} onBlur={event => { if (event.relatedTarget && !event.currentTarget.contains(event.relatedTarget as Node)) setOpen(false); }} onKeyDown={event => {
    if (!open) return;
    if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); close(true); }
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      const buttons = Array.from(root.current!.querySelectorAll<HTMLButtonElement>('.assistant-popover-menu button:not(:disabled)'));
      if (!buttons.length) return;
      event.preventDefault(); const current = buttons.indexOf(document.activeElement as HTMLButtonElement);
      buttons[current < 0 ? event.key === "ArrowDown" ? 0 : buttons.length - 1 : (current + (event.key === "ArrowDown" ? 1 : -1) + buttons.length) % buttons.length]?.focus();
    }
  }}>
    <Button ref={button} variant="ghost" className={className === "assistant-model-menu" ? "assistant-model-pill" : undefined} aria-label={label} aria-haspopup="menu" aria-expanded={open} disabled={disabled} onClick={() => setOpen(value => !value)}>{trigger}</Button>
    {open && <div className="assistant-popover-menu" data-align={align} role="menu" aria-label={label}>{children(() => close(true))}</div>}
  </div>;
}
