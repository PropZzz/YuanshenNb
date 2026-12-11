import type { ApiComponents } from "@/api/client";
import { dayRange, localDate, localDateTimeToISO, localTime, shiftDay } from "@/lib/datetime";
import { GUEST_PREVIEW_USER, useAuthStore } from "@/stores/auth-store";

export const GUEST_SAMPLE_LABEL = "游客预览演示样本";
export const GUEST_PLAN_LABEL = "游客演示方案 · 非服务端实时求解";
export const GUEST_WORKSPACE_ID = "guest-workspace";

// Authored samples only. No energy inference, conflict solving or scheduling runs here.
const curveSamples: ReadonlyArray<readonly [number, ApiComponents["EnergyTier"]]> = [
  [38, "strained"], [35, "strained"], [32, "strained"], [30, "strained"],
  [34, "strained"], [42, "strained"], [55, "steady"], [68, "steady"],
  [78, "peak"], [86, "peak"], [89, "peak"], [80, "peak"],
  [65, "steady"], [58, "steady"], [66, "steady"], [79, "peak"],
  [82, "peak"], [73, "steady"], [64, "steady"], [58, "steady"],
  [52, "steady"], [46, "strained"], [41, "strained"], [38, "strained"],
];
const reviewSamples: ReadonlyArray<readonly [number, ApiComponents["EnergyTier"], number]> = [
  [72, "steady", 24], [78, "peak", 24], [68, "steady", 24], [82, "peak", 24],
  [76, "peak", 24], [72, "steady", 24], [86, "peak", 24],
];

export function guestSampleContext() {
  const user = useAuthStore.getState().user ?? GUEST_PREVIEW_USER;
  const day = localDate(new Date(), user.timezone);
  const at = (time: string, onDay = day) => localDateTimeToISO(`${onDay}T${time}`, user.timezone);
  return { user, day, at, timestamp: at("00:00") };
}

export function guestGoals(): ApiComponents["GoalDTO"][] {
  const { user, day, timestamp } = guestSampleContext();
  return [{ id: "99999999-0000-4000-8000-000000000001", userId: user.id, title: "演示 · 准备周末阅读", description: `${GUEST_SAMPLE_LABEL}，登录正式账号后可创建自己的目标。`, deadline: shiftDay(day, 7), priority: "P2", steps: [{ id: "sample-step-1", title: "演示 · 选一本书", completed: true }, { id: "sample-step-2", title: "演示 · 整理阅读笔记", completed: false }], createdAt: timestamp, updatedAt: timestamp }];
}

export function guestFocusSessions(): ApiComponents["FocusSessionDTO"][] {
  const { user, day, at, timestamp } = guestSampleContext();
  return [0, -1, -3].map((offset, index) => ({ id: `77777777-0000-4000-8000-00000000000${index + 1}`, userId: user.id, scheduleItemId: null, goalId: guestGoals()[0].id, title: "演示 · 安静阅读", mode: "countdown", startedAt: at("07:00", shiftDay(day, offset)), endedAt: at("07:25", shiftDay(day, offset)), durationSeconds: 1500, completedTask: true, createdAt: timestamp }));
}

export function guestPreferences(): ApiComponents["UserPreferencesDTO"] {
  return { userId: guestSampleContext().user.id, autoStartScheduledFocus: true, focusLeadNoticeMinutes: 5, defaultFocusMinutes: 25, shortBreakMinutes: 5, longBreakMinutes: 15, longBreakInterval: 4, autoStartNextFocus: false, quietDuringFocus: false, browserNotificationsEnabled: false, updatedAt: null };
}

