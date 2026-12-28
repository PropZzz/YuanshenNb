import { revealCalendarTools } from "./calendar-tools";
import { expect, test, type Page } from "@playwright/test";
import { mkdir } from "node:fs/promises";
import path from "node:path";

const output = path.resolve("../../.appdata/qa/floating-menus");
async function fixture(page: Page, theme: "light" | "dark", tone: string, compact: boolean) {
  const user = { id: "floating-qa", displayName: "下拉交互验收", email: "floating@example.com", timezone: "Asia/Shanghai", themeMode: theme, createdAt: "2026-12-10T00:00:00Z", updatedAt: "2026-12-10T00:00:00Z" };
  await page.addInitScript(({ tone, compact }) => localStorage.setItem("shixu:profile-appearance:floating-qa", JSON.stringify({ tone, compact })), { tone, compact });
  await page.route("**/api/v1/**", async route => {
    const url = new URL(route.request().url()), name = url.pathname;
    const body = name.endsWith("/auth/refresh") ? { accessToken: "floating-fixture", user }
      : name.endsWith("/auth/me") ? user
      : name.endsWith("/health") ? { ok: true, dbStatus: "up" }
      : name.endsWith("/auth/ws-ticket") ? null
      : name.endsWith("/rescue/history") ? { snapshots: [] }
      : name.endsWith("/workspaces") ? { workspaces: [] }
      : name.endsWith("/energy/today") ? { localDay: "2026-12-10", timezone: user.timezone, score: 70, tier: "steady", dataFreshness: "baseline_only", hourlyCurve: [], focusShields: [], diagnostics: {}, drivers: { summary: "浏览器固定数据" } }
      : name.endsWith("/energy/profile") ? { userId: user.id, chronotype: "balanced", workStartMinute: 540, workEndMinute: 1080, minRecoveryBufferMin: 15, preferredFocusWindows: [], updatedAt: user.updatedAt }
      : name.endsWith("/auth/preferences") ? { userId: user.id, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false, updatedAt: user.updatedAt }
      : name.endsWith("/capture/capabilities") ? { enabled: false, configSource: "none", supportsText: false, supportsVision: false, supportsAudio: false }
      : name.endsWith("/assistant/sessions") ? { items: [{ id: "session-qa", title: "研究安排", createdAt: user.createdAt, updatedAt: user.updatedAt }] }
      : name.endsWith("/assistant/preferences") ? { schedulingHabits: [], voiceAutoSend: false, updatedAt: user.updatedAt }
      : name.endsWith("/assistant/providers") ? { items: [], systemDefaultAvailable: false, configSource: "none" }
      : { items: [] };
    await route.fulfill({ status: body === null ? 503 : 200, json: body ?? { detail: "固定界面验收不建立实时连接" } });
  });
}
async function bounds(page: Page) {
  const box = (await page.locator('[data-floating-menu="true"]').last().boundingBox())!;
  const viewport = page.viewportSize()!;
  expect(box.x).toBeGreaterThanOrEqual(11); expect(box.x + box.width).toBeLessThanOrEqual(viewport.width - 11);
  expect(box.y).toBeGreaterThanOrEqual(11); expect(box.y + box.height).toBeLessThanOrEqual(viewport.height - 10);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
}

