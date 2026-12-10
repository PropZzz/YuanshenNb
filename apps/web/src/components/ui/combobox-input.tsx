import { useId, useLayoutEffect, useRef, useState, type InputHTMLAttributes } from "react";
import { Check } from "@/components/ui/reference-icons";
import { FloatingMenu, useFloatingDismiss } from "./floating-menu";

interface ComboboxInputProps extends Omit<InputHTMLAttributes<HTMLInputElement>, "value" | "defaultValue" | "onChange" | "list"> {
  value?: string; defaultValue?: string; options: string[]; onValueChange?: (value: string) => void;
}
export function ComboboxInput({ value, defaultValue = "", options, onValueChange, onFocus, onBlur, onKeyDown, ...props }: ComboboxInputProps) {
  const [local, setLocal] = useState(defaultValue), [open, setOpen] = useState(false), [active, setActive] = useState(-1);
  const input = useRef<HTMLInputElement>(null), panel = useRef<HTMLDivElement>(null), id = useId();
  const current = value ?? local, filtered = options.filter(option => option.toLowerCase().includes(current.toLowerCase()));
  const close = () => setOpen(false);
  useFloatingDismiss(open, input, panel, close);
  useLayoutEffect(() => { if (open) panel.current?.querySelector(`[data-index="${active}"]`)?.scrollIntoView?.({ block: "center" }); }, [open, active]);
  function change(next: string) { if (value === undefined) setLocal(next); onValueChange?.(next); }
  function choose(index: number) { if (!filtered[index] || input.current?.matches(":disabled")) return; change(filtered[index]); close(); input.current?.focus({ preventScroll: true }); }
  const visible = open && filtered.length > 0 && !props.disabled;
  return <>
    <input {...props} ref={input} role="combobox" value={current} aria-autocomplete="list" aria-expanded={visible} aria-controls={`${id}-list`} aria-haspopup="listbox"
      aria-activedescendant={visible && active >= 0 ? `${id}-${active}` : undefined}
      onChange={event => { change(event.target.value); setActive(-1); setOpen(true); }}
      onFocus={event => { onFocus?.(event); setOpen(true); }} onClick={() => setOpen(true)}
      onBlur={event => { onBlur?.(event); close(); }} onKeyDown={event => {
        onKeyDown?.(event); if (event.defaultPrevented) return;
        if (event.key === "Tab") close();
        if (event.key === "Escape" && visible) { event.preventDefault(); event.stopPropagation(); close(); }
        if ((event.key === "ArrowDown" || event.key === "ArrowUp") && filtered.length) {
          event.preventDefault(); event.stopPropagation(); setOpen(true);
          setActive(previous => previous < 0 ? event.key === "ArrowDown" ? 0 : filtered.length - 1 : (previous + (event.key === "ArrowDown" ? 1 : -1) + filtered.length) % filtered.length);
        }
        if ((event.key === "Home" || event.key === "End") && visible && active >= 0) { event.preventDefault(); setActive(event.key === "Home" ? 0 : filtered.length - 1); }
        if (event.key === "Enter" && visible && active >= 0) { event.preventDefault(); event.stopPropagation(); choose(active); }
      }} />
    <FloatingMenu open={visible} triggerRef={input} panelRef={panel} onClose={close} matchTriggerWidth id={`${id}-list`} role="listbox" label={props["aria-label"]}>
      <div className="ui-floating-list">{filtered.map((option, index) => <div key={option} id={`${id}-${index}`} role="option" aria-selected={option === current}
        data-index={index} data-highlighted={index === active} className="ui-floating-option" onMouseDown={event => event.preventDefault()}
        onPointerMove={() => setActive(index)} onClick={event => { event.preventDefault(); event.stopPropagation(); choose(index); }}>
        <span>{option}</span>{option === current && <Check size={14} aria-hidden="true" />}
      </div>)}</div>
    </FloatingMenu>
  </>;
}