export function guestMicrotasks(): ApiComponents["MicrotaskDTO"][] {
  const { user, at, timestamp } = guestSampleContext();
  const common = { userId: user.id, description: `${GUEST_SAMPLE_LABEL}，仅供浏览，不会排入真实日历。`, durationMinutes: 5, priority: "P2" as const, cognitiveLoad: "low" as const, tags: ["演示"], completed: false, completedAt: null, archived: false, createdAt: timestamp, updatedAt: timestamp };
  return [
    { ...common, id: "99999999-0000-4000-8000-000000000002", goalId: guestGoals()[0].id, title: "演示 · 整理阅读清单" },
    { ...common, id: "99999999-0000-4000-8000-000000000003", goalId: null, title: "演示 · 清理桌面", priority: "P1", durationMinutes: 10 },
    { ...common, id: "99999999-0000-4000-8000-000000000004", goalId: null, title: "演示 · 已归档的小事", completed: true, completedAt: at("08:00"), archived: true },
  ];
}

export function guestMoodEntries(): ApiComponents["MoodEntryDTO"][] {
  const { user, at } = guestSampleContext();
  return [
    { id: "99999999-0000-4000-8000-000000000005", userId: user.id, emotion: "Focused", kind: "checkin", note: `${GUEST_SAMPLE_LABEL}：准备投入一段安静的阅读。主观记录不影响精力分数。`, recordedAt: at("09:00"), createdAt: at("09:00") },
    { id: "99999999-0000-4000-8000-000000000006", userId: user.id, emotion: "Serene", kind: "breathing", note: `${GUEST_SAMPLE_LABEL}：五分钟呼吸练习完成记录。`, recordedAt: at("08:00"), createdAt: at("08:00") },
  ];
}

export function guestEnergy(onDay?: string): ApiComponents["EnergyTodayResponse"] {
  const { user, day: today, at, timestamp } = guestSampleContext();
  const day = onDay ?? today;
  const range = dayRange(day, user.timezone);
  // Timestamp projection preserves 23/25-hour DST days; scores remain fixed samples.
  const hourlyCurve: ApiComponents["HourlyEnergyPoint"][] = [];
  for (let ms = Date.parse(range.from); ms < Date.parse(range.to); ms += 3_600_000) {
    const [score, tier] = curveSamples[Number(localTime(ms, user.timezone).slice(0, 2))];
    hourlyCurve.push({ hourStartAt: new Date(ms).toISOString(), score, tier });
  }
  return {
    localDay: day, timezone: user.timezone, computedAt: timestamp, score: 86, tier: "peak", dataFreshness: "replay_demo",
    drivers: {
      sleepRecoveryScore: 34, autonomicDeltaScore: 10, circadianScore: 28,
      cognitiveLoadDrainScore: 6, recoveryBufferBonusScore: 4,
      summary: `${GUEST_SAMPLE_LABEL}，登录后同步真实穿戴与服务端节律。以下曲线与分数为固定演示，不代表你的身体状态。`,
    },
    hourlyCurve,
    focusShields: [
      { startAt: at("09:00", day), endAt: at("10:30", day), avgScore: 87, source: "preferred_window" },
      { startAt: at("15:00", day), endAt: at("16:00", day), avgScore: 80, source: "auto_peak" },
    ],
    diagnostics: { primarySource: "replay_demo", baselineReadyDays: 0 },
  };
}

export function guestEnergyProfile(): ApiComponents["EnergyProfileDTO"] {
  const { user, timestamp } = guestSampleContext();
  return { userId: user.id, workStartMinute: 540, workEndMinute: 1080, chronotype: "balanced", minRecoveryBufferMin: 15,
    preferredFocusWindows: [{ startMinute: 540, endMinute: 630 }, { startMinute: 900, endMinute: 960 }], updatedAt: timestamp };
}

