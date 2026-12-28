import { useLayoutEffect, useRef, type RefObject } from "react";

// Hover is CSS-only. Center on open, then follow explicit keyboard navigation.
export function useActiveOption(panel: RefObject<HTMLElement | null>, open: boolean, active: number) {
  const wasOpen = useRef(false);
  useLayoutEffect(() => {
    if (open) revealOption(panel.current?.querySelector<HTMLElement>(`[data-index="${active}"]`), !wasOpen.current);
    wasOpen.current = open;
  }, [open, active, panel]);
}

// Only the list owns scrolling. scrollIntoView can also move a drawer or page.
export function revealOption(option: HTMLElement | null | undefined, center = false) {
  const list = option?.parentElement;
  if (!option || !list || list.scrollHeight <= list.clientHeight) return;
  const top = option.offsetTop, bottom = top + option.offsetHeight;
  if (center) list.scrollTop = (top + bottom - list.clientHeight) / 2;
  else if (top < list.scrollTop) list.scrollTop = top;
  else if (bottom > list.scrollTop + list.clientHeight) list.scrollTop = bottom - list.clientHeight;
}
