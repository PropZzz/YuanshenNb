import { expect, test } from "@playwright/test";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import type { components } from "../src/api/schema";

type S = components["schemas"];
for (const theme of ["light", "dark"] as const) test(`AI assistant ${theme}: conversation, explicit confirmation and BYOK`, async ({ page }, info) => {
  const errors: string[] = [], businessWrites: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.emulateMedia({ reducedMotion: "reduce", colorScheme: theme });
  const now = new Date().toISOString();
  const user = { id: "assistant-browser-fixture", displayName: "界面验收", email: "fixture@example.com", timezone: "Asia/Shanghai", themeMode: theme, createdAt: now, updatedAt: now };
  const session = { id: "session-fixture", title: "明天的研究安排", createdAt: now, updatedAt: now } satisfies S["AssistantSessionDTO"];
  const draft: S["CaptureDraft"] = { title: "整理研究提纲", notes: "", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", startAt: "2026-12-07T01:00:00Z", endAt: "2026-12-07T02:30:00Z", reminderMinutes: 10, allowOverlap: false, missingFields: [], conflicts: [], suggestedAction: "create_direct", energyAdvice: { predictedScore: 72, tier: "steady", dataFreshness: "baseline_only", summary: "仅使用已保存的节律基线，尚未接入穿戴数据。" } };
  const proposal: S["AssistantActionProposal"] = { id: "proposal-fixture", kind: "create_schedule", status: "pending", summary: "上午留出 90 分钟整理提纲，避开已占用的会议时段。", conflicts: [], createDraft: draft };
  const message = (id: string, role: "user" | "assistant", content: string): S["AssistantMessageDTO"] => ({ id, sessionId: session.id, role, content, transcript: "", attachmentsMeta: [], toolTraces: [], actionProposals: [], createdAt: now });
  const history: S["AssistantMessageDTO"][] = [message("hello", "assistant", "可以帮你查看精力和日程。告诉我接下来想完成什么。")];
  const provider: S["AIProviderConfigDTO"] = { id: "provider-fixture", name: "我的 Gemini", providerKind: "gemini", baseUrl: "https://generativelanguage.googleapis.com", model: "gemini-2.5-flash", apiKeyMask: "fix****1234", isActive: true, supportsVision: true, supportsAudio: true, asrBaseUrl: "", asrModel: "", asrApiKeyMask: "", createdAt: now, updatedAt: now };
  const providers: S["AIProviderConfigDTO"][] = [provider];
  let preferences: S["AssistantPreferencesDTO"] = { schedulingHabits: [], voiceAutoSend: false, updatedAt: now };
  let savedItem: S["ScheduleItemDTO"] | undefined;
  const reviews: S["AICaptureParseRequest"][] = [];
  await page.route("**/api/v1/**", async route => {
    const request = route.request(), url = new URL(request.url()), name = url.pathname;
    if (name.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "fixture-only", user } });
    if (name.endsWith("/assistant/preferences")) {
      if (request.method() === "PUT") preferences = { ...request.postDataJSON() as S["AssistantPreferencesRequest"], updatedAt: now };
      return route.fulfill({ json: preferences });
    }
    if (name.endsWith(`/assistant/sessions/${session.id}`) && request.method() === "PATCH") {
      session.title = (request.postDataJSON() as S["AssistantRenameSessionRequest"]).title;
      return route.fulfill({ json: session });
    }
    if (name.endsWith("/capture/parse") && request.method() === "POST") {
      const body = request.postDataJSON() as S["AICaptureParseRequest"];
      reviews.push(body);
      return route.fulfill({ json: { drafts: body.previousDrafts, transcript: "", warnings: [] } });
    }
    if (name.endsWith("/assistant/providers/test")) return route.fulfill({ json: { ok: true, latencyMs: 42, resolvedModel: provider.model, errorMessage: "" } satisfies S["AIProviderTestResponse"] });
    if (name.endsWith("/assistant/providers") && request.method() === "POST") {
      const config = request.postDataJSON() as S["AIProviderConfigRequest"];
      expect(config.apiKey).toBe("fixture-new-only-5678");
      const saved: S["AIProviderConfigDTO"] = { ...provider, id:"new-provider-fixture", name:config.name, model:config.model, baseUrl:config.baseUrl, apiKeyMask:"fix****5678", isActive:false };
      providers.push(saved); return route.fulfill({ json:saved });
    }
    if (name.includes("/assistant/providers/") && name.endsWith("/activate")) {
      const activeId = name.split("/").at(-2);
      providers.forEach(item => { item.isActive = item.id === activeId; });
      return route.fulfill({status:204});
    }
    if (name.includes("/proposals/")) { proposal.status = "applied"; proposal.appliedResourceId = request.postDataJSON().appliedResourceId; return route.fulfill({ json: proposal }); }
    if ((name.endsWith("/messages") || name.endsWith("/messages/stream")) && request.method() === "POST") {
      const body = request.postDataJSON() as S["AssistantSendMessageRequest"], u = message("user-turn", "user", body.text ?? "");
      const a = { ...message("assistant-turn", "assistant", "已查看明天的日程与保存的精力信息。上午这段时间比较合适；下面的安排等待你确认。"), actionProposals: [proposal], toolTraces: [{ name: "list_schedules", durationMs: 6, summary: "已读取用户日程", ok: true }, { name: "get_energy_context", durationMs: 4, summary: "使用已保存的节律基线", ok: true }] };
      history.push(u, a);
      const response = { userMessage: u, assistantMessage: a, toolTraces: a.toolTraces, actionProposals: a.actionProposals } satisfies S["AssistantSendMessageResponse"];
      if (name.endsWith("/stream")) return route.fulfill({ contentType: "text/event-stream", body: `event: done\ndata: ${JSON.stringify({ type: "done", payload: { response } } satisfies S["AssistantStreamEvent"])}\n\n` });
      return route.fulfill({ json: response });
    }
    if (name.endsWith("/schedule/items") && request.method() === "POST") {
      businessWrites.push(name); expect(request.headers()["idempotency-key"]).toBe(proposal.id);
      const body = request.postDataJSON() as S["CreateScheduleItemRequest"];
      savedItem = { ...draft, ...body, id: "saved-fixture", userId: user.id, status: "planned", durationMinutes: 90, createdAt: now, updatedAt: now };
      return route.fulfill({ status: 201, json: { item: savedItem } });
    }
    if (request.method() !== "GET") return route.fulfill({ status: 503, json: { detail: "界面测试未启用此操作" } });
    let body: unknown = {};
    if (name.endsWith("/health")) body = { ok: true, dbStatus: "up" };
    else if (name.endsWith("/auth/me")) body = user;
    else if (name.endsWith("/capture/capabilities")) body = { enabled: true, provider: "gemini", supportsText: true, supportsImage: true, supportsAudio: true, supportedAudioMimeTypes: ["audio/wav", "audio/mp4"], maxAttachments: 3, maxImageBytes: 3145728, maxAudioBytes: 3145728, maxAudioSeconds: 60, configSource: "user_profile", activeProfileName: provider.name, activeProfileId: provider.id, systemDefaultAvailable: false } satisfies S["AICaptureCapabilitiesResponse"];
    else if (name.endsWith("/assistant/sessions")) body = { items: [session] };
    else if (name.endsWith("/messages")) body = { items: history };
    else if (name.endsWith("/assistant/providers")) body = { items: providers, systemDefaultAvailable: false, configSource: "user_profile", activeProfileId: providers.find(item => item.isActive)?.id };
    else if (name.endsWith("/energy/today")) body = { localDay: url.searchParams.get("day"), timezone: user.timezone, computedAt: now, score: 60, tier: "steady", dataFreshness: "baseline_only", drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 30, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "界面测试基线" }, diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [] };
    else if (name.endsWith("/schedule/items")) body = { items: savedItem ? [savedItem] : [] };
    else if (name.endsWith("/rescue/history")) body = { snapshots: [] };
    return route.fulfill({ json: body });
  });
  await page.goto("/calendar?day=2026-12-07");
  await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  const modal = page.getByRole("dialog", { name: "AI 调度助手", exact: true });
  if (info.project.name === "desktop") {
    await expect(modal).toHaveAttribute("data-layout", "side");
    await expect(modal).toHaveAttribute("data-mode", "sidebar");
    expect(Math.round((await modal.boundingBox())!.width)).toBe(430);
    expect(await page.locator("body").evaluate(node => getComputedStyle(node).pointerEvents)).toBe("auto");
    await page.locator(".workbench-content").click({ position: { x: 8, y: 180 } });
    await expect(modal).toBeVisible();
  } else await expect(modal).toHaveAttribute("aria-modal", "true");
  await expect(modal.getByText("可以帮你查看精力和日程。告诉我接下来想完成什么。")).toBeVisible();
  await modal.getByRole("button", { name: "选择对话", exact: true }).click();
  await page.getByRole("button", { name: `重命名 ${session.title}`, exact: true }).click();
  await page.getByLabel("对话标题", { exact: true }).fill("周一研究安排");
  await page.getByRole("button", { name: "保存标题", exact: true }).click();
  await expect(page.getByRole("menuitemradio", { name: /周一研究安排/ })).toBeVisible();
  await page.getByRole("menuitemradio", { name: /周一研究安排/ }).click();
  await modal.getByLabel("给调度助手的消息").fill("明早整理研究提纲，请结合精力和日程安排");
  await modal.getByRole("button", { name: "发送", exact: true }).click();
  await expect(modal.getByText(draft.title, { exact: true })).toBeVisible();
  expect(businessWrites).toEqual([]);
  await modal.getByRole("button", { name: "推后 30 分钟", exact: true }).click();
  await expect.poll(() => reviews.length).toBe(1);
  expect(reviews[0].text ?? "").toBe("");
  expect(reviews[0].previousDrafts?.[0].startAt).toBe("2026-12-07T01:30:00.000Z");
  await expect(modal.getByRole("button", { name: "确认执行", exact: true })).toBeEnabled();
  expect(businessWrites).toEqual([]);
  await modal.locator(".assistant-proposal").filter({hasText:proposal.summary}).hover();
  await expect(page.locator(".assistant-calendar-ghost").filter({hasText:draft.title})).toHaveCount(1);
  expect(businessWrites).toEqual([]);
  await modal.getByRole("button", { name: "在日历预览", exact: true }).click();
  await expect(page).toHaveURL(/day=2026-12-07&view=day/);
  const ghost = page.locator(".assistant-calendar-ghost").filter({ hasText: draft.title });
  await expect(ghost).toHaveCount(1);
  await expect(ghost).toHaveCSS("pointer-events", "none");
  expect(await ghost.locator("button,input,textarea,[tabindex]").count()).toBe(0);
  await expect(modal.getByRole("button", { name: "关闭日历预览", exact: true })).toHaveAttribute("aria-pressed", "true");
  expect(businessWrites).toEqual([]);
  await page.evaluate(() => document.fonts.ready);
  const output = path.resolve(".impeccable/review"); await mkdir(output, { recursive: true });
  await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-experience-${info.project.name}-${theme}.png`) });
  expect(await modal.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  if (theme === "light") {
    await page.route("**/schedule/items", route => {
      expect(route.request().headers()["x-require-conflict-free"]).toBe("true");
      return route.fulfill({status:409,json:{type:"about:blank",title:"Conflict",status:409,code:"CONFLICT_SCHEDULE_OVERLAP",detail:"time overlaps an existing schedule"}});
    }, {times:1});
    const confirm = modal.getByRole("button", {name:"确认执行",exact:true});
    await confirm.click();
    await expect(modal.getByRole("alert").filter({hasText:"本次没有新建日程"})).toBeVisible();
    await expect(confirm).toBeDisabled();
    await expect(ghost).toHaveCount(0);
    await page.screenshot({animations:"disabled",path:path.resolve("../../.appdata/qa/unified/assistant-conflict-"+info.project.name+".png")});
    await modal.getByRole("button",{name:"重新核对时段"}).click();
    await expect(confirm).toBeEnabled();
    expect(businessWrites).toHaveLength(0);
  }
  await modal.getByRole("button", { name: "确认执行", exact: true }).click();
  await expect(modal.getByText("已执行", { exact: true })).toBeVisible();
  await expect(page.locator(".assistant-calendar-ghost")).toHaveCount(0);
  expect(businessWrites).toHaveLength(1);
  await modal.getByRole("button", { name: "在日历中查看", exact: true }).click();
  await expect(page).toHaveURL(/day=2026-12-07&view=day/);
  await expect(page.locator('.map-event[data-item-id="saved-fixture"]')).toHaveClass(/assistant-item-highlight/);
  await expect(page.locator('.map-event[data-item-id="saved-fixture"]')).not.toHaveClass(/assistant-item-highlight/, { timeout: 5_000 });
  expect(businessWrites).toHaveLength(1);
  if (info.project.name === "desktop") {
    await modal.getByRole("button", { name: "切换宽屏" }).click();
    await expect(modal).toHaveAttribute("data-mode", "wide");
    await expect.poll(async () => Math.round((await modal.boundingBox())!.width)).toBe(760);
    await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-experience-wide-${theme}.png`) });
    await modal.getByRole("button", { name: "切换侧栏" }).click();
  }
  await modal.getByRole("button", { name: "AI API 设置" }).click();
  await expect(page.getByRole("menuitemradio", { name: /我的 Gemini/ })).toHaveAttribute("aria-checked", "true");
  await expect(page.getByRole("dialog", { name: "AI 助手设置", exact: true })).toHaveCount(0);
  await page.getByRole("menuitem", { name: "管理全部 API 与习惯设置…", exact: true }).click();
  const settings = page.getByRole("dialog", { name: "AI 助手设置", exact: true });
  await settings.getByText("排程偏好",{exact:true}).click();
  const habits = settings.getByRole("region", { name: "我的排程习惯" });
  await habits.getByRole("button", { name: "午休 12:30–14:00 不排会", exact: true }).click();
  await habits.getByRole("checkbox", { name: /语音录完自动发送/ }).check();
  await habits.getByRole("button", { name: "保存排程偏好", exact: true }).click();
  await expect.poll(() => preferences.voiceAutoSend).toBe(true);
  expect(preferences.schedulingHabits).toEqual(["午休 12:30–14:00 不排会"]);
  await expect(settings.getByText(provider.apiKeyMask, { exact: false })).toBeVisible();
  await settings.getByRole("button", { name: "测试 我的 Gemini", exact: true }).click();
  await expect(settings.getByText(/连接成功 · 42 ms/)).toBeVisible();
  await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-experience-api-list-${info.project.name}-${theme}.png`) });
  expect(await settings.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
  await settings.getByRole("button", { name: "编辑 我的 Gemini", exact: true }).click();
  await expect(settings.getByLabel("服务密钥（API Key）", { exact: true })).toHaveValue("");
  await settings.getByLabel("服务密钥（API Key）", { exact: true }).fill("fixture-transient-only");
  await settings.getByRole("button", { name: "显示 服务密钥（API Key）", exact: true }).click();
  await expect(settings.getByLabel("服务密钥（API Key）", { exact: true })).toHaveAttribute("type", "text");
  await settings.getByRole("button", { name: "隐藏 服务密钥（API Key）", exact: true }).click();
  await settings.getByLabel("服务密钥（API Key）", { exact: true }).fill("");
  await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-experience-api-edit-${info.project.name}-${theme}.png`) });
  expect(await settings.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
  await settings.getByRole("button", {name:"取消编辑",exact:true}).click();
  await settings.getByRole("button", {name:"添加模型配置",exact:true}).click();
  await settings.getByLabel("配置名称", {exact:true}).fill("回归 Gemini");
  await settings.getByLabel("服务密钥（API Key）", {exact:true}).fill("fixture-new-only-5678");
  await settings.getByRole("button", {name:"保存配置",exact:true}).click();
  await expect(settings.getByText("fix****5678",{exact:false})).toBeVisible();
  await expect(settings.getByLabel("服务密钥（API Key）",{exact:true})).toHaveCount(0);
  expect(await settings.textContent()).not.toContain("fixture-new-only-5678");
  await settings.getByRole("button", {name:"测试 回归 Gemini",exact:true}).click();
  await expect(settings.getByText(/连接成功 · 42 ms/)).toBeVisible();
  const added = settings.getByRole("list",{name:"已保存模型配置"}).locator("li").filter({hasText:"回归 Gemini"});
  await added.getByRole("button",{name:"启用",exact:true}).click();
  await expect(added.getByText("使用中",{exact:true})).toBeVisible();
  await settings.getByRole("button", { name: "关闭", exact: true }).click();
  await expect(settings).toBeHidden();
  await expect(modal.getByRole("button", { name: "AI API 设置" })).toBeFocused();
  await modal.getByRole("button", { name: "AI API 设置" }).click();
  await expect(page.getByRole("menuitemradio", { name: /回归 Gemini/ })).toHaveAttribute("aria-checked", "true");
  await page.getByRole("menuitemradio", { name: /我的 Gemini/ }).click();
  await expect(page.getByRole("menu", { name: "AI API 设置" })).toHaveCount(0);
  expect(providers.find(item => item.id === provider.id)?.isActive).toBe(true);
  await modal.getByRole("button", { name: "关闭调度助手" }).click();
  await expect(modal).toBeHidden();
  await expect(page.getByRole("button", { name: "打开 AI 调度助手", exact: true })).toBeFocused();
  expect(errors).toEqual([]);
});