for (const theme of ["light", "dark"] as const) for (const tone of ["gray", "jade"]) test(`${theme} ${tone}: Drawer focus, collision, keyboard, year scrolling and porcelain styles`, async ({ page }, info) => {
  const errors: string[] = []; page.on("pageerror", error => errors.push(error.message));
  await fixture(page, theme, tone, true); await page.emulateMedia({ colorScheme: theme });
  await page.goto("/calendar?day=2026-12-10&view=week");
  await revealCalendarTools(page);
  const railToggle = page.getByRole("button", { name: "切换摘要与救援快照栏" });
  await expect(railToggle).toBeVisible();
  if (await railToggle.getAttribute("aria-pressed") === "false") await railToggle.click();
  await page.getByRole("button", { name: "计算并比较救援方案" }).click();
  const drawer = page.getByRole("dialog", { name: "调整日程安排" });
  await expect(drawer).toHaveAttribute("data-motion-state", "open");
  const reason = drawer.getByRole("combobox", { name: "救援原因", exact: true });
  await reason.click(); await expect(page.getByRole("listbox")).toBeVisible(); await bounds(page);
  expect(await reason.evaluate(node => node === document.activeElement)).toBe(true);
  expect(await page.locator('.ui-floating-menu').last().evaluate(node => getComputedStyle(node).zIndex)).toBe("95");
  if (info.project.name === "mobile") await expect.poll(async () => (await page.getByRole("option").first().boundingBox())!.height).toBeGreaterThanOrEqual(42);
  await mkdir(output, { recursive: true });
  await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-${tone}-drawer.png`) });
  await page.getByRole("option", { name: "疲劳恢复与精力保护" }).click();
  await expect(reason).toHaveAttribute("data-value", "wearable_fatigue"); await expect(drawer).toBeVisible();
  await reason.click(); await page.keyboard.press("Escape"); await expect(reason).toHaveAttribute("aria-expanded", "false"); await expect(drawer).toBeVisible();
  await page.keyboard.press("Escape"); await expect(drawer).toHaveCount(0);
  await revealCalendarTools(page);
  await page.getByRole("button", { name: "选择跳转日期", exact: true }).click();
  const date = page.getByRole("dialog", { name: "选择日期", exact: true });
  const year = date.getByRole("combobox", { name: "年份", exact: true });
  await year.click(); await bounds(page);
  const selected = page.locator('.ui-select-menu [aria-selected="true"]');
  expect(await selected.evaluate(node => { const a = node.getBoundingClientRect(), b = node.parentElement!.getBoundingClientRect(); return a.top >= b.top && a.bottom <= b.bottom; })).toBe(true);
  expect(await page.locator('.ui-floating-list').evaluate(node => node.scrollTop)).toBeGreaterThan(500);
  const list = page.locator('.ui-floating-list'), beforeScroll = await list.evaluate(node => node.scrollTop);
  await list.hover(); await page.mouse.wheel(0, 150);
  await expect.poll(() => list.evaluate(node => node.scrollTop)).toBeGreaterThan(beforeScroll + 50);
  await page.mouse.wheel(0, -150);
  await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}-${tone}-years.png`) });
  await page.keyboard.press("Home"); await page.keyboard.press("ArrowDown"); await page.keyboard.press("Enter");
  await expect(date).toBeVisible(); await expect(year).toBeFocused();
  await year.click(); await page.keyboard.press("Escape"); await expect(date).toBeVisible();
  await page.keyboard.press("Escape"); await expect(date).toHaveCount(0);
  expect(errors).toEqual([]);
});

test("timezone free input and action menus work inside the mobile assistant focus scope", async ({ page }, info) => {
  await fixture(page, "dark", "jade", false); await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto("/settings");
  const timezone = page.getByRole("combobox", { name: "所在时区", exact: true });
  await timezone.fill("Asia/T"); await page.getByRole("option", { name: "Asia/Tokyo", exact: true }).click();
  await expect(timezone).toHaveValue("Asia/Tokyo"); await expect(timezone).toBeFocused();
  await timezone.fill("Pacific/Auckland"); await expect(timezone).toHaveValue("Pacific/Auckland");
  await page.goto("/calendar?day=2026-12-10");
  await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  const assistant = page.getByRole("dialog", { name: "AI 调度助手", exact: true });
  await assistant.getByRole("button", { name: "选择对话", exact: true }).click();
  await page.getByRole("button", { name: "重命名 研究安排", exact: true }).click();
  await page.getByLabel("对话标题", { exact: true }).fill("可编辑的标题");
  await expect(page.getByLabel("对话标题", { exact: true })).toBeFocused();
  await page.keyboard.press("ArrowLeft"); await expect(page.getByLabel("对话标题", { exact: true })).toBeFocused();
  await page.keyboard.press("Escape"); await expect(assistant).toBeVisible();
  await assistant.getByRole("button", { name: "添加内容", exact: true }).click();
  await expect(page.getByRole("menu", { name: "添加内容", exact: true })).toBeVisible(); await bounds(page);
  await expect(page.getByRole("menu", { name: "添加内容", exact: true })).toHaveAttribute("data-side", "top");
  await mkdir(output, { recursive: true }); await page.screenshot({ path: path.join(output, `${info.project.name}-assistant.png`) });
  await page.keyboard.press("Escape"); await expect(assistant).toBeVisible();
});

