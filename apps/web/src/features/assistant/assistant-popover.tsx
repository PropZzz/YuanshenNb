import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { ChevronDown } from "@/components/ui/reference-icons";
import { FloatingMenu, useFloatingDismiss } from "@/components/ui/floating-menu";

export function AssistantPopover({ label, trigger, children, disabled, className = "", align = "right", preferredSide = "bottom" }: {
  label: string; trigger: ReactNode; children: (close: () => void) => ReactNode; disabled?: boolean; className?: string; align?: "left" | "right"; preferredSide?: "top" | "bottom";
}) {
  const [open, setOpen] = useState(false), root = useRef<HTMLDivElement>(null), button = useRef<HTMLButtonElement>(null), panel = useRef<HTMLDivElement>(null), id = useId();
  function close(focus = false) { setOpen(false); if (focus) button.current?.focus({ preventScroll: true }); }
  useFloatingDismiss(open, button, panel, () => close());
  useEffect(() => { if (disabled) setOpen(false); }, [disabled]);
  return <div ref={root} className={`assistant-popover ${className}`} onBlur={event => {
    const next = event.relatedTarget as Node | null;
    if (next && !root.current?.contains(next) && !panel.current?.contains(next)) close();
  }} onKeyDown={event => {
    if (!open || (event.target as Element).matches("input,textarea,[contenteditable=true]")) return;
    if (event.key === "Tab") { close(true); return; }
    if (["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) {
      const buttons = Array.from(panel.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)') ?? []);
      if (!buttons.length) return;
      event.preventDefault(); event.stopPropagation();
      const current = buttons.indexOf(document.activeElement as HTMLButtonElement);
      buttons[event.key === "Home" ? 0 : event.key === "End" ? buttons.length - 1 : current < 0 ? event.key === "ArrowDown" ? 0 : buttons.length - 1 : (current + (event.key === "ArrowDown" ? 1 : -1) + buttons.length) % buttons.length]?.focus();
    }
  }}>
    <Button ref={button} variant="ghost" className={className === "assistant-model-menu" ? "assistant-model-pill" : undefined} aria-label={label} aria-haspopup="menu" aria-controls={id} aria-expanded={open} disabled={disabled} onClick={() => setOpen(value => !value)}>{trigger}<ChevronDown className="ui-select-chevron" size={14} aria-hidden="true" /></Button>
    <FloatingMenu open={open} triggerRef={button} panelRef={panel} onClose={() => close()} preferredSide={preferredSide} align={align === "right" ? "end" : "start"} id={id} role="menu" label={label} className={`assistant-popover-menu${preferredSide === "top" ? " assistant-add-menu" : ""}`}>
      {children(() => close(true))}
    </FloatingMenu>
  </div>;
}
