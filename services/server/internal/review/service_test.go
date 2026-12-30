package review

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/testutil"
)

func TestSummaryRejectsInvalidLocalDateRangeBeforeQuerying(t *testing.T) {
	for _, tc := range []struct {
		name, from, to string
		want           error
	}{
		{"missing from", "", "2026-12-04", ErrTime},
		{"missing to", "2026-12-04", "", ErrTime},
		{"non padded month", "2026-1-01", "2026-01-02", ErrTime},
		{"non padded day", "2026-01-1", "2026-01-02", ErrTime},
		{"impossible date", "2026-02-29", "2026-03-01", ErrTime},
		{"year zero", "0000-01-01", "0000-01-02", ErrTime},
		{"timestamp instead of date", "2026-01-01T00:00:00Z", "2026-01-02", ErrTime},
		{"reversed", "2026-12-04", "2026-12-03", ErrTime},
		{"63 calendar days", "2026-10-01", "2026-12-02", ErrRange},
	} {
		t.Run(tc.name, func(t *testing.T) {
			_, err := NewService(nil).Summary(context.Background(), uuid.New(), tc.from, tc.to)
			if !errors.Is(err, tc.want) {
				t.Fatalf("Summary(%q,%q) error = %v, want %v", tc.from, tc.to, err, tc.want)
			}
		})
	}
}

func reviewUser(t *testing.T, pool *pgxpool.Pool, zone string) uuid.UUID {
	t.Helper()
	id := uuid.New()
	if _, err := pool.Exec(context.Background(), "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Review','hash',$3)", id, id.String()+"@example.com", zone); err != nil {
		t.Fatal(err)
	}
	return id
}

func TestPostgresSummaryEmptyPeriodKeepsMetricsNullAndAccepts62CalendarDays(t *testing.T) {
	pool := testutil.Postgres(t)
	user := reviewUser(t, pool, "America/New_York")
	// This inclusive 62-day range spans the 25-hour DST transition day.
	out, err := NewService(pool).Summary(context.Background(), user, "2026-10-01", "2026-12-01")
	if err != nil {
		t.Fatal(err)
	}
	if out.From != "2026-10-01" || out.To != "2026-12-01" || out.Timezone != "America/New_York" {
		t.Fatalf("range metadata does not reflect user-local dates: %+v", out)
	}
	if out.Schedule.TotalItems != 0 || out.Schedule.CompletionRate != nil || out.Schedule.ByCategory == nil || len(out.Schedule.ByCategory) != 0 {
		t.Fatalf("empty schedule must use null rate and an empty category array: %+v", out.Schedule)
	}
	if out.Energy.Daily == nil || len(out.Energy.Daily) != 0 || out.Energy.RecordedDays != 0 || out.Energy.AverageScore != nil || out.Energy.PeakDay != nil || out.Energy.LowestDay != nil {
		t.Fatalf("empty energy must not synthesize snapshots or scores: %+v", out.Energy)
	}
	if out.Wearable.LatestWearableSyncAt != nil || out.Wearable.LatestWearableRecordedAt != nil || out.Wearable.LatestReplaySeedAt != nil || out.Wearable.PrimaryWearableSource != "none" {
		t.Fatalf("empty period must not invent wearable activity: %+v", out.Wearable)
	}
}

func utc(year int, month time.Month, day, hour, minute int) time.Time {
	return time.Date(year, month, day, hour, minute, 0, 0, time.UTC)
}

func addSchedule(t *testing.T, pool *pgxpool.Pool, user uuid.UUID, category, status string, start, end time.Time) {
	t.Helper()
	if _, err := pool.Exec(context.Background(), "INSERT INTO schedule_items(user_id,title,category,status,start_at,end_at) VALUES($1,'Review task',$2,$3,$4,$5)", user, category, status, start, end); err != nil {
		t.Fatal(err)
	}
}

