// Package review provides read-only, user-scoped summaries of stored activity.
package review

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/db"
)

var (
	ErrTime  = errors.New("invalid review local date range")
	ErrRange = errors.New("review range exceeds 62 calendar days")
)

type Service struct {
	pool *pgxpool.Pool
}

func NewService(pool *pgxpool.Pool) *Service { return &Service{pool: pool} }

func (s *Service) Summary(ctx context.Context, user uuid.UUID, from, to string) (api.ReviewSummaryResponse, error) {
	out := api.ReviewSummaryResponse{}
	first, err := db.ParseLocalDay(from)
	if err != nil || first.Year() < 1 {
		return out, ErrTime
	}
	last, err := db.ParseLocalDay(to)
	if err != nil || last.Year() < 1 || last.Before(first) {
		return out, ErrTime
	}
	if last.After(first.AddDate(0, 0, 61)) {
		return out, ErrRange
	}
	tx, err := s.pool.BeginTx(ctx, pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly})
	if err != nil {
		return out, err
	}
	defer tx.Rollback(ctx)
	var zone string
	if err = tx.QueryRow(ctx, "SELECT timezone FROM users WHERE id=$1", user).Scan(&zone); err != nil {
		return out, err
	}
	loc, err := time.LoadLocation(zone)
	if err != nil || zone == "" {
		zone = "Asia/Shanghai"
		loc, err = time.LoadLocation(zone)
		if err != nil {
			return out, err
		}
	}
	fromUTC := time.Date(first.Year(), first.Month(), first.Day(), 0, 0, 0, 0, loc).UTC()
	toUTC := time.Date(last.Year(), last.Month(), last.Day(), 0, 0, 0, 0, loc).AddDate(0, 0, 1).UTC()
	out = api.ReviewSummaryResponse{From: from, To: to, Timezone: zone,
		Schedule: api.ReviewScheduleSummary{ByCategory: []api.ReviewScheduleCategory{}},
		Energy:   api.ReviewEnergySummary{Daily: []api.ReviewEnergyDailyPoint{}},
		Wearable: api.ReviewWearableSummary{PrimaryWearableSource: "none"},
		Focus:    api.ReviewFocusSummary{Daily: []api.ReviewFocusDailyPoint{}, MinutesByGoalID: map[string]float64{}},
	}
	if err = loadSchedule(ctx, tx, user, fromUTC, toUTC, &out.Schedule); err != nil {
		return api.ReviewSummaryResponse{}, err
	}
	if err = loadEnergy(ctx, tx, user, first, last, &out.Energy); err != nil {
		return api.ReviewSummaryResponse{}, err
	}
	if err = loadRescue(ctx, tx, user, first, last, &out.Rescue); err != nil {
		return api.ReviewSummaryResponse{}, err
	}
	if err = loadWearable(ctx, tx, user, fromUTC, toUTC, &out.Wearable); err != nil {
		return api.ReviewSummaryResponse{}, err
	}
	if err = loadFocus(ctx, tx, user, fromUTC, toUTC, zone, last, &out.Focus); err != nil {
		return api.ReviewSummaryResponse{}, err
	}
	if out.Schedule.TotalPlannedMinutes > 0 && out.Focus.TotalFocusMinutes > 0 {
		ratio := out.Focus.TotalFocusMinutes / float64(out.Schedule.TotalPlannedMinutes)
		out.Focus.AccuracyRatio = &ratio
	}
	if err = tx.Commit(ctx); err != nil {
		return api.ReviewSummaryResponse{}, err
	}
	return out, nil
}

func loadSchedule(ctx context.Context, tx pgx.Tx, user uuid.UUID, from, to time.Time, out *api.ReviewScheduleSummary) error {
	rows, err := tx.Query(ctx, `SELECT category,
		count(*) FILTER (WHERE status <> 'cancelled'),
		count(*) FILTER (WHERE status = 'completed'),
		count(*) FILTER (WHERE status IN ('planned','in_progress')),
		count(*) FILTER (WHERE status = 'cancelled'),
		COALESCE(sum(duration_minutes) FILTER (WHERE status <> 'cancelled'),0),
		COALESCE(sum(duration_minutes) FILTER (WHERE status = 'completed'),0)
		FROM schedule_items WHERE user_id=$1 AND start_at < $3 AND end_at > $2
		GROUP BY category ORDER BY category`, user, from, to)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var category api.ReviewScheduleCategory
		var pending, cancelled, completedMinutes int
		if err = rows.Scan(&category.Category, &category.ItemCount, &category.CompletedCount, &pending, &cancelled, &category.PlannedMinutes, &completedMinutes); err != nil {
			return err
		}
		out.TotalItems += category.ItemCount
		out.CompletedItems += category.CompletedCount
		out.PendingItems += pending
		out.CancelledItems += cancelled
		out.TotalPlannedMinutes += category.PlannedMinutes
		out.CompletedPlannedMinutes += completedMinutes
		if category.ItemCount > 0 {
			out.ByCategory = append(out.ByCategory, category)
		}
	}
	if out.TotalItems > 0 {
		rate := float64(out.CompletedItems) / float64(out.TotalItems)
		out.CompletionRate = &rate
	}
	return rows.Err()
}

