import { useEffect, useId, useLayoutEffect, useRef, useState, type ButtonHTMLAttributes, type KeyboardEvent } from "react";
import { Check, ChevronDown } from "@/components/ui/reference-icons";
import { cn } from "@/lib/utils";
import { FloatingMenu, useFloatingDismiss } from "./floating-menu";

export interface SelectOption { value: string; label: string; description?: string; disabled?: boolean }
export interface SelectProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "value" | "defaultValue" | "onChange" | "children"> {
  options: SelectOption[];
  value?: string;
  defaultValue?: string;
  onValueChange?: (value: string) => void;
  placeholder?: string;
  variant?: "default" | "soft" | "compact";
}

export function Select({ options, value, defaultValue = "", onValueChange, placeholder = "请选择", variant = "default", name, disabled, className, onKeyDown, onBlur, ...props }: SelectProps) {
  const [local, setLocal] = useState(defaultValue), [open, setOpen] = useState(false), [active, setActive] = useState(-1);
  const trigger = useRef<HTMLButtonElement>(null), panel = useRef<HTMLDivElement>(null), hidden = useRef<HTMLInputElement>(null);
  const id = useId(), listId = `${id}-list`, current = value ?? local;
  const selected = options.findIndex(option => option.value === current);
  const lastEnabled = options.reduce((last, option, index) => option.disabled ? last : index, -1);
  const typeahead = useRef({ text: "", time: 0 });
  const close = () => setOpen(false);
  useFloatingDismiss(open, trigger, panel, close);
  useEffect(() => {
    const form = hidden.current?.form ?? trigger.current?.form;
    const reset = () => { setLocal(defaultValue); setOpen(false); };
    form?.addEventListener("reset", reset);
    return () => form?.removeEventListener("reset", reset);
  }, [defaultValue]);
  useEffect(() => { if (disabled) setOpen(false); }, [disabled]);
  useLayoutEffect(() => {
    if (open) panel.current?.querySelector<HTMLElement>(`[data-index="${active}"]`)?.scrollIntoView?.({ block: "center" });
  }, [open, active]);
  function show(last = false) {
    if (trigger.current?.matches(":disabled")) return;
    setActive(selected >= 0 && !options[selected].disabled ? selected : last ? lastEnabled : options.findIndex(option => !option.disabled));
    setOpen(true);
  }
  function choose(index: number) {
    const option = options[index];
    if (!option || option.disabled || trigger.current?.matches(":disabled")) return;
    if (value === undefined) setLocal(option.value);
    onValueChange?.(option.value); close(); trigger.current?.focus({ preventScroll: true });
  }
  function keyboard(event: KeyboardEvent<HTMLButtonElement>) {
    onKeyDown?.(event); if (event.defaultPrevented) return;
    if (event.key === "Tab") { close(); return; }
    if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); close(); return; }
    if (["Enter", " ", "ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) {
      event.preventDefault(); event.stopPropagation();
      if (!open) { show(event.key === "ArrowUp" || event.key === "End"); if (event.key === "Home") setActive(options.findIndex(option => !option.disabled)); if (event.key === "End") setActive(lastEnabled); return; }
      if (event.key === "Enter" || event.key === " ") { choose(active); return; }
      if (event.key === "Home" || event.key === "End") { setActive(event.key === "Home" ? options.findIndex(option => !option.disabled) : lastEnabled); return; }
      const direction = event.key === "ArrowDown" ? 1 : -1;
      for (let step = 1; step <= options.length; step++) {
        const next = (active + direction * step + options.length) % options.length;
        if (!options[next].disabled) { setActive(next); break; }
      }
    } else if (event.key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey) {
      event.stopPropagation();
      const now = Date.now(), previous = now - typeahead.current.time < 700 ? typeahead.current.text : "";
      const text = `${previous}${event.key}`.toLocaleLowerCase(); typeahead.current = { text, time: now };
      const query = [...text].every(character => character === text[0]) ? text[0] : text;
      const start = query.length === 1 ? active + 1 : active;
      for (let step = 0; step < options.length; step++) {
        const next = (Math.max(0, start) + step) % options.length;
        if (!options[next].disabled && options[next].label.toLocaleLowerCase().startsWith(query)) { if (!open) show(); setActive(next); break; }
      }
    }
  }
  return <>
    <button {...props} ref={trigger} type="button" role="combobox" disabled={disabled} data-value={current}
      className={cn("ui-select-trigger", `ui-select-${variant}`, className)} aria-expanded={open} aria-controls={listId} aria-haspopup="listbox"
      aria-activedescendant={open && active >= 0 ? `${id}-option-${active}` : undefined}
      onKeyDown={keyboard} onBlur={event => { onBlur?.(event); if (!panel.current?.contains(event.relatedTarget)) close(); }}
      onClick={() => { if (open) close(); else show(); }}>
      <span className={selected < 0 ? "ui-select-placeholder" : undefined}>{options[selected]?.label ?? placeholder}</span>
      <ChevronDown className="ui-select-chevron" size={16} aria-hidden="true" />
    </button>
    {name && <input ref={hidden} type="hidden" name={name} value={current} disabled={disabled} form={props.form} />}
    <FloatingMenu open={open} triggerRef={trigger} panelRef={panel} onClose={close} matchTriggerWidth id={listId} role="listbox" label={props["aria-label"]} className="ui-select-menu">
      <div className="ui-floating-list">{options.map((option, index) => <div key={option.value} id={`${id}-option-${index}`} role="option"
        aria-selected={current === option.value} aria-disabled={option.disabled || undefined} data-highlighted={index === active} data-index={index} data-value={option.value}
        className="ui-floating-option" onMouseDown={event => event.preventDefault()}
        onPointerMove={() => { if (!option.disabled) setActive(index); }}
        onClick={event => { event.preventDefault(); event.stopPropagation(); choose(index); }}>
        <span><span>{option.label}</span>{option.description && <small>{option.description}</small>}</span>
        {current === option.value && <Check size={14} aria-hidden="true" />}
      </div>)}</div>
    </FloatingMenu>
  </>;
}