func TestPostgresSummaryCountsOwnedOverlappingSchedulesAndFullPlannedMinutes(t *testing.T) {
	pool := testutil.Postgres(t)
	user := reviewUser(t, pool, "America/New_York")
	other := reviewUser(t, pool, "America/New_York")
	for _, id := range []uuid.UUID{user, other} {
		addSchedule(t, pool, id, "deep_work", "completed", utc(2026, 11, 1, 3, 0), utc(2026, 11, 1, 5, 0))
		addSchedule(t, pool, id, "meeting", "planned", utc(2026, 11, 1, 10, 0), utc(2026, 11, 1, 11, 0))
		addSchedule(t, pool, id, "deep_work", "in_progress", utc(2026, 11, 1, 12, 0), utc(2026, 11, 1, 12, 30))
		addSchedule(t, pool, id, "urgent", "cancelled", utc(2026, 11, 1, 13, 0), utc(2026, 11, 1, 14, 0))
		addSchedule(t, pool, id, "routine", "completed", utc(2026, 11, 2, 4, 30), utc(2026, 11, 2, 5, 30))
		// Half-open boundaries: these touch the period but do not overlap it.
		addSchedule(t, pool, id, "urgent", "planned", utc(2026, 11, 1, 3, 0), utc(2026, 11, 1, 4, 0))
		addSchedule(t, pool, id, "urgent", "planned", utc(2026, 11, 2, 5, 0), utc(2026, 11, 2, 6, 0))
	}
	out, err := NewService(pool).Summary(context.Background(), user, "2026-11-01", "2026-11-01")
	if err != nil {
		t.Fatal(err)
	}
	s := out.Schedule
	if s.TotalItems != 4 || s.CompletedItems != 2 || s.PendingItems != 2 || s.CancelledItems != 1 || s.CompletionRate == nil || *s.CompletionRate != 0.5 || s.TotalPlannedMinutes != 270 || s.CompletedPlannedMinutes != 180 {
		t.Fatalf("wrong owned schedule aggregation or DST interval: %+v", s)
	}
	if len(s.ByCategory) != 3 || s.ByCategory[0].Category != "deep_work" || s.ByCategory[0].ItemCount != 2 || s.ByCategory[0].CompletedCount != 1 || s.ByCategory[0].PlannedMinutes != 150 || s.ByCategory[1].Category != "meeting" || s.ByCategory[2].Category != "routine" {
		t.Fatalf("categories must exclude cancelled items and retain full planned duration: %+v", s.ByCategory)
	}
}

func TestPostgresSummaryEnergyUsesLatestOwnedSnapshotWithoutFillingMissingDays(t *testing.T) {
	pool := testutil.Postgres(t)
	user := reviewUser(t, pool, "Asia/Shanghai")
	other := reviewUser(t, pool, "Asia/Shanghai")
	for _, row := range []struct {
		user       uuid.UUID
		day        string
		score      int
		freshness  string
		computedAt time.Time
	}{
		{user, "2026-11-01", 95, "live_wearable", utc(2026, 11, 1, 1, 0)},
		{user, "2026-11-01", 70, "replay_demo", utc(2026, 11, 1, 2, 0)},
		{user, "2026-11-03", 30, "baseline_only", utc(2026, 11, 3, 1, 0)},
		{user, "2026-10-31", 100, "live_wearable", utc(2026, 10, 31, 1, 0)},
		{user, "2026-11-04", 100, "live_wearable", utc(2026, 11, 4, 1, 0)},
		{other, "2026-11-02", 100, "live_wearable", utc(2026, 11, 2, 1, 0)},
	} {
		if _, err := pool.Exec(context.Background(), `INSERT INTO energy_snapshots(user_id,local_day,score,tier,data_freshness,computed_at,hourly_curve) VALUES($1,$2,$3,'steady',$4,$5,'[]')`, row.user, row.day, row.score, row.freshness, row.computedAt); err != nil {
			t.Fatal(err)
		}
	}
	out, err := NewService(pool).Summary(context.Background(), user, "2026-11-01", "2026-11-03")
	if err != nil {
		t.Fatal(err)
	}
	e := out.Energy
	if e.RecordedDays != 2 || len(e.Daily) != 2 || e.AverageScore == nil || *e.AverageScore != 50 {
		t.Fatalf("energy must average only the latest snapshot per recorded local day: %+v", e)
	}
	if e.Daily[0].LocalDay != "2026-11-01" || e.Daily[0].Score != 70 || e.Daily[0].DataFreshness != "replay_demo" || e.Daily[0].ComputedAt != utc(2026, 11, 1, 2, 0) || e.Daily[1].LocalDay != "2026-11-03" {
		t.Fatalf("energy snapshot order, latest value, freshness, or UTC time lost: %+v", e.Daily)
	}
	if e.PeakDay == nil || e.PeakDay.LocalDay != "2026-11-01" || e.LowestDay == nil || e.LowestDay.LocalDay != "2026-11-03" {
		t.Fatalf("wrong peak or lowest recorded day: %+v", e)
	}
}

