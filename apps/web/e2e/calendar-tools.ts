import { expect, type Page } from "@playwright/test";

export async function revealCalendarTools(page: Page) {
  const controls = page.locator(".calendar-toolbar-tools");
  await expect(controls).toBeAttached();
  const toggle = page.locator(".calendar-tools-toggle");
  if (await toggle.isVisible() && await toggle.getAttribute("aria-expanded") === "false") {
    await toggle.click();
  }
  await expect(controls).toBeVisible();
}
