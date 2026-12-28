import * as DialogPrimitive from "@radix-ui/react-dialog";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { Maximize2, Minimize2, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { preventFloatingOutside } from "@/components/ui/floating-menu";

function useDesktopDock() {
  const [desktop, setDesktop] = useState(() => window.matchMedia?.("(min-width: 900px)").matches ?? window.innerWidth >= 900);
  useEffect(() => {
    const query = window.matchMedia?.("(min-width: 900px)");
    if (!query) return;
    const update = () => setDesktop(query.matches);
    query.addEventListener?.("change", update);
    return () => query.removeEventListener?.("change", update);
  }, []);
  return desktop;
}

export function AssistantSurface({ children, footer, onClose, returnFocusTo, direct }: { direct?: boolean; children: ReactNode; footer?: ReactNode; onClose: () => void; returnFocusTo?: HTMLElement | null }) {
  const desktop = useDesktopDock(), [wide, setWide] = useState(false);
  const opener = useRef(returnFocusTo ?? document.activeElement as HTMLElement | null);
  return <DialogPrimitive.Root open modal={!desktop} onOpenChange={open => { if (!open) onClose(); }}>
    <DialogPrimitive.Portal>
      {!desktop && <DialogPrimitive.Overlay className="dialog-overlay assistant-mobile-overlay" />}
      <DialogPrimitive.Content className="assistant-modal assistant-side-dock secondary-surface" data-mode={wide ? "wide" : "sidebar"} data-layout={desktop ? "side" : "bottom"} aria-modal={desktop ? undefined : true}
        onPointerDownOutside={preventFloatingOutside} onFocusOutside={preventFloatingOutside}
        onInteractOutside={event => { if (desktop) event.preventDefault(); else preventFloatingOutside(event); }}
        onCloseAutoFocus={event => {
          if (document.querySelector('[role="dialog"]:not([data-motion-state="closing"]):not([data-motion-state="closed"])')) { event.preventDefault(); return; }
          if (opener.current?.isConnected) { event.preventDefault(); opener.current.focus({ preventScroll: true }); }
        }}>
        <header className="assistant-panel-heading"><div><DialogPrimitive.Title>AI 调度助手</DialogPrimitive.Title><DialogPrimitive.Description>{direct?"本机直连 · 独立文字对话":"查日程、看精力，确认后再执行"}</DialogPrimitive.Description></div><div className="assistant-actions">
          {desktop && <Button variant="ghost" size="icon" aria-label={wide ? "切换侧栏" : "切换宽屏"} title={wide ? "侧栏 · 430px" : "宽屏 · 760px"} onClick={() => setWide(value => !value)}>{wide ? <Minimize2 size={17} /> : <Maximize2 size={17} />}</Button>}
          <Button variant="ghost" size="icon" aria-label="关闭调度助手" onClick={onClose}><X size={19} /></Button>
        </div></header>
        <div className="dialog-body">{children}</div>
        {footer && <footer className="dialog-footer">{footer}</footer>}
      </DialogPrimitive.Content>
    </DialogPrimitive.Portal>
  </DialogPrimitive.Root>;
}