func TestPostgresSummaryIncludesAllOwnedRescueAuditsInPeriod(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := reviewUser(t, pool, "UTC"), reviewUser(t, pool, "UTC")
	reasons := []string{"urgent_task", "team_meeting_overload", "wearable_fatigue"}
	strategies := []string{"protect_deadline", "protect_recovery", "minimize_changes"}
	for _, id := range []uuid.UUID{user, other} {
		for i := 0; i < 14; i++ {
			day, status := "2026-11-01", "applied"
			if i%3 == 0 {
				status = "reverted"
			}
			if i == 12 {
				day = "2026-10-31"
			} else if i == 13 {
				day = "2026-11-02"
			}
			if _, err := pool.Exec(context.Background(), `INSERT INTO rescue_snapshots(user_id,local_day,baseline_version,option_hash,strategy,trigger_reason,before_items,after_items,status) VALUES($1,$2,'baseline','option',$3,$4,'[]','[]',$5)`, id, day, strategies[i%3], reasons[i%3], status); err != nil {
				t.Fatal(err)
			}
		}
	}
	out, err := NewService(pool).Summary(context.Background(), user, "2026-11-01", "2026-11-01")
	if err != nil {
		t.Fatal(err)
	}
	r := out.Rescue
	if r.TotalCount != 12 || r.AppliedCount != 8 || r.RevertedCount != 4 || r.ByReason.UrgentTask != 4 || r.ByReason.TeamMeetingOverload != 4 || r.ByReason.WearableFatigue != 4 || r.ByStrategy.ProtectDeadline != 4 || r.ByStrategy.ProtectRecovery != 4 || r.ByStrategy.MinimizeChanges != 4 {
		t.Fatalf("review must aggregate the full owned audit period, including reverted snapshots: %+v", r)
	}
}

func addSample(t *testing.T, pool *pgxpool.Pool, user uuid.UUID, source string, recorded, created time.Time) {
	t.Helper()
	if _, err := pool.Exec(context.Background(), `INSERT INTO biometric_samples(user_id,source_type,metric_type,recorded_at,created_at,numeric_value,unit,external_id) VALUES($1,$2,'heart_rate',$3,$4,65,'bpm',$5)`, user, source, recorded, created, uuid.NewString()); err != nil {
		t.Fatal(err)
	}
}

func TestPostgresSummarySeparatesGenuineSyncFromReplayAndCountsRecordedDSTPeriod(t *testing.T) {
	pool := testutil.Postgres(t)
	user, other := reviewUser(t, pool, "America/New_York"), reviewUser(t, pool, "UTC")
	for _, id := range []uuid.UUID{user, other} {
		addSample(t, pool, id, "health_connect", utc(2026, 11, 1, 4, 0), utc(2026, 11, 5, 1, 0))
		addSample(t, pool, id, "ble_gatt", utc(2026, 11, 2, 4, 59), utc(2026, 11, 4, 1, 0))
		addSample(t, pool, id, "replay_demo", utc(2026, 11, 1, 12, 0), utc(2026, 11, 6, 1, 0))
		// Written later than sampling, but outside this recorded-at period.
		addSample(t, pool, id, "health_connect", utc(2026, 11, 1, 3, 59), utc(2026, 11, 2, 1, 0))
		addSample(t, pool, id, "health_connect", utc(2026, 11, 2, 5, 0), utc(2026, 11, 3, 1, 0))
		addSample(t, pool, id, "ble_gatt", utc(2026, 11, 3, 1, 0), utc(2026, 11, 4, 1, 0))
	}
	addSample(t, pool, other, "ble_gatt", utc(2030, 1, 1, 0, 0), utc(2030, 1, 1, 0, 0))
	out, err := NewService(pool).Summary(context.Background(), user, "2026-11-01", "2026-11-01")
	if err != nil {
		t.Fatal(err)
	}
	w := out.Wearable
	if w.LatestWearableSyncAt == nil || *w.LatestWearableSyncAt != utc(2026, 11, 5, 1, 0) || w.LatestWearableRecordedAt == nil || *w.LatestWearableRecordedAt != utc(2026, 11, 3, 1, 0) || w.LatestReplaySeedAt == nil || *w.LatestReplaySeedAt != utc(2026, 11, 6, 1, 0) || w.PrimaryWearableSource != "health_connect" {
		t.Fatalf("replay or foreign user polluted all-history genuine sync diagnostics: %+v", w)
	}
	if w.PeriodSampleCounts.HealthConnect != 1 || w.PeriodSampleCounts.BLEGATT != 1 || w.PeriodSampleCounts.ReplayDemo != 1 {
		t.Fatalf("sample counts must use the 25-hour local day and recorded_at, not created_at: %+v", w.PeriodSampleCounts)
	}
}