export function guestSchedules(): ApiComponents["ScheduleItemDTO"][] {
  const { user, at, timestamp } = guestSampleContext();
  const templates = [
    { title: "演示 · 深度专注", category: "deep_work", cognitiveLoad: "high", flexibility: "focus_shield", start: "09:00", end: "10:30", durationMinutes: 90 },
    { title: "演示 · 团队协作会议", category: "meeting", cognitiveLoad: "medium", flexibility: "hard_locked", start: "11:00", end: "12:00", durationMinutes: 60 },
    { title: "演示 · 午间恢复", category: "recovery", cognitiveLoad: "low", flexibility: "flexible", start: "12:00", end: "12:15", durationMinutes: 15 },
    { title: "演示 · 梳理明日计划", category: "routine", cognitiveLoad: "low", flexibility: "flexible", start: "17:00", end: "18:00", durationMinutes: 60 },
  ] as const;
  return templates.map(({ start, end, ...template }, index) => ({
    ...template, id: `guest-item-${index + 1}`, userId: user.id,
    startAt: at(start), endAt: at(end), notes: `${GUEST_SAMPLE_LABEL} · 可查看详情与编辑表单，登录正式账号后可保存。`,
    status: "planned", reminderMinutes: 10, createdAt: timestamp, updatedAt: timestamp,
    ...(template.category === "meeting" ? { workspaceId: GUEST_WORKSPACE_ID, meetingProposalId: "guest-meeting" } : {}),
  }));
}

export function guestReviewSummary(from: string, to: string): ApiComponents["ReviewSummaryResponse"] {
  const { user, day, at, timestamp } = guestSampleContext();
  // One fixed trailing-week sample set, never re-anchored to the requested period.
  const samples = reviewSamples.map(([score, tier, replaySampleCount], index) => {
    const localDay = shiftDay(day, index - reviewSamples.length + 1);
    return { point: { localDay, score, tier, dataFreshness: "replay_demo" as const, computedAt: localDay === day ? timestamp : at("23:00", localDay) }, replaySampleCount };
  }).filter(sample => sample.point.localDay >= from && sample.point.localDay <= to);
  const daily: ApiComponents["ReviewEnergyDailyPoint"][] = samples.map(sample => sample.point);
  // Every existing authored guest schedule is within the current local day.
  const schedules = from <= day && day <= to ? guestSchedules() : [];
  const items = schedules.filter(item => item.status !== "cancelled"), completed = items.filter(item => item.status === "completed");
  const categories = new Map<ApiComponents["ScheduleCategory"], ApiComponents["ReviewScheduleCategory"]>();
  const focusSessions = guestFocusSessions().filter(session => { const localDay = localDate(session.startedAt, user.timezone); return localDay >= from && localDay <= to; });
  const totalFocusMinutes = focusSessions.reduce((sum, session) => sum + session.durationSeconds, 0) / 60;
  const focusDaily = focusSessions.map(session => ({ localDay: localDate(session.startedAt, user.timezone), focusMinutes: session.durationSeconds / 60, sessionCount: 1 })).sort((a, b) => a.localDay.localeCompare(b.localDay));
  const recordedDays = new Set(guestFocusSessions().map(session => localDate(session.startedAt, user.timezone)));
  let streakDays = 0;
  while (recordedDays.has(shiftDay(to, -streakDays))) streakDays++;
  const totalPlannedMinutes = items.reduce((sum, item) => sum + item.durationMinutes, 0);
  for (const item of items) {
    const category = categories.get(item.category) ?? { category: item.category, itemCount: 0, completedCount: 0, plannedMinutes: 0 };
    category.itemCount++; category.plannedMinutes += item.durationMinutes;
    if (item.status === "completed") category.completedCount++;
    categories.set(item.category, category);
  }
  return {
    from, to, timezone: user.timezone,
    focus: { totalFocusMinutes, sessionCount: focusSessions.length, streakDays, accuracyRatio: totalPlannedMinutes > 0 && totalFocusMinutes > 0 ? totalFocusMinutes / totalPlannedMinutes : null, daily: focusDaily, minutesByGoalId: totalFocusMinutes > 0 ? { [guestGoals()[0].id]: totalFocusMinutes } : {} },
    schedule: {
      totalItems: items.length, completedItems: completed.length, pendingItems: items.length - completed.length,
      cancelledItems: schedules.length - items.length, completionRate: items.length ? completed.length / items.length : null,
      totalPlannedMinutes: items.reduce((sum, item) => sum + item.durationMinutes, 0), completedPlannedMinutes: completed.reduce((sum, item) => sum + item.durationMinutes, 0),
      byCategory: [...categories.values()].sort((a, b) => a.category.localeCompare(b.category)),
    },
    energy: {
      daily, recordedDays: daily.length, averageScore: daily.length ? daily.reduce((sum, point) => sum + point.score, 0) / daily.length : null,
      peakDay: daily.reduce<ApiComponents["ReviewEnergyDailyPoint"] | null>((peak, point) => !peak || point.score > peak.score ? point : peak, null),
      lowestDay: daily.reduce<ApiComponents["ReviewEnergyDailyPoint"] | null>((lowest, point) => !lowest || point.score < lowest.score ? point : lowest, null),
    },
    // Guest rescue history is empty; no audit events are fabricated for the chart.
    rescue: { totalCount: 0, appliedCount: 0, revertedCount: 0, byReason: { urgent_task: 0, team_meeting_overload: 0, wearable_fatigue: 0 }, byStrategy: { protect_deadline: 0, protect_recovery: 0, minimize_changes: 0 } },
    wearable: {
      latestWearableSyncAt: null, latestWearableRecordedAt: null, latestReplaySeedAt: timestamp, primaryWearableSource: "none",
      periodSampleCounts: { health_connect: 0, ble_gatt: 0, replay_demo: samples.reduce((sum, sample) => sum + sample.replaySampleCount, 0) },
    },
  };
}

