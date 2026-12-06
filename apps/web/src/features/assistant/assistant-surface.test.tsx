import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { useState } from "react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { AssistantSurface } from "./assistant-surface";
import { Dialog } from "@/components/ui/dialog";
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
function mount(desktop: boolean, close = vi.fn()) {
  vi.stubGlobal("matchMedia", () => ({ matches: desktop, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  render(<><button>日历仍可操作</button><AssistantSurface onClose={close} footer={<span>需要确认</span>}><p>对话内容</p></AssistantSurface></>);
  return close;
}
it("uses a nonmodal desktop dock and switches its width without closing on outside interaction", async () => {
  const close = mount(true), dialog = screen.getByRole("dialog", { name: "AI 调度助手" });
  expect(dialog.getAttribute("aria-modal")).not.toBe("true");
  expect(dialog.getAttribute("data-mode")).toBe("sidebar");
  await userEvent.click(screen.getByRole("button", { name: "切换宽屏" }));
  expect(dialog.getAttribute("data-mode")).toBe("wide");
  await userEvent.click(screen.getByRole("button", { name: "日历仍可操作" }));
  expect(close).not.toHaveBeenCalled();
  fireEvent.keyDown(dialog, { key: "Escape" });
  expect(close).toHaveBeenCalledOnce();
});
it("uses a modal bottom sheet on narrow screens", () => {
  mount(false);
  expect(screen.getByRole("dialog").getAttribute("aria-modal")).toBe("true");
  expect(screen.getByRole("dialog").getAttribute("data-layout")).toBe("bottom");
  expect(screen.queryByRole("button", { name: "切换宽屏" })).toBeNull();
});

function FocusFlow() {
  const [open, setOpen] = useState(false), [settings, setSettings] = useState(false);
  return <><button onClick={() => setOpen(true)}>打开助手</button><button>工作台操作</button>{open && <AssistantSurface onClose={() => setOpen(false)} footer={null}><button onClick={() => setSettings(true)}>模型设置</button></AssistantSurface>}<Dialog open={settings} onOpenChange={setSettings} title="模型配置"><p>配置内容</p></Dialog></>;
}
it("returns keyboard focus to the assistant opener after closing the dock", async () => {
  vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  render(<FocusFlow />);
  const opener = screen.getByRole("button", { name: "打开助手" });
  await userEvent.click(opener);
  await userEvent.click(screen.getByRole("button", { name: "关闭调度助手" }));
  await waitFor(() => expect(document.activeElement).toBe(opener));
});
it("restores focus after outside workbench interaction and a nested settings round trip", async () => {
  vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  render(<FocusFlow />);
  const opener = screen.getByRole("button", { name: "打开助手" });
  await userEvent.click(opener);
  await userEvent.click(screen.getByRole("button", { name: "工作台操作" }));
  await userEvent.click(screen.getByRole("button", { name: "模型设置" }));
  await userEvent.click(screen.getByRole("button", { name: "关闭" }));
  await waitFor(() => expect(screen.queryByRole("dialog", { name: "模型配置" })).toBeNull());
  await userEvent.click(screen.getByRole("button", { name: "关闭调度助手" }));
  await waitFor(() => expect(document.activeElement).toBe(opener));
});
it("returns focus from model settings to its button inside the dock", async () => {
  vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  render(<FocusFlow />);
  await userEvent.click(screen.getByRole("button", { name: "打开助手" }));
  const opener = screen.getByRole("button", { name: "模型设置" });
  await userEvent.click(opener);
  await userEvent.click(screen.getByRole("button", { name: "关闭" }));
  await waitFor(() => expect(screen.queryByRole("dialog", { name: "模型配置" })).toBeNull());
  await waitFor(() => expect(document.activeElement).toBe(opener));
});
it("keeps the explicit opener when a lazy surface mounts after route focus moved", async () => {
  vi.stubGlobal("matchMedia", () => ({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() }));
  const opener = document.createElement("button");
  opener.textContent = "原始打开按钮"; document.body.append(opener);
  const workspace = document.createElement("button"); document.body.append(workspace); workspace.focus();
  const { unmount } = render(<AssistantSurface returnFocusTo={opener} onClose={() => {}}><p>延迟出现的助手</p></AssistantSurface>);
  unmount();
  await waitFor(() => expect(document.activeElement).toBe(opener));
  opener.remove(); workspace.remove();
});
