import { useRef } from "react";
import { afterEach, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { useFloatingPosition } from "./use-floating-position";
afterEach(() => { cleanup(); vi.restoreAllMocks(); });
function rect(x: number, y: number, width: number, height: number) { return { x, y, width, height, top: y, left: x, right: x + width, bottom: y + height, toJSON() {} }; }
function Harness({ close, preferredSide = "bottom" }: { close: () => void; preferredSide?: "top" | "bottom" }) {
  const triggerRef = useRef<HTMLButtonElement>(null), panelRef = useRef<HTMLDivElement>(null);
  const result = useFloatingPosition({ open: true, triggerRef, panelRef, onClose: close, align: "end", preferredSide, matchTriggerWidth: true });
  return <><button type="button" ref={triggerRef}>Anchor</button><div ref={panelRef} style={result.position} data-testid="panel" data-side={result.side} data-origin={result.transformOrigin} /></>;
}
it("flips upward near the bottom and constrains width and horizontal viewport edges", () => {
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function(this: HTMLElement) { return this.tagName === "BUTTON" ? rect(5, 730, 200, 30) : rect(0, 0, 200, 250); });
  render(<Harness close={vi.fn()} />);
  const panel = screen.getByTestId("panel");
  expect(panel.dataset.side).toBe("top"); expect(panel.dataset.origin).toBe("bottom right");
  expect(panel.style.left).toBe("12px"); expect(panel.style.top).toBe("474px"); expect(panel.style.width).toBe("200px"); expect(panel.style.zIndex).toBe("95");
});
it("flips a top preference downward and closes when capture scrolling hides the anchor", async () => {
  let y = 20; const close = vi.fn();
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(function(this: HTMLElement) { return this.tagName === "BUTTON" ? rect(500, y, 120, 30) : rect(0, 0, 120, 250); });
  render(<Harness close={close} preferredSide="top" />);
  expect(screen.getByTestId("panel").dataset.side).toBe("bottom");
  y = -200; fireEvent.scroll(document.body);
  await waitFor(() => expect(close).toHaveBeenCalled());
});