export function guestWorkspace(): ApiComponents["WorkspaceDTO"] {
  const { user, timestamp } = guestSampleContext();
  return { id: GUEST_WORKSPACE_ID, name: "游客预览 · 演示工作区", description: `${GUEST_SAMPLE_LABEL} · 三档共享边界展示，无真实团队数据。`,
    inviteCode: "DEMO-READONLY", ownerId: user.id, myRole: "owner", myPrivacyLevel: "busy_only", memberCount: 3, createdAt: timestamp, updatedAt: timestamp };
}

export function guestMembers(): ApiComponents["WorkspaceMemberDTO"][] {
  const { user, timestamp } = guestSampleContext();
  const templates: Pick<ApiComponents["WorkspaceMemberDTO"], "userId" | "displayName" | "privacyLevel" | "role">[] = [
    { userId: user.id, displayName: "游客预览", privacyLevel: "busy_only", role: "owner" },
    { userId: "guest-member-energy", displayName: "演示成员 · 小林", privacyLevel: "energy_tier", role: "member" },
    { userId: "guest-member-title", displayName: "演示成员 · 小周", privacyLevel: "full_title", role: "member" },
  ];
  return templates.map(member => ({ ...member, workspaceId: GUEST_WORKSPACE_ID, timezone: user.timezone, joinedAt: timestamp }));
}

export function guestAvailability(from: string, to: string): ApiComponents["WorkspaceAvailabilityResponse"] {
  const { user, day, at } = guestSampleContext();
  const inRange = (start: string, end: string) => Date.parse(start) < Date.parse(to) && Date.parse(end) > Date.parse(from);
  const slots: ApiComponents["AvailabilitySlot"][] = [
    { startAt: at("09:00"), endAt: at("10:30"), kind: "focus_shield" },
    { startAt: at("11:00"), endAt: at("12:00"), kind: "busy" },
  ];
  const buckets = guestEnergy(day).hourlyCurve.map(point => ({ hourStartAt: point.hourStartAt, tier: point.tier }))
    .filter(point => inRange(point.hourStartAt, new Date(Date.parse(point.hourStartAt) + 3_600_000).toISOString()));
  return { workspaceId: GUEST_WORKSPACE_ID, from, to, members: guestMembers().map(member => ({
    userId: member.userId, displayName: member.displayName, timezone: user.timezone, privacyLevel: member.privacyLevel,
    workStartMinute: 540, workEndMinute: 1080,
    slots: slots.filter(slot => inRange(slot.startAt, slot.endAt)).map(slot => ({
      ...slot, kind: member.privacyLevel === "busy_only" ? "busy" : slot.kind,
      ...(member.privacyLevel === "full_title" ? { title: slot.kind === "busy" ? "演示 · 团队协作会议" : "演示 · 深度专注" } : {}),
    })),
    ...(member.privacyLevel !== "busy_only" ? { energyBuckets: buckets } : {}),
  })) };
}