test.describe("accessibility preferences", () => {
test("system accessibility preferences remove blur and movement and strengthen outlines", async ({ page, context }) => {
  await fixture(page, "dark", "gray", false);
  const session = await context.newCDPSession(page);
  await session.send("Emulation.setEmulatedMedia", { features: [
    { name: "prefers-reduced-motion", value: "reduce" },
    { name: "prefers-reduced-transparency", value: "reduce" },
    { name: "prefers-contrast", value: "more" },
  ] });
  await page.goto("/calendar?day=2026-12-10");
  await revealCalendarTools(page);
  await page.getByRole("button", { name: "选择跳转日期", exact: true }).click();
  await page.getByRole("combobox", { name: "月份", exact: true }).click();
  const menu = page.locator('.ui-select-menu');
  await expect(menu).toHaveCSS("backdrop-filter", "none");
  await expect(menu).toHaveCSS("transform", "none");
  // Chromium rounds fractional CSS borders to layout pixels. Check the active
  // authored width as well as the effective width against a 1.5px reference.
  const border = await menu.evaluate(node => {
    const declarations = [...document.styleSheets].flatMap(sheet => [...sheet.cssRules].flatMap(rule =>
      rule instanceof CSSMediaRule && rule.conditionText.includes("prefers-contrast") && matchMedia(rule.conditionText).matches
        ? [...rule.cssRules].filter((child): child is CSSStyleRule => child instanceof CSSStyleRule && node.matches(child.selectorText)).map(child => child.style.getPropertyValue("border")) : []));
    const reference = document.createElement("div"); reference.style.border = "1.5px solid"; document.body.append(reference);
    const expected = getComputedStyle(reference).borderTopWidth; reference.remove();
    return { declared: declarations.at(-1), actual: getComputedStyle(node).borderTopWidth, expected };
  });
  expect(Number.parseFloat(border.declared!)).toBeGreaterThanOrEqual(1.5);
  expect(border.actual).toBe(border.expected);
  expect(await menu.evaluate(node => { const canvas = document.createElement("canvas"), context = canvas.getContext("2d")!; context.fillStyle = getComputedStyle(node).backgroundColor; context.fillRect(0, 0, 1, 1); return context.getImageData(0, 0, 1, 1).data[3]; })).toBe(255);
});
});

test("settings timezone hover keeps scroll position and time fields have one focus ring",async({page})=>{
  await fixture(page,"dark","jade",false);
  await page.goto("/settings");
  const time=page.getByLabel("工作开始",{exact:true});
  await time.focus();
  await expect(time).toHaveCSS("outline-style","none");
  await expect(time.locator("..")).toHaveCSS("outline-style","solid");
  const zone=page.getByRole("combobox",{name:"所在时区",exact:true});
  await zone.click();
  await zone.fill("");
  await expect(zone).toHaveValue("");
  const list=page.locator(".ui-floating-list");
  await expect(list).toBeVisible();
  await zone.press("ArrowDown");
  await zone.press("End");
  await expect(list.getByRole("option").last()).toBeInViewport();
  const top=await list.evaluate(e=>e.scrollTop);
  expect(top).toBeGreaterThan(0);
  const box=(await list.boundingBox())!;
  await page.mouse.move(box.x+50,box.y+32);
  await page.mouse.move(box.x+50,box.y+64,{steps:6});
  expect(await list.evaluate(e=>e.scrollTop)).toBe(top);
  await zone.press("Home");
  await expect(list.getByRole("option").first()).toBeInViewport();
});