test("AI assistant cold start tests then activates a provider in two steps", async ({ page }, info) => {
  const now = new Date().toISOString();
  const user = { id: "cold-start-owner", displayName: "首次体验", email: "cold@example.com", timezone: "Asia/Shanghai", themeMode: "light", createdAt: now, updatedAt: now };
  let saved: S["AIProviderConfigDTO"] | undefined, tested = false;
  const errors: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  await page.emulateMedia({ reducedMotion: "reduce", colorScheme: "light" });
  await page.route("**/api/v1/**", async route => {
    const request = route.request(), url = new URL(request.url()), name = url.pathname;
    if (name.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "cold-fixture", user } });
    if (name.endsWith("/auth/me")) return route.fulfill({ json: user });
    if (name.endsWith("/assistant/preferences")) return route.fulfill({ json: { schedulingHabits: [], voiceAutoSend: false, updatedAt: now } satisfies S["AssistantPreferencesDTO"] });
    if (name.endsWith("/assistant/providers/test")) {
      const body = request.postDataJSON() as S["AIProviderTestRequest"];
      expect(body.config?.apiKey).toBe("fixture-cold-only-5678");
      expect(body.config?.model).toBe("deepseek-chat");
      tested = true;
      return route.fulfill({ json: { ok: true, latencyMs: 42, resolvedModel: "deepseek-chat", errorMessage: "" } satisfies S["AIProviderTestResponse"] });
    }
    if (name.endsWith("/assistant/providers") && request.method() === "POST") {
      expect(tested).toBe(true);
      const body = request.postDataJSON() as S["AIProviderConfigRequest"];
      expect(body.activate).toBe(true);
      saved = { id: "cold-provider", name: body.name, providerKind: body.providerKind, baseUrl: body.baseUrl, model: body.model, isActive: true, supportsVision: false, supportsAudio: false, apiKeyMask: "fix****5678", asrBaseUrl: "", asrModel: "", asrApiKeyMask: "", createdAt: now, updatedAt: now };
      return route.fulfill({ json: saved });
    }
    if (name.endsWith("/assistant/providers")) return route.fulfill({ json: { items: saved ? [saved] : [], configSource: saved ? "user_profile" : "none", systemDefaultAvailable: false, ...(saved ? { activeProfileId: saved.id } : {}) } });
    if (name.endsWith("/capture/capabilities")) return route.fulfill({ json: { enabled: !!saved, provider: saved ? "openai_compat" : "disabled", configSource: saved ? "user_profile" : "none", supportsText: !!saved, supportsImage: false, supportsAudio: false, supportedAudioMimeTypes: [], maxAttachments: 3, maxImageBytes: 3145728, maxAudioBytes: 3145728, maxAudioSeconds: 60, systemDefaultAvailable: false, ...(saved ? { activeProfileName: saved.name, activeProfileId: saved.id } : {}) } satisfies S["AICaptureCapabilitiesResponse"] });
    if (name.endsWith("/assistant/sessions")) return route.fulfill({ json: { items: [] } });
    if (name.endsWith("/schedule/items")) return route.fulfill({ json: { items: [] } });
    if (name.endsWith("/rescue/history")) return route.fulfill({ json: { snapshots: [] } });
    if (name.endsWith("/energy/today")) return route.fulfill({ json: { localDay: url.searchParams.get("day"), timezone: user.timezone, computedAt: now, score: 60, tier: "steady", dataFreshness: "baseline_only", diagnostics: { baselineReadyDays: 0 }, drivers: { summary: "测试基线" }, hourlyCurve: [], focusShields: [] } });
    return route.fulfill({ json: {} });
  });
  await page.goto("/calendar?day=2026-12-07");
  await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  const setup = page.getByRole("region", { name: "两步开启调度助手" });
  await expect(setup).toBeVisible();
  await expect(setup.getByText("高级选项", { exact: true })).toBeVisible();
  await expect(setup.getByRole("button", { name: "配置 AI API", exact: true })).toBeHidden();
  await setup.getByRole("button", { name: "DeepSeek", exact: true }).click();
  await setup.getByLabel("API Key", { exact: true }).fill("fixture-cold-only-5678");
  const output = path.resolve(".impeccable/review"); await mkdir(output, { recursive: true });
  await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-experience-cold-${info.project.name}.png`) });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await setup.getByRole("button", { name: "测试并启用", exact: true }).click();
  await expect(setup).toHaveCount(0);
  expect(saved?.isActive).toBe(true);
  expect(await page.locator("body").textContent()).not.toContain("fixture-cold-only-5678");
  expect(errors).toEqual([]);
});
