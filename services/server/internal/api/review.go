package api

import (
	"context"
	"time"

	"github.com/danielgtaylor/huma/v2"
)

type ReviewSummaryInput struct {
	From string `query:"from" required:"true" format:"date" pattern:"^[0-9]{4}-[0-9]{2}-[0-9]{2}$" doc:"用户本地起始日期 YYYY-MM-DD；闭区间最多 62 个自然日"`
	To   string `query:"to" required:"true" format:"date" pattern:"^[0-9]{4}-[0-9]{2}-[0-9]{2}$" doc:"用户本地结束日期 YYYY-MM-DD（含当日），不得早于 from"`
}

type ReviewSummaryOutput struct {
	Body ReviewSummaryResponse
}

type ReviewHandlers interface {
	GetReviewSummary(context.Context, *ReviewSummaryInput) (*ReviewSummaryOutput, error)
}

type ReviewSummaryResponse struct {
	From     string                `json:"from" format:"date"`
	To       string                `json:"to" format:"date"`
	Timezone string                `json:"timezone" doc:"解释日期边界的用户 IANA 时区；无效或缺失时回退 Asia/Shanghai"`
	Schedule ReviewScheduleSummary `json:"schedule"`
	Energy   ReviewEnergySummary   `json:"energy"`
	Rescue   ReviewRescueSummary   `json:"rescue"`
	Wearable ReviewWearableSummary `json:"wearable"`
	Focus    ReviewFocusSummary    `json:"focus"`
}

type ReviewFocusSummary struct {
	TotalFocusMinutes float64                 `json:"totalFocusMinutes" minimum:"0" doc:"Measured seconds / 60 for segments whose startedAt local date is in the requested period; no rounding"`
	SessionCount      int                     `json:"sessionCount" minimum:"0"`
	StreakDays        int                     `json:"streakDays" minimum:"0" doc:"Consecutive local startedAt dates ending at to, using full prior history; zero if to has no segment"`
	AccuracyRatio     *float64                `json:"accuracyRatio" nullable:"true" minimum:"0" doc:"Period totalFocusMinutes / schedule.totalPlannedMinutes when both are positive; otherwise null"`
	Daily             []ReviewFocusDailyPoint `json:"daily" doc:"Real local startedAt dates only, ascending; complete segments belong to their start date even across midnight"`
	MinutesByGoalID   map[string]float64      `json:"minutesByGoalId" doc:"Requested period's measured seconds / 60 grouped by non-null goalId; empty object without linked records"`
}

type ReviewFocusDailyPoint struct {
	LocalDay     string  `json:"localDay" format:"date"`
	FocusMinutes float64 `json:"focusMinutes" minimum:"0"`
	SessionCount int     `json:"sessionCount" minimum:"1"`
}

type ReviewScheduleSummary struct {
	TotalItems              int                      `json:"totalItems" minimum:"0" doc:"与周期相交且非 cancelled 的日程条数；跨边界日程只计一次"`
	CompletedItems          int                      `json:"completedItems" minimum:"0"`
	PendingItems            int                      `json:"pendingItems" minimum:"0" doc:"planned 与 in_progress 条数之和"`
	CancelledItems          int                      `json:"cancelledItems" minimum:"0" doc:"与周期相交的 cancelled 条数，不计入 totalItems 与时长"`
	CompletionRate          *float64                 `json:"completionRate" nullable:"true" minimum:"0" maximum:"1" doc:"completedItems / totalItems，0..1 浮点占比；无有效日程时为 null"`
	TotalPlannedMinutes     int                      `json:"totalPlannedMinutes" minimum:"0" doc:"相交非取消日程的完整 duration_minutes 之和，不按周期边界裁剪"`
	CompletedPlannedMinutes int                      `json:"completedPlannedMinutes" minimum:"0" doc:"相交已完成日程的完整 duration_minutes 之和，不按周期边界裁剪"`
	ByCategory              []ReviewScheduleCategory `json:"byCategory" doc:"仅含相交非取消日程中存在的类别，按 category 排序；plannedMinutes 使用完整日程时长"`
}

type ReviewScheduleCategory struct {
	Category       ScheduleCategory `json:"category"`
	ItemCount      int              `json:"itemCount" minimum:"0"`
	CompletedCount int              `json:"completedCount" minimum:"0"`
	PlannedMinutes int              `json:"plannedMinutes" minimum:"0"`
}