func TestPostgresSummarySpringDSTAndTimezoneFallback(t *testing.T) {
	pool := testutil.Postgres(t)
	for _, zone := range []string{"America/New_York", "", "Invalid/Timezone"} {
		t.Run(zone, func(t *testing.T) {
			user := reviewUser(t, pool, zone)
			start, end := utc(2026, 3, 8, 5, 0), utc(2026, 3, 9, 4, 0)
			wantZone := "America/New_York"
			if zone != wantZone {
				wantZone = "Asia/Shanghai"
				start, end = utc(2026, 3, 7, 16, 0), utc(2026, 3, 8, 16, 0)
			}
			addSample(t, pool, user, "replay_demo", start.Add(-time.Second), start)
			addSample(t, pool, user, "replay_demo", start, start)
			addSample(t, pool, user, "replay_demo", end.Add(-time.Second), end)
			addSample(t, pool, user, "replay_demo", end, end)
			out, err := NewService(pool).Summary(context.Background(), user, "2026-03-08", "2026-03-08")
			if err != nil {
				t.Fatal(err)
			}
			if out.Timezone != wantZone || out.Wearable.PeriodSampleCounts.ReplayDemo != 2 || out.Wearable.PrimaryWearableSource != "none" || out.Wearable.LatestWearableSyncAt != nil || out.Wearable.LatestWearableRecordedAt != nil || out.Wearable.LatestReplaySeedAt == nil {
				t.Fatalf("spring day, timezone fallback, or replay-only source semantics failed: %+v", out)
			}
		})
	}
}

func TestPostgresSummaryPrimaryWearableSourceUsesDeterministicLatestWrite(t *testing.T) {
	pool := testutil.Postgres(t)
	user := reviewUser(t, pool, "UTC")
	for _, row := range []struct{ id, source string }{
		{"00000000-0000-0000-0000-000000000001", "health_connect"},
		{"00000000-0000-0000-0000-000000000002", "ble_gatt"},
	} {
		if _, err := pool.Exec(context.Background(), `INSERT INTO biometric_samples(id,user_id,source_type,metric_type,recorded_at,created_at,numeric_value,unit,external_id) VALUES($1,$2,$3,'heart_rate',$4,$4,65,'bpm',$5)`, row.id, user, row.source, utc(2026, 11, 1, 12, 0), row.id); err != nil {
			t.Fatal(err)
		}
	}
	out, err := NewService(pool).Summary(context.Background(), user, "2026-11-01", "2026-11-01")
	if err != nil {
		t.Fatal(err)
	}
	if out.Wearable.PrimaryWearableSource != "ble_gatt" {
		t.Fatalf("equal created_at and recorded_at must use id DESC deterministically: %+v", out.Wearable)
	}
}

func TestPostgresReviewMidnightGap(t *testing.T) {
	pool := testutil.Postgres(t)
	user := reviewUser(t, pool, "America/Sao_Paulo")
	addSchedule(t, pool, user, "routine", "completed", utc(2018, 11, 4, 2, 10), utc(2018, 11, 4, 2, 40))
	addSchedule(t, pool, user, "routine", "planned", utc(2018, 11, 5, 1, 10), utc(2018, 11, 5, 1, 40))
	out, err := NewService(pool).Summary(t.Context(), user, "2018-11-04", "2018-11-04")
	if err != nil || out.Schedule.TotalItems != 1 || out.Schedule.PendingItems != 1 {
		t.Fatalf("incorrect daily totals %v %+v", err, out.Schedule)
	}
}
