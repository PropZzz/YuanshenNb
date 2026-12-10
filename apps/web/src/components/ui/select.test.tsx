import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { useState } from "react";
import { LazyMotion, domMax } from "motion/react";
import { afterEach, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Drawer } from "./drawer";
import { Select } from "./select";

afterEach(cleanup);
const options = [
  { value: "a", label: "Apple", description: "First choice" },
  { value: "b", label: "Banana", disabled: true },
  { value: "c", label: "Cherry" },
  { value: "d", label: "Date" },
];

it("opens a portal, selects with the mouse and keeps focus on the labelled trigger", async () => {
  const user = userEvent.setup(), changed = vi.fn();
  render(<label>Fruit<Select options={options} defaultValue="a" onValueChange={changed} aria-invalid /></label>);
  const trigger = screen.getByRole("combobox", { name: "Fruit" });
  await user.click(trigger);
  const list = screen.getByRole("listbox");
  expect(list.closest('[data-floating-menu="true"]')?.parentElement).toBe(document.body);
  expect(trigger.getAttribute("aria-invalid")).toBe("true");
  expect(trigger.getAttribute("aria-controls")).toBe(list.id);
  await user.click(screen.getByRole("option", { name: "Cherry" }));
  expect(changed).toHaveBeenCalledWith("c");
  expect(trigger.dataset.value).toBe("c");
  expect(document.activeElement).toBe(trigger);
  await waitFor(() => expect(screen.queryByRole("listbox")).toBeNull());
  await user.click(trigger); await user.click(trigger);
  await waitFor(() => expect(screen.queryByRole("listbox")).toBeNull());
});

it("navigates enabled options with arrows, Home/End, Enter/Space and typeahead", async () => {
  const user = userEvent.setup();
  render(<Select aria-label="Fruit" options={options} defaultValue="a" />);
  const trigger = screen.getByRole("combobox"); trigger.focus();
  await user.keyboard("{ArrowDown}{ArrowDown}{Enter}");
  expect(trigger.dataset.value).toBe("c");
  await user.keyboard(" {End} "); expect(trigger.dataset.value).toBe("d");
  await user.keyboard("{ArrowUp}{Home}{Enter}"); expect(trigger.dataset.value).toBe("a");
  await user.keyboard("{Enter}ch{Enter}"); expect(trigger.dataset.value).toBe("c");
  await user.keyboard("{Enter}{Escape}");
  expect(trigger.getAttribute("aria-expanded")).toBe("false");
  expect(document.activeElement).toBe(trigger);
});

it("closes on Tab and outside clicks without preventing normal focus movement", async () => {
  const user = userEvent.setup();
  render(<><Select aria-label="Fruit" options={options} /><button type="button">Next</button></>);
  await user.click(screen.getByRole("combobox")); await user.tab();
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByRole("combobox").getAttribute("aria-expanded")).toBe("false");
  await user.click(screen.getByRole("combobox")); await user.click(screen.getByRole("button", { name: "Next" }));
  expect(screen.getByRole("combobox").getAttribute("aria-expanded")).toBe("false");
});

it("makes exiting menus inert while their closing animation finishes", async () => {
  const user = userEvent.setup();
  render(<LazyMotion features={domMax}><Select aria-label="Fruit" options={options} /></LazyMotion>);
  await user.click(screen.getByRole("combobox"));
  fireEvent.keyDown(screen.getByRole("combobox"), { key: "Escape" });
  const exiting = document.querySelector<HTMLElement>('[data-floating-menu="true"]');
  expect(exiting).not.toBeNull();
  expect(exiting!.dataset.floatingOpen).toBe("false");
  expect(exiting!.style.pointerEvents).toBe("none");
  expect(exiting!.getAttribute("aria-hidden")).toBe("true");
});

it("preserves uncontrolled FormData, reset, htmlFor labels and disabled fieldset inheritance", async () => {
  const user = userEvent.setup();
  const { rerender } = render(<form aria-label="Form"><label htmlFor="fruit">Fruit</label><fieldset><Select id="fruit" name="fruit" defaultValue="a" options={options} /></fieldset></form>);
  await user.click(screen.getByLabelText("Fruit")); await user.click(screen.getByRole("option", { name: "Date" }));
  const form = screen.getByRole("form") as HTMLFormElement;
  expect(new FormData(form).get("fruit")).toBe("d");
  fireEvent.reset(form); expect(screen.getByRole("combobox").dataset.value).toBe("a");
  rerender(<form aria-label="Form"><label htmlFor="fruit">Fruit</label><fieldset disabled><Select id="fruit" name="fruit" defaultValue="a" options={options} /></fieldset></form>);
  await user.click(screen.getByRole("combobox"));
  expect(screen.getByRole("combobox").matches(":disabled")).toBe(true);
  expect(new FormData(form).has("fruit")).toBe(false);
  expect(screen.getByRole("combobox").getAttribute("aria-expanded")).toBe("false");
});

it("keeps controlled placeholders and values in sync", async () => {
  const user = userEvent.setup();
  function Controlled() { const [value, setValue] = useState(""); return <Select aria-label="Template" value={value} onValueChange={setValue} placeholder="Choose a template" options={options} />; }
  render(<Controlled />); expect(screen.getByRole("combobox").textContent).toContain("Choose a template");
  await user.click(screen.getByRole("combobox")); await user.click(screen.getByRole("option", { name: "Cherry" }));
  expect(screen.getByRole("combobox").dataset.value).toBe("c");
});

it("selects inside a Drawer and consumes only the dropdown Escape", async () => {
  const user = userEvent.setup(), close = vi.fn();
  render(<Drawer open onOpenChange={close} title="Parent"><Select aria-label="Fruit" options={options} defaultValue="a" /></Drawer>);
  const trigger = await screen.findByRole("combobox");
  await user.click(trigger); await user.click(screen.getByRole("option", { name: "Cherry" }));
  expect(close).not.toHaveBeenCalled(); expect(trigger.dataset.value).toBe("c");
  await user.click(trigger); await user.keyboard("{Escape}");
  expect(close).not.toHaveBeenCalled(); expect(trigger.getAttribute("aria-expanded")).toBe("false");
  await user.keyboard("{Escape}"); expect(close).toHaveBeenCalledWith(false);
});

it("removes all native select and datalist controls from production sources", () => {
  function files(dir: string): string[] { return readdirSync(dir, { withFileTypes: true }).flatMap(entry => { const file = path.join(dir, entry.name); return entry.isDirectory() ? files(file) : /\.[jt]sx?$/.test(file) && !/\.test\./.test(file) ? [file] : []; }); }
  expect(files(path.resolve("src")).filter(file => /<(?:select|datalist)\b/.test(readFileSync(file, "utf8")))).toEqual([]);
});
