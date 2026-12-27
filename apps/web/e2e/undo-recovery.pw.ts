import { expect, test } from "@playwright/test";
import path from "node:path";

// No real account, SMTP, API or live sync connection. Only the local UI bundle is requested.
test.use({ serviceWorkers: "block", reducedMotion: "reduce" });
test("reload, distinguish private receipts, unwind tools and reconcile a second client", async ({ page, context, baseURL }, info) => {
  const origin = new URL(baseURL!);
  if (!["127.0.0.1", "localhost"].includes(origin.hostname)) throw Error("Loopback UI required");
  const day = "2027-01-31", startAt = day + "T01:00:00Z";
  const user = { id:"self", displayName:"验收账号", themeMode:"light", timezone:"Asia/Shanghai",
    email:"fixture@example.com", createdAt:startAt, updatedAt:startAt };
  const rows = ["planned", "completed"].map((status, index) => ({
    id:"local-" + index, title:"私密标题" + index, notes:"私密备注", userId:user.id, status, startAt,
    endAt:day+"T02:00:00Z", durationMinutes:60, category:"deep_work", cognitiveLoad:"medium",
    flexibility:"flexible", reminderMinutes:5, createdAt:startAt, updatedAt:startAt,
  }));
  let writes = 0;
  let dropReply = false;
  await context.routeWebSocket("**/*", () => {});
  await context.route("**/*", async route => {
    const req = route.request(), url = new URL(req.url()), target = url.pathname;
    if (url.origin !== origin.origin) return route.abort();
    if (!target.startsWith("/api/")) return route.continue();
    if (req.method() === "PATCH") {
      const row = rows.find(r => target.endsWith("/schedule/items/" + r.id));
      if (!row || req.headers()["x-expected-updated-at"] !== row.updatedAt)
        return route.fulfill({status:409,json:{code:"CONFLICT",detail:"版本已变化"}});
      const status = req.postDataJSON().status;
      if (status !== "cancelled") expect(req.headers()["x-require-conflict-free"]).toBe("true");
      row.status = status;
      row.updatedAt = day + "T03:00:00.12345" + (++writes) + "Z";
      if (dropReply) { dropReply = false; return route.abort("timedout"); }
      return route.fulfill({json:{item:row}});
    }
    const json = target.endsWith("auth/refresh") ? {accessToken:"local-fixture",user}
      : target.endsWith("auth/me") ? user
      : target.endsWith("/schedule/items") ? {items:rows.filter(r => r.status !== "cancelled" || url.searchParams.has("includeCancelled"))}
      : target.endsWith("rescue/history") ? {snapshots:[]} : {items:[]};
    if (target.includes("/energy/")) return route.fulfill({status:503,json:{detail:"模拟离线"}});
    return route.fulfill({json});
  });
  const capture = async (name: string) => {
    await page.screenshot({path:path.resolve("../../.appdata/qa/impeccable-95",info.project.name+"-"+name+".png")});
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  };
  const calendar = "/calendar?day="+day+"&view=day";
  const click = (name:string) => page.getByRole("button",{name,exact:true}).click();
  const history = page.locator(".recent-removals");
  for (const row of rows) {
    await page.goto(calendar+"&detail="+row.id);
    await click("删除日程");
    await click("确认删除");
    await expect(page).not.toHaveURL(/detail=/);
    await expect(history).toBeVisible();
  }
  await page.reload();
  await history.locator("summary").click();
  await expect(history).toContainText("原状态为计划中");
  await expect(history).toContainText("原状态为已完成");
  await expect(history).not.toContainText("私密");
  expect(await page.evaluate(() => sessionStorage.getItem("shixu:calendar-undo:v1"))).not.toContain("私密");
  await history.scrollIntoViewIfNeeded();
  await capture("history");

  // Another client restores the older row. This page must not issue a redundant update.
  const second = await context.newPage();
  await second.goto(calendar);
  await expect(second.locator(".calendar-toolbar")).toBeVisible();
  await expect(second.locator(".recent-removals")).toHaveCount(0);
  const code = await second.evaluate(async ({id,version}) => (await fetch("/api/v1/schedule/items/"+id,{
    method:"PATCH",headers:{"Content-Type":"application/json","X-Expected-Updated-At":version,"X-Require-Conflict-Free":"true"},
    body:JSON.stringify({status:"planned"}),
  })).status, {id:rows[0].id,version:rows[0].updatedAt});
  expect(code).toBe(200);
  await second.close();
  await page.bringToFront();
  await click("恢复");
  await expect(history.locator("summary")).toHaveCount(0);
  expect(writes).toBe(3);
  dropReply = true;
  await click("撤销删除");
  await expect(history.getByRole("alert")).toBeVisible();
  await expect(history).toContainText("已恢复的日程不会重复提交");
  await expect(page.getByText("日程已恢复，无需重复操作", {exact:true})).toHaveCount(0);
  await capture("lost-response");
  await click("重新核对并恢复");
  await expect(history).toHaveCount(0);
  expect(writes).toBe(4);
  expect(rows.map(r=>r.status)).toEqual(["planned","completed"]);

  await page.goto("/calendar?day="+day+"&view=week");
  const toggle = page.locator(".calendar-tools-toggle");
  await toggle.click();
  const filter = page.getByRole("button",{name:"筛选",exact:true});
  await filter.click();
  await page.keyboard.press("Escape");
  await expect(filter).toBeFocused();
  await expect(toggle).toHaveAttribute("aria-expanded","true");
  await page.keyboard.press("Escape");
  await expect(toggle).toBeFocused();
  await expect(toggle).toHaveAttribute("aria-expanded","false");
  await capture("escape");
});
