import type { ApiComponents } from "@/api/client";

export function emptyReviewSummary(from = "2026-11-16", to = "2026-11-22"): ApiComponents["ReviewSummaryResponse"] {
  return {
    from, to, timezone: "Asia/Shanghai",
    schedule: { totalItems: 0, completedItems: 0, pendingItems: 0, cancelledItems: 0, completionRate: null, totalPlannedMinutes: 0, completedPlannedMinutes: 0, byCategory: [] },
    energy: { daily: [], recordedDays: 0, averageScore: null, peakDay: null, lowestDay: null },
    rescue: { totalCount: 0, appliedCount: 0, revertedCount: 0, byReason: { urgent_task: 0, team_meeting_overload: 0, wearable_fatigue: 0 }, byStrategy: { protect_deadline: 0, protect_recovery: 0, minimize_changes: 0 } },
    wearable: { latestWearableSyncAt: null, latestWearableRecordedAt: null, latestReplaySeedAt: null, primaryWearableSource: "none", periodSampleCounts: { health_connect: 0, ble_gatt: 0, replay_demo: 0 } },
    focus: { totalFocusMinutes: 0, sessionCount: 0, streakDays: 0, accuracyRatio: null, daily: [], minutesByGoalId: {} },
  };
}
