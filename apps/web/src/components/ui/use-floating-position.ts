import { useLayoutEffect, useRef, useState, type CSSProperties, type RefObject } from "react";

export interface FloatingPositionOptions {
  open: boolean;
  triggerRef: RefObject<HTMLElement | null>;
  panelRef: RefObject<HTMLElement | null>;
  onClose: () => void;
  preferredSide?: "bottom" | "top";
  align?: "start" | "end";
  matchTriggerWidth?: boolean;
  offset?: number;
  closeWhenHidden?: boolean;
}

/** Fixed coordinates stay in the viewport even inside transformed/scrolled drawers. */
export function useFloatingPosition({ open, triggerRef, panelRef, onClose, preferredSide = "bottom", align = "start", matchTriggerWidth = false, offset = 6, closeWhenHidden = true }: FloatingPositionOptions) {
  const close = useRef(onClose); close.current = onClose;
  const [result, setResult] = useState<{ position: CSSProperties; side: "bottom" | "top"; transformOrigin: string }>({
    position: { position: "fixed", top: 12, left: 12, zIndex: 95, maxWidth: "calc(100vw - 24px)" },
    side: preferredSide, transformOrigin: `${preferredSide === "bottom" ? "top" : "bottom"} ${align === "start" ? "left" : "right"}`,
  });
  useLayoutEffect(() => {
    if (!open) return;
    let frame = 0;
    const place = () => {
      const trigger = triggerRef.current, panel = panelRef.current;
      if (!trigger || !panel) return;
      const anchor = trigger.getBoundingClientRect();
      const viewport = window.visualViewport;
      const leftEdge = viewport?.offsetLeft ?? 0, topEdge = viewport?.offsetTop ?? 0;
      const width = Math.min(viewport?.width ?? window.innerWidth, window.innerWidth), height = Math.min(viewport?.height ?? window.innerHeight, window.innerHeight);
      // Empty rectangles are possible in detached/SSR test DOMs; real anchors have size.
      if (anchor.width || anchor.height) {
        let visible = anchor.bottom > topEdge && anchor.top < topEdge + height && anchor.right > leftEdge && anchor.left < leftEdge + width;
        for (let parent = trigger.parentElement; visible && parent && parent !== document.body; parent = parent.parentElement) {
          const style = getComputedStyle(parent);
          if (/(auto|scroll|hidden|clip)/.test(`${style.overflow} ${style.overflowY} ${style.overflowX}`)) {
            const bounds = parent.getBoundingClientRect();
            if (bounds.width && bounds.height) visible = anchor.bottom > bounds.top && anchor.top < bounds.bottom && anchor.right > bounds.left && anchor.left < bounds.right;
          }
        }
        if ((closeWhenHidden && !visible) || trigger.matches(":disabled")) { close.current(); return; }
      }
      const rect = panel.getBoundingClientRect();
      const panelHeight = panel.offsetHeight || rect.height;
      const panelWidth = Math.min(matchTriggerWidth ? anchor.width : panel.offsetWidth || rect.width, width - 24);
      const below = topEdge + height - 12 - anchor.bottom - offset, above = anchor.top - topEdge - 12 - offset;
      const preferredSpace = preferredSide === "bottom" ? below : above;
      const oppositeSpace = preferredSide === "bottom" ? above : below;
      const flip = preferredSpace < panelHeight && oppositeSpace > preferredSpace;
      const side = flip ? preferredSide === "bottom" ? "top" : "bottom" : preferredSide;
      const available = Math.min(height - 24, Math.max(0, side === "bottom" ? below : above));
      const left = Math.max(leftEdge + 12, Math.min(align === "start" ? anchor.left : anchor.right - panelWidth, leftEdge + width - panelWidth - 12));
      const top = side === "bottom" ? anchor.bottom + offset : anchor.top - Math.min(panelHeight, available) - offset;
      const position: CSSProperties = { position: "fixed", zIndex: 95, left, top: Math.max(topEdge + 12, Math.min(top, topEdge + height - Math.min(panelHeight, available) - 12)), maxWidth: width - 24, maxHeight: available || height - 24, ...(matchTriggerWidth ? { width: panelWidth || undefined } : {}) };
      const transformOrigin = `${side === "bottom" ? "top" : "bottom"} ${align === "start" ? "left" : "right"}`;
      setResult(previous => JSON.stringify(previous) === JSON.stringify({ position, side, transformOrigin }) ? previous : { position, side, transformOrigin });
    };
    const schedule = () => { cancelAnimationFrame(frame); frame = requestAnimationFrame(place); };
    place(); schedule();
    const observer = typeof ResizeObserver === "undefined" ? undefined : new ResizeObserver(schedule);
    if (triggerRef.current) observer?.observe(triggerRef.current);
    if (panelRef.current) observer?.observe(panelRef.current);
    window.addEventListener("resize", schedule);
    window.addEventListener("scroll", schedule, true);
    window.visualViewport?.addEventListener("resize", schedule);
    window.visualViewport?.addEventListener("scroll", schedule);
    return () => { cancelAnimationFrame(frame); observer?.disconnect(); window.removeEventListener("resize", schedule); window.removeEventListener("scroll", schedule, true); window.visualViewport?.removeEventListener("resize", schedule); window.visualViewport?.removeEventListener("scroll", schedule); };
  }, [open, triggerRef, panelRef, preferredSide, align, matchTriggerWidth, offset, closeWhenHidden]);
  return result;
}