func loadEnergy(ctx context.Context, tx pgx.Tx, user uuid.UUID, first, last time.Time, out *api.ReviewEnergySummary) error {
	rows, err := tx.Query(ctx, `SELECT DISTINCT ON (local_day) local_day,score,tier,data_freshness,computed_at
		FROM energy_snapshots WHERE user_id=$1 AND local_day BETWEEN $2 AND $3
		ORDER BY local_day ASC,computed_at DESC,id DESC`, user, first, last)
	if err != nil {
		return err
	}
	defer rows.Close()
	total := 0
	for rows.Next() {
		var day time.Time
		var point api.ReviewEnergyDailyPoint
		if err = rows.Scan(&day, &point.Score, &point.Tier, &point.DataFreshness, &point.ComputedAt); err != nil {
			return err
		}
		point.LocalDay = db.FormatLocalDay(day)
		point.ComputedAt = point.ComputedAt.UTC()
		out.Daily = append(out.Daily, point)
		total += point.Score
		if out.PeakDay == nil || point.Score > out.PeakDay.Score {
			peak := point
			out.PeakDay = &peak
		}
		if out.LowestDay == nil || point.Score < out.LowestDay.Score {
			lowest := point
			out.LowestDay = &lowest
		}
	}
	out.RecordedDays = len(out.Daily)
	if out.RecordedDays > 0 {
		average := float64(total) / float64(out.RecordedDays)
		out.AverageScore = &average
	}
	return rows.Err()
}

func loadRescue(ctx context.Context, tx pgx.Tx, user uuid.UUID, first, last time.Time, out *api.ReviewRescueSummary) error {
	return tx.QueryRow(ctx, `SELECT count(*),
		count(*) FILTER (WHERE status='applied'),
		count(*) FILTER (WHERE status='reverted'),
		count(*) FILTER (WHERE trigger_reason='urgent_task'),
		count(*) FILTER (WHERE trigger_reason='team_meeting_overload'),
		count(*) FILTER (WHERE trigger_reason='wearable_fatigue'),
		count(*) FILTER (WHERE strategy='protect_deadline'),
		count(*) FILTER (WHERE strategy='protect_recovery'),
		count(*) FILTER (WHERE strategy='minimize_changes')
		FROM rescue_snapshots WHERE user_id=$1 AND local_day BETWEEN $2 AND $3`, user, first, last).Scan(
		&out.TotalCount, &out.AppliedCount, &out.RevertedCount,
		&out.ByReason.UrgentTask, &out.ByReason.TeamMeetingOverload, &out.ByReason.WearableFatigue,
		&out.ByStrategy.ProtectDeadline, &out.ByStrategy.ProtectRecovery, &out.ByStrategy.MinimizeChanges)
}

func loadWearable(ctx context.Context, tx pgx.Tx, user uuid.UUID, from, to time.Time, out *api.ReviewWearableSummary) error {
	err := tx.QueryRow(ctx, `SELECT
		max(created_at) FILTER (WHERE source_type IN ('health_connect','ble_gatt')),
		max(recorded_at) FILTER (WHERE source_type IN ('health_connect','ble_gatt')),
		max(created_at) FILTER (WHERE source_type='replay_demo'),
		COALESCE((SELECT source_type FROM biometric_samples
			WHERE user_id=$1 AND source_type IN ('health_connect','ble_gatt')
			ORDER BY created_at DESC,recorded_at DESC,id DESC LIMIT 1),'none'),
		count(*) FILTER (WHERE source_type='health_connect' AND recorded_at >= $2 AND recorded_at < $3),
		count(*) FILTER (WHERE source_type='ble_gatt' AND recorded_at >= $2 AND recorded_at < $3),
		count(*) FILTER (WHERE source_type='replay_demo' AND recorded_at >= $2 AND recorded_at < $3)
		FROM biometric_samples WHERE user_id=$1`, user, from, to).Scan(
		&out.LatestWearableSyncAt, &out.LatestWearableRecordedAt, &out.LatestReplaySeedAt, &out.PrimaryWearableSource,
		&out.PeriodSampleCounts.HealthConnect, &out.PeriodSampleCounts.BLEGATT, &out.PeriodSampleCounts.ReplayDemo)
	if err != nil {
		return err
	}
	for _, target := range []**time.Time{&out.LatestWearableSyncAt, &out.LatestWearableRecordedAt, &out.LatestReplaySeedAt} {
		if *target != nil {
			utc := (*target).UTC()
			*target = &utc
		}
	}
	return nil
}