type ReviewEnergyDailyPoint struct {
	LocalDay      string        `json:"localDay" format:"date"`
	Score         int           `json:"score" minimum:"0" maximum:"100"`
	Tier          EnergyTier    `json:"tier"`
	DataFreshness DataFreshness `json:"dataFreshness"`
	ComputedAt    time.Time     `json:"computedAt" format:"date-time" doc:"已存快照的 UTC 计算时间"`
}

type ReviewEnergySummary struct {
	Daily        []ReviewEnergyDailyPoint `json:"daily" doc:"按本地日期升序，每日仅取 computed_at 最新的已存快照；不重算、不补造缺失日期"`
	RecordedDays int                      `json:"recordedDays" minimum:"0"`
	AverageScore *float64                 `json:"averageScore" nullable:"true" minimum:"0" maximum:"100" doc:"daily 分数的算术均值；无记录时为 null"`
	PeakDay      *ReviewEnergyDailyPoint  `json:"peakDay" doc:"最高分已存日期，平分时取最早日期；无记录时为 null"`
	LowestDay    *ReviewEnergyDailyPoint  `json:"lowestDay" doc:"最低分已存日期，平分时取最早日期；无记录时为 null"`
}

// Huma supports nullable scalar pointers through tags; object pointers need an
// explicit JSON Schema union so generated clients also preserve honest nulls.
func (ReviewEnergySummary) TransformSchema(_ huma.Registry, s *huma.Schema) *huma.Schema {
	for _, name := range []string{"peakDay", "lowestDay"} {
		field := s.Properties[name]
		s.Properties[name] = &huma.Schema{Description: field.Description, AnyOf: []*huma.Schema{{Ref: field.Ref}, {Type: "null"}}}
	}
	return s
}

type ReviewRescueSummary struct {
	TotalCount    int                    `json:"totalCount" minimum:"0"`
	AppliedCount  int                    `json:"appliedCount" minimum:"0"`
	RevertedCount int                    `json:"revertedCount" minimum:"0"`
	ByReason      ReviewRescueByReason   `json:"byReason" doc:"周期全部快照按触发原因分组，包含 applied 与 reverted"`
	ByStrategy    ReviewRescueByStrategy `json:"byStrategy" doc:"周期全部快照按采纳策略分组，包含 applied 与 reverted"`
}

type ReviewRescueByReason struct {
	UrgentTask          int `json:"urgent_task" minimum:"0"`
	TeamMeetingOverload int `json:"team_meeting_overload" minimum:"0"`
	WearableFatigue     int `json:"wearable_fatigue" minimum:"0"`
}

type ReviewRescueByStrategy struct {
	ProtectDeadline int `json:"protect_deadline" minimum:"0"`
	ProtectRecovery int `json:"protect_recovery" minimum:"0"`
	MinimizeChanges int `json:"minimize_changes" minimum:"0"`
}

type ReviewWearableSummary struct {
	LatestWearableSyncAt     *time.Time                 `json:"latestWearableSyncAt" nullable:"true" format:"date-time" doc:"全历史真实 health_connect/ble_gatt 的 MAX(created_at)，UTC；不含 replay_demo；无记录为 null"`
	LatestWearableRecordedAt *time.Time                 `json:"latestWearableRecordedAt" nullable:"true" format:"date-time" doc:"全历史真实 health_connect/ble_gatt 的 MAX(recorded_at)，UTC；无记录为 null"`
	LatestReplaySeedAt       *time.Time                 `json:"latestReplaySeedAt" nullable:"true" format:"date-time" doc:"全历史 replay_demo 样本的 MAX(created_at)（最近回放写入时间），UTC；无记录为 null"`
	PrimaryWearableSource    string                     `json:"primaryWearableSource" enum:"health_connect,ble_gatt,none" doc:"全历史真实样本按 created_at DESC、recorded_at DESC、id DESC 排序的首条来源；无真实样本为 none"`
	PeriodSampleCounts       ReviewWearableSampleCounts `json:"periodSampleCounts" doc:"按 recorded_at 落在用户本地周期换算的 UTC 半开区间内计数，不按 created_at"`
}

type ReviewWearableSampleCounts struct {
	HealthConnect int `json:"health_connect" minimum:"0"`
	BLEGATT       int `json:"ble_gatt" minimum:"0"`
	ReplayDemo    int `json:"replay_demo" minimum:"0"`
}