test("direct chat keeps messages local to the provider across mode switches", async ({ page }) => {
  await fixture(page, "light", "gray", false);
  const leaks: string[] = [];
  let calls = 0;
  page.on("request", request => {
    if (new URL(request.url()).hostname === "api.chat.csu.edu.cn") return;
    if (/dummy-local-key|local-only-question/.test(JSON.stringify([request.url(), request.headers(), request.postData()]))) {
      leaks.push(request.method());
    }
  });
  await page.route("https://api.chat.csu.edu.cn/**", route => {
    calls++;
    return route.fulfill({ status: 200, contentType: "text/event-stream",
      body: 'data: {"choices":[{"delta":{"content":"模拟回答"}}]}\n\ndata: [DONE]\n\n' });
  });
  await page.goto("/calendar?day=2026-12-10");
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  await button("打开 AI 调度助手").click();
  await button("本机直连").click();
  const key = page.getByLabel("本机 API Key");
  await key.fill("dummy-local-key");
  await button("测试并连接").click();
  await page.getByLabel("直连消息").fill("local-only-question");
  await button("发送").click();
  await expect(page.getByText("模拟回答", { exact: true })).toBeVisible();
  await button("服务器").click();
  await expect(page.getByText("模拟回答", { exact: true })).toHaveCount(0);
  await button("本机直连").click();
  await expect(page.getByText("模拟回答", { exact: true })).toBeVisible();
  await button("清除本机密钥和对话").click();
  await expect(key).toHaveValue("");
  expect(calls).toBe(2);
  expect(leaks).toEqual([]);
});

test("direct chat scheduling keeps credentials local and never retries on server", async ({ page }) => {
  await fixture(page, "light", "gray", false);
  const session = { id:"b1854406-b9fc-44f7-9a07-34367ff7a286", title:"日程验证", updatedAt:"2026-12-10T00:00:00Z" };
  await page.route("**/assistant/sessions", r=>r.fulfill({json:{items:[session]}}));
  const bodies: string[] = [];
  await page.route("**/assistant/sessions/*/messages/stream", r=>{
    bodies.push(r.request().postData() ?? "");
    const frame = { id:session.id, stream:true, body:{messages:[],tools:[{type:"function"}]} };
    return r.fulfill({contentType:"text/event-stream",body:"event: device_request\ndata: "+JSON.stringify(frame)+"\n\n"});
  });
  let tools = 0;
  await page.route("https://api.chat.csu.edu.cn/**",r=>{
    if(r.request().postDataJSON().tools){
      tools++;
      return r.fulfill({status:403,body:""});
    }
    return r.fulfill({contentType:"text/event-stream",body:'data: {"choices":[{"delta":{"content":"OK"}}]}\n\ndata: [DONE]\n\n'});
  });
  await page.goto("/calendar?day=2026-12-10");
  const button = (name:string)=>page.getByRole("button",{name,exact:true});
  await button("打开 AI 调度助手").click();
  await button("本机直连").click();
  await page.getByLabel("本机 API Key").fill("dummy-local-key");
  await button("测试并连接").click();
  await button("开启智能调度").click();
  await page.getByLabel("给调度助手的消息").fill("查询日程");
  await button("发送").click();
  await expect(page.getByRole("dialog").getByText(/403/)).toBeVisible();
  await expect(page.getByLabel("给调度助手的消息")).toHaveValue("查询日程");
  expect(tools).toBe(1);
  expect(bodies).toHaveLength(1);
  expect(bodies[0]).not.toContain("dummy-local-key");
  expect(JSON.parse(bodies[0])).toMatchObject({directProtocol:"openai_compat",input:{text:"查询日程"}});
});
