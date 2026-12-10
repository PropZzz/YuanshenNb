import type { Locator } from "@playwright/test";

export async function selectOption(trigger: Locator, value: string | { label: string }) {
  await trigger.click();
  const list = trigger.page().locator(`[id="${await trigger.getAttribute("aria-controls")}"]`);
  await (typeof value === "string" ? list.locator(`[role="option"][data-value="${value}"]`) : list.getByRole("option", { name: value.label, exact: true })).click();
}
