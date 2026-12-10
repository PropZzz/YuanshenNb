import { afterEach, expect, it, vi } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { ComboboxInput } from "./combobox-input";
afterEach(cleanup);
const options = ["Asia/Shanghai", "Asia/Tokyo", "Europe/Paris"];
it("filters suggestions, keeps arbitrary timezone text and selects without losing input focus", async () => {
  const user = userEvent.setup(), changed = vi.fn();
  render(<label>Timezone<ComboboxInput options={options} onValueChange={changed} /></label>);
  const input = screen.getByRole("combobox"); await user.type(input, "Asia/T");
  expect(screen.getAllByRole("option")).toHaveLength(1);
  await user.keyboard("{ArrowDown}{Enter}");
  expect((input as HTMLInputElement).value).toBe("Asia/Tokyo"); expect(document.activeElement).toBe(input);
  await user.clear(input); await user.type(input, "Pacific/Auckland");
  expect(changed).toHaveBeenLastCalledWith("Pacific/Auckland");
});
it("dismisses on Escape, Tab and outside clicks and inherits a disabled fieldset", async () => {
  const user = userEvent.setup();
  const { rerender } = render(<><ComboboxInput aria-label="Timezone" options={options} /><button type="button">Next</button></>);
  const input = screen.getByRole("combobox"); await user.click(input); await user.keyboard("{Escape}");
  expect(input.getAttribute("aria-expanded")).toBe("false"); expect(document.activeElement).toBe(input);
  await user.click(input); await user.tab(); expect(document.activeElement).toBe(screen.getByRole("button"));
  await user.click(input); await user.click(screen.getByRole("button")); expect(input.getAttribute("aria-expanded")).toBe("false");
  rerender(<fieldset disabled><ComboboxInput aria-label="Timezone" options={options} /></fieldset>);
  await user.click(screen.getByRole("combobox")); expect(screen.queryByRole("listbox")).toBeNull();
});
it("starts ArrowUp on the last suggestion and handles no matches", async () => {
  const user = userEvent.setup(); render(<ComboboxInput aria-label="Timezone" options={options} />);
  const input = screen.getByRole("combobox"); await user.click(input); await user.keyboard("{ArrowUp}{Enter}");
  expect((input as HTMLInputElement).value).toBe("Europe/Paris");
  await user.clear(input); await user.type(input, "No/match"); await user.keyboard("{ArrowUp}{ArrowDown}{Enter}");
  expect((input as HTMLInputElement).value).toBe("No/match");
});