export function guestMeetings(): ApiComponents["MeetingProposalDTO"][] {
  const { user, at, timestamp } = guestSampleContext();
  return [{ id: "guest-meeting", workspaceId: GUEST_WORKSPACE_ID, organizerId: user.id,
    title: "演示 · 团队协作会议", description: GUEST_SAMPLE_LABEL, cognitiveLoad: "medium", durationMinutes: 60,
    status: "confirmed", confirmedStartAt: at("11:00"), confirmedEndAt: at("12:00"), createdAt: timestamp, updatedAt: timestamp,
    participants: guestMembers().map(member => ({ userId: member.userId, displayName: member.displayName, required: true, responseStatus: "pending" })),
  }];
}

export function guestMeetingRecommendations(): ApiComponents["RecommendMeetingResponse"] {
  const { at } = guestSampleContext();
  const samples = [{ start: "13:00", end: "14:00", score: 88 }, { start: "14:00", end: "15:00", score: 83 }, { start: "16:00", end: "17:00", score: 78 }];
  return { blockingDiagnostics: [], recommendations: samples.map((sample, index) => ({
    rank: index + 1, score: sample.score, startAt: at(sample.start), endAt: at(sample.end), summary: `${GUEST_PLAN_LABEL}。固定示例仅用于比较界面，不依据输入重新求解。`,
    breakdown: { compactnessScore: 16, earlinessScore: 12, energyMatchScore: 30, focusShieldScore: 30, optionalAttendanceRatio: 1 },
    explanationTags: [{ code: "guest_sample", label: GUEST_SAMPLE_LABEL, tone: "neutral" }],
    affectedMembers: guestMembers().map(member => ({ userId: member.userId, displayName: member.displayName, required: true, breaksFocusShield: false, causesContinuousOverload: false,
      ...(member.privacyLevel !== "busy_only" ? { energyTier: "steady" as const } : {}),
    })),
  })) };
}

export function guestRescueOptions(day: string): ApiComponents["RescueOptionsResponse"] {
  const { at } = guestSampleContext();
  const strategies = ["protect_deadline", "protect_recovery", "minimize_changes"] as const;
  return { day, baselineVersion: "guest-preview-static", options: strategies.map((strategy, index) => ({
    strategy, feasible: true, movedCount: 1, deferredCount: 0, overdueRiskCount: 0, recoveryMinutes: [15, 30, 15][index], optionHash: `guest-preview-${strategy}`,
    summary: `${GUEST_PLAN_LABEL}。固定示例仅用于预览幽灵时间轴，确认操作不会保存。`,
    diffItems: [{ itemId: "guest-item-4", title: "演示 · 梳理明日计划", category: "routine", cognitiveLoad: "low", flexibility: "flexible", op: "move",
      beforeStartAt: at("17:00", day), beforeEndAt: at("18:00", day), afterStartAt: at(["16:00", "16:15", "16:30"][index], day), afterEndAt: at(["17:00", "17:15", "17:30"][index], day),
      reasonCode: "guest_static_example", reasonLabel: GUEST_PLAN_LABEL }],
  })) };
}
