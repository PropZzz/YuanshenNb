import { expect, test } from "@playwright/test";
import { mkdir } from "node:fs/promises";
import path from "node:path";
import type { components } from "../src/api/schema";

type S = components["schemas"];

for (const theme of ["light", "dark"] as const) test(`assistant business loop ${theme}: safe batch, isolated failure and undo receipt recovery`, async ({ page }, info) => {
  const now = new Date().toISOString(), version = "2026-12-06T03:00:00.123456Z";
  const user = { id: "loop-browser-owner", displayName: "业务闭环验收", email: "loop@example.com", timezone: "Asia/Shanghai", themeMode: theme, createdAt: now, updatedAt: now };
  const session: S["AssistantSessionDTO"] = { id: "loop-session", title: "微任务安排与复盘", createdAt: now, updatedAt: now };
  const draft = (title: string, hour: number): S["CaptureDraft"] => ({ title, notes: "", category: "deep_work", cognitiveLoad: "high", flexibility: "flexible", startAt: `2026-12-08T0${hour}:00:00Z`, endAt: `2026-12-08T0${hour + 1}:00:00Z`, reminderMinutes: 10, allowOverlap: false, missingFields: [], conflicts: [], suggestedAction: "create_direct", presentation: { goalId: "loop-goal", goalTitle: "算法复习", attributeTag: "study" } });
  const create = (id: string, title: string, hour: number): S["AssistantActionProposal"] => ({ id, kind: "create_schedule", status: "pending", summary: `${title}，等待确认`, conflicts: [], createDraft: draft(title, hour) });
  const proposals = [create("loop-first", "复习动态规划", 1), create("loop-failure", "整理失败样例", 2), create("loop-last", "完成算法练习", 3), create("loop-conflict", "有冲突需单独核对", 4)];
  const conflict: S["CaptureConflict"] = { itemId: "busy-item", title: "已有会议", startAt: "2026-12-08T04:00:00Z", endAt: "2026-12-08T05:00:00Z", flexibility: "hard_locked", isHardConflict: true };
  proposals[3].conflicts = [conflict]; proposals[3].createDraft!.conflicts = [conflict];
  const rescue: S["AssistantActionProposal"] = { id: "loop-rescue-applied", kind: "apply_rescue", status: "applied", summary: "已执行的恢复缓冲方案", appliedResourceId: "loop-snapshot", conflicts: [] };
  const message = (id: string, actionProposals: S["AssistantActionProposal"][]): S["AssistantMessageDTO"] => ({ id, sessionId: session.id, role: "assistant", content: "已读取目标、微任务与近7天复盘。请核对后确认下列安排。", transcript: "", attachmentsMeta: [], toolTraces: [{ name: "list_planning_backlog", durationMs: 7, summary: "已读取当前用户目标与微任务", ok: true }, { name: "get_review_summary", durationMs: 8, summary: "已读取近7天真实统计", ok: true }], actionProposals, createdAt: now });
  const messages = [message("loop-batch-message", proposals), message("loop-rescue-message", [rescue])];
  const creates: string[] = [], deletes: string[] = [], undoSnapshots: string[] = [], statusAttempts: string[] = [], errors: string[] = [];
  const savedItems: S["ScheduleItemDTO"][] = [];
  let activeWrites = 0, maxActiveWrites = 0, failRevertedMark = true, revertedHistoryReads = 0;
  page.on("pageerror", error => errors.push(error.message));
  await page.emulateMedia({ colorScheme: theme, reducedMotion: "reduce" });
  await page.route("**/api/v1/**", async route => {
    const request = route.request(), url = new URL(request.url()), name = url.pathname, method = request.method();
    if (name.endsWith("/auth/refresh")) return route.fulfill({ json: { accessToken: "loop-fixture-token", user } });
    if (name.endsWith("/auth/ws-ticket")) return route.fulfill({ status: 503, json: { detail: "本地固定数据验收未启用 WebSocket" } });
    if (name.includes("/proposals/") && method === "PATCH") {
      const id = name.split("/").at(-1)!, command = request.postDataJSON() as S["AssistantUpdateProposalRequest"];
      statusAttempts.push(`${id}:${command.status}`);
      if (id === "loop-first" && command.status === "reverted" && failRevertedMark) { proposals[0].status = "reverted"; failRevertedMark = false; return route.fulfill({ status: 503, contentType: "application/problem+json", json: { type: "about:blank", title: "Service Unavailable", status: 503, code: "SERVICE_UNAVAILABLE", detail: "状态已保存但确认响应丢失" } }); }
      const proposal = [...proposals, rescue].find(item => item.id === id)!;
      proposal.status = command.status;
      if (command.appliedResourceId) proposal.appliedResourceId = command.appliedResourceId;
      return route.fulfill({ json: proposal });
    }
    if (name.endsWith("/schedule/items") && method === "POST") {
      expect(request.headers()["x-require-conflict-free"]).toBe("true");
      activeWrites++; maxActiveWrites = Math.max(maxActiveWrites, activeWrites);
      const id = request.headers()["idempotency-key"], body = request.postDataJSON() as S["CreateScheduleItemRequest"];
      creates.push(id);
      await new Promise<void>(resolve => setTimeout(resolve, 60));
      activeWrites--;
      if (id === "loop-failure") return route.fulfill({ status: 409, contentType: "application/problem+json", json: { type: "about:blank", title: "Conflict", status: 409, code: "SCHEDULE_CONFLICT", detail: "此项已被其他日程占用，请重新核对" } });
      const item: S["ScheduleItemDTO"] = { ...body, notes: body.notes ?? "", reminderMinutes: body.reminderMinutes ?? 10, id: `${id}-resource`, userId: user.id, status: "planned", durationMinutes: 60, createdAt: version, updatedAt: version };
      savedItems.push(item);
      return route.fulfill({ status: 201, json: { item, baselineLocalDay: "2026-12-08", baselineVersion: "loop-version" } });
    }
    if (name.includes("/schedule/items/") && method === "DELETE") {
      expect(request.headers()["x-expected-updated-at"]).toBe(version);
      const id = name.split("/").at(-1)!; deletes.push(id);
      savedItems.splice(savedItems.findIndex(item => item.id === id), 1);
      return route.fulfill({ status: 204 });
    }
    if (name.endsWith("/rescue/undo") && method === "POST") {
      const body = request.postDataJSON() as S["RescueUndoRequest"]; undoSnapshots.push(body.snapshotId);
      return route.fulfill({ json: { snapshotId: body.snapshotId, baselineLocalDay: "2026-12-08", baselineVersion: "loop-restored", restoredItems: [] } });
    }
    if (method !== "GET") return route.fulfill({ status: 503, json: { detail: `未预期的写入：${method} ${name}` } });
    let body: unknown = { items: [] };
    if (name.endsWith("/auth/me")) body = user;
    else if (name.endsWith("/health")) body = { ok: true, dbStatus: "up" };
    else if (name.endsWith("/capture/capabilities")) body = { enabled: true, provider: "gemini", supportsText: true, supportsImage: false, supportsAudio: false, supportedAudioMimeTypes: [], configSource: "system_default" };
    else if (name.endsWith("/assistant/sessions")) body = { items: [session] };
    else if (name.endsWith("/assistant/preferences")) body = { schedulingHabits: [], voiceAutoSend: false, updatedAt: now } satisfies S["AssistantPreferencesDTO"];
    else if (name.endsWith("/assistant/providers")) body = { items: [], configSource: "system_default", systemDefaultAvailable: true } satisfies S["AIProviderListResponse"];
    else if (name.endsWith("/messages")) { if (proposals[0].status === "reverted") revertedHistoryReads++; body = { items: messages }; }
    else if (name.endsWith("/schedule/items")) body = { items: savedItems };
    else if (name.endsWith("/rescue/history")) body = { snapshots: [] };
    else if (name.endsWith("/energy/today")) body = { localDay: url.searchParams.get("day"), timezone: user.timezone, computedAt: now, score: 60, tier: "steady", dataFreshness: "baseline_only", drivers: { sleepRecoveryScore: 30, autonomicDeltaScore: 0, circadianScore: 30, cognitiveLoadDrainScore: 0, recoveryBufferBonusScore: 0, summary: "固定数据验收基线" }, diagnostics: { baselineReadyDays: 0 }, hourlyCurve: [], focusShields: [] };
    return route.fulfill({ json: body });
  });
  await page.goto("/calendar?day=2026-12-08");
  await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  const panel = page.getByRole("dialog", { name: "AI 调度助手", exact: true });
  const batch = panel.getByRole("button", { name: "一键确认 3 项无冲突提案", exact: true });
  await expect(batch).toBeVisible();
  expect(creates).toEqual([]);
  await batch.click();
  const first = panel.locator(".assistant-proposal").filter({ hasText: "复习动态规划，等待确认" });
  const failed = panel.locator(".assistant-proposal").filter({ hasText: "整理失败样例，等待确认" });
  const last = panel.locator(".assistant-proposal").filter({ hasText: "完成算法练习，等待确认" });
  await expect(first.getByText("已执行", { exact: true })).toBeVisible();
  await expect(last.getByText("已执行", { exact: true })).toBeVisible();
  await expect(failed.getByRole("alert")).toContainText("此项已被其他日程占用");
  expect(creates).toEqual(["loop-first", "loop-failure", "loop-last"]);
  expect(maxActiveWrites).toBe(1);
  expect(statusAttempts).toEqual(["loop-first:applied", "loop-last:applied"]);
  const output = path.resolve(".impeccable/review"); await mkdir(output, { recursive: true });
  await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-loop-batch-${info.project.name}-${theme}.png`) });
  await first.getByRole("button", { name: "撤销本次执行", exact: true }).click();
  await first.getByRole("button", { name: /确认撤销|确定撤销/, exact: false }).click();
  await expect(first.getByRole("button", { name: "仅重试撤销状态同步", exact: true })).toBeVisible();
  await expect.poll(() => revertedHistoryReads).toBeGreaterThan(0);
  expect(deletes).toEqual(["loop-first-resource"]);
  await first.getByRole("button", { name: "仅重试撤销状态同步", exact: true }).click();
  await expect(first.getByText("已撤销", { exact: true })).toBeVisible();
  expect(deletes).toHaveLength(1);
  await expect(first.getByRole("button", { name: "撤销本次执行", exact: true })).toHaveCount(0);
  const rescueCard = panel.locator(".assistant-proposal").filter({ hasText: rescue.summary });
  await rescueCard.getByRole("button", { name: "撤销本次执行", exact: true }).click();
  await rescueCard.getByRole("button", { name: /确认撤销|确定撤销/, exact: false }).click();
  await expect(rescueCard.getByText("已撤销", { exact: true })).toBeVisible();
  expect(undoSnapshots).toEqual(["loop-snapshot"]);
  await page.screenshot({ animations: "disabled", path: path.join(output, `assistant-loop-undo-${info.project.name}-${theme}.png`) });
  await panel.getByRole("button", { name: "关闭调度助手" }).click();
  await page.getByRole("button", { name: "打开 AI 调度助手", exact: true }).click();
  await expect(panel.locator(".assistant-proposal").filter({ hasText: "复习动态规划，等待确认" }).getByText("已撤销", { exact: true })).toBeVisible();
  expect(deletes).toHaveLength(1); expect(undoSnapshots).toHaveLength(1);
  expect(await panel.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect(errors).toEqual([]);
});
