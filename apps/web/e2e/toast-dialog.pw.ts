import { selectOption } from "./select-option";
import { expect, test } from "@playwright/test";

test("rescue feedback cannot cover the undo confirmation on mobile", async ({ page, request }, info) => {
  test.skip(info.project.name !== "mobile", "Regression requires the narrow mobile viewport");
  const email = `toast-dialog-${Date.now()}@example.com`;
  const password = "Toast-Dialog-Regression-2026!";
  const registered = await request.post("/api/v1/auth/register", {
    data: { email, password, displayName: "提示层级回归", timezone: "Asia/Shanghai" },
  });
  expect(registered.status()).toBe(201);
  await page.goto("/login");
  await page.getByLabel("邮箱地址").fill(email);
  await page.getByLabel("密码", { exact: true }).fill(password);
  await page.getByRole("button", { name: "登录并进入工作台" }).click();
  await expect(page).toHaveURL(/\/focus$/);
  const tomorrow = new Date(Date.now() + 86400_000);
  const day = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit" }).format(tomorrow);
  await page.goto(`/calendar?day=${day}`);
  await page.getByRole("button", { name: "切换摘要与救援快照栏" }).click();
  await page.getByRole("button", { name: "计算并比较救援方案" }).click();
  const rescue = page.getByRole("dialog", { name: "日程救援决策台" });
  await selectOption(rescue.getByLabel("救援原因"), "wearable_fatigue");
  await rescue.getByRole("button", { name: "生成三套方案" }).click();
  const options = page.getByRole("region", { name: "救援方案推演对比" });
  await options.getByRole("button", { name: /优先保留恢复缓冲/ }).click();
  await options.getByRole("button", { name: "确认应用当前方案" }).click();
  await expect(options).toHaveCount(0);
  await expect(page.getByLabel("操作提示")).toContainText("已应用");
  await page.getByRole("button", { name: "撤销本次调整", exact: true }).first().click();
  const undo = page.getByRole("dialog", { name: "撤销这次日程调整？" });
  await expect(undo).toHaveAttribute("data-motion-state", "open");
  const confirm = undo.getByRole("button", { name: "确认撤销本次调整" });
  // Verify hit testing while the success feedback is still visible. Waiting
  // for it to disappear or forcing a click would hide the actual regression.
  await expect(page.getByLabel("操作提示")).toContainText("已应用");
  expect(await confirm.evaluate(button => {
    const rect = button.getBoundingClientRect();
    return button.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
  })).toBe(true);
  await confirm.click();
  await expect(undo).not.toBeVisible();
  await expect(page.locator(".rescue-history")).toContainText("已撤销");
});
