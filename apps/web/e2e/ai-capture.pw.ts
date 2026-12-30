import { expect, test, type Page, type TestInfo } from "@playwright/test";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import type { components } from "../src/api/schema";

type Schemas = components["schemas"];
async function openCapture(page:Page, info:TestInfo, theme:"light"|"dark") {
  const errors: string[] = [], writes: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.emulateMedia({ reducedMotion: "reduce", colorScheme: theme });
  const user = { id: "capture-browser-fixture", displayName: "界面验收", email: "fixture@example.com", timezone: "Asia/Shanghai", themeMode: theme, createdAt: "2026-12-01T00:00:00Z", updatedAt: "2026-12-01T00:00:00Z" };
  const drafts: Schemas["CaptureDraft"][] = [{ title: "整理研究提纲", notes: "", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:30:00Z", reminderMinutes: 10, allowOverlap: false, missingFields: ["endAt"], conflicts: [], suggestedAction: "create_direct", energyAdvice: { predictedScore: 72, tier: "steady", dataFreshness: "baseline_only", summary: "仅使用节律基线估算，尚未接入穿戴数据。" } }, { title: "紧急修复发布故障", notes: "", category: "urgent", cognitiveLoad: "high", flexibility: "hard_locked", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:00:00Z", reminderMinutes: 10, allowOverlap: false, missingFields: [], conflicts: [{ itemId: "fixture-meeting", title: "团队评审", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:00:00Z", flexibility: "hard_locked", isHardConflict: true }], suggestedAction: "trigger_rescue", rescuePrefill: { day: "2026-12-07", triggerReason: "urgent_task", urgentTask: { title: "紧急修复发布故障", durationMinutes: 60, cognitiveLoad: "high", deadlineAt: "2026-12-07T10:00:00Z" } } }];
  await page.route("**/api/v1/**", async route => {
    const request = route.request(), url = new URL(request.url()), pathname = url.pathname;
    if (pathname.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "fixture-only", user } });
    if (pathname.endsWith("/capture/parse")) return route.fulfill({ json: { transcript: "界面测试固定输入", drafts, warnings: [] } satisfies Schemas["AICaptureParseResponse"] });
    if (request.method() !== "GET") { if (!pathname.includes("/auth/")) writes.push(pathname); return route.fulfill({ status: 503, json: { detail: "界面测试禁止写入" } }); }
    let body: unknown = {};
    if (pathname.endsWith("/health")) body = { ok: true, dbStatus: "up" };
    else if (pathname.endsWith("/auth/me")) body = user;
    else if (pathname.endsWith("/capture/capabilities")) body = { enabled: true, provider: "gemini", supportsText: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav", "audio/mp4"], maxAttachments: 3, maxImageBytes: 3145728, maxAudioBytes: 3145728, maxAudioSeconds: 60, configSource: "system_default", systemDefaultAvailable: true } satisfies Schemas["AICaptureCapabilitiesResponse"];
    else if (pathname.includes("/assistant/")) body = { items: [] };
    else if (pathname.endsWith("/auth/preferences")) body = { userId: user.id, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false, updatedAt: null };
    else if (pathname.endsWith("/energy/today")) body = { localDay: url.searchParams.get("day")!, timezone: user.timezone, computedAt: "2026-12-06T01:00:00Z", score: 60, tier: "steady", dataFreshness: "baseline_only", drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 30, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "界面测试基线" }, diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [] };
    else if (pathname.endsWith("/schedule/items")) body = { items: [] };
    else if (pathname.endsWith("/rescue/history")) body = { snapshots: [] };
    else if (["/api/v1/goals", "/api/v1/microtasks", "/api/v1/mood/entries"].includes(pathname)) body = { items: [] };
    return route.fulfill({ json: body });
  });
  await page.goto("/calendar?day=2026-12-07");
  await expect(page.getByRole("button", { name: "打开 AI 调度助手", exact: true })).toBeVisible();
  if (info.project.name === "desktop") await page.keyboard.press("Control+Shift+A");
  else await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  await page.getByRole("button", { name: "添加内容", exact: true }).click();
  await page.getByRole("menuitem", { name: "单次快录", exact: true }).click();
  const modal = page.getByRole("dialog", { name: "AI 快速录入", exact: true });
  await expect(modal.getByRole("button", { name: "解析为草稿" })).toBeDisabled();
  await modal.getByLabel("录入内容").fill("明早整理研究提纲，另外安排紧急修复发布故障");
  await modal.getByRole("button", { name: "解析为草稿" }).click();
  await expect(modal.getByLabel("标题", { exact: true }).first()).toHaveValue("整理研究提纲");
  await expect(modal.getByText("请核对自动补齐：结束时间")).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  expect(await modal.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  return {modal,errors,writes};
}

for (const theme of ["light", "dark"] as const) test(`AI capture ${theme}: review, responsive layout and Rescue prefill`, async ({ page }, info) => {
  const {modal,errors,writes}=await openCapture(page,info,theme);
  const output = path.resolve(".impeccable/review"); await mkdir(output, { recursive: true });
  await page.screenshot({ animations: "disabled", path: path.join(output, `capture-${info.project.name}-${theme}.png`) });
  await modal.getByRole("button", { name: "进入救援重排", exact: true }).click();
  const rescue = page.getByRole("dialog", { name: "调整日程安排", exact: true });
  await expect(rescue.getByRole("textbox", { name: "紧急任务", exact: true })).toHaveValue("紧急修复发布故障");
  await expect(rescue.getByRole("combobox", { name: "需要时长", exact: true })).toHaveAttribute("data-value", "60");
  await expect(rescue.getByRole("textbox", { name: "最晚完成时间", exact: true })).toHaveValue("2026-12-07T18:00");
  expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test("capture retries a single unconfirmed row",async({page},info)=>{
  const {modal,errors}=await openCapture(page,info,"light");
  const attempts:{key:string;body:unknown}[]=[];
  await page.route("**/api/v1/schedule/items",route=>{
    const req=route.request();
    if(req.method()!=="POST")return route.fallback();
    attempts.push({key:req.headers()["idempotency-key"],body:req.postDataJSON()});
    if(attempts.length===1)return route.abort("failed");
    return route.fulfill({json:{item:{id:"saved",...req.postDataJSON()}}});
  });
  await modal.getByRole("button",{name:"确认录入 1 项"}).click();
  const retry=modal.getByRole("button",{name:"重试保存第 1 项"});
  await retry.evaluate(el=>el.scrollIntoView({block:"center"}));
  await page.screenshot({path:"../../.appdata/qa/unified/capture-retry-"+info.project.name+".png"});
  if(info.project.name==="mobile")await retry.tap();
  else await retry.press("Enter");
  await expect(modal.getByText("已录入日历")).toBeVisible();
  await expect(retry).toHaveCount(0);
  expect(attempts).toHaveLength(2);
  expect(attempts[0].key).toBeTruthy();
  expect(attempts[1]).toEqual(attempts[0]);
  expect(errors).toEqual([]);
});
