package schedule

import (
	"context"
	"errors"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/shixu-app/server/internal/api"
	"github.com/shixu-app/server/internal/engine"
	"github.com/shixu-app/server/internal/testutil"
)

func TestPostgresScheduleTenantIsolationAndHalfOpenConflicts(t *testing.T) {
	pool := testutil.Postgres(t)
	s := NewService(pool)
	ctx := context.Background()
	a, b := uuid.New(), uuid.New()
	for _, id := range []uuid.UUID{a, b} {
		if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Test','hash')", id, id.String()+"@example.com"); err != nil {
			t.Fatal(err)
		}
	}
	start := time.Now().UTC().Truncate(time.Hour).Add(24 * time.Hour)
	input := api.CreateScheduleItemRequest{Title: "Private focus", Category: "deep_work", CognitiveLoad: "high", Flexibility: "hard_locked", StartAt: start, EndAt: start.Add(time.Hour)}
	item, err := s.Create(ctx, a, input)
	if err != nil {
		t.Fatal(err)
	}
	if _, err = s.Update(ctx, b, item.ID, api.UpdateScheduleItemRequest{}); !errors.Is(err, ErrNotFound) {
		t.Fatalf("other user's item accessible: %v", err)
	}
	input.StartAt = start.Add(30 * time.Minute)
	input.EndAt = start.Add(90 * time.Minute)
	if _, err = s.Create(ctx, a, input); !errors.Is(err, ErrOverlap) {
		t.Fatalf("overlap should fail: %v", err)
	}
	input.StartAt = start.Add(time.Hour)
	input.EndAt = start.Add(2 * time.Hour)
	if _, err = s.Create(ctx, a, input); err != nil {
		t.Fatalf("adjacent half-open interval rejected: %v", err)
	}
	items, err := s.List(ctx, b, start, start.Add(24*time.Hour), false)
	if err != nil || len(items) != 0 {
		t.Fatal("schedule list leaked another user's records")
	}
	if err = s.Delete(ctx, a, item.ID); err != nil {
		t.Fatal(err)
	}
	items, _ = s.List(ctx, a, start, start.Add(time.Hour), false)
	if len(items) != 0 {
		t.Fatal("delete did not release active interval")
	}
}

func TestPostgresScheduleLocksEmptyCalendarForConcurrentCreates(t *testing.T) {
	pool := testutil.Postgres(t)
	s := NewService(pool)
	ctx := context.Background()
	id := uuid.New()
	pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Test','hash')", id, id.String()+"@example.com")
	start := time.Now().UTC().Add(24 * time.Hour)
	in := api.CreateScheduleItemRequest{Title: "Locked", Category: "deep_work", CognitiveLoad: "high", Flexibility: "hard_locked", StartAt: start, EndAt: start.Add(time.Hour)}
	results := make(chan error, 2)
	var wg sync.WaitGroup
	for range 2 {
		wg.Add(1)
		go func() { defer wg.Done(); _, err := s.Create(ctx, id, in); results <- err }()
	}
	wg.Wait()
	close(results)
	success, conflict := 0, 0
	for err := range results {
		if err == nil {
			success++
		} else if errors.Is(err, ErrOverlap) {
			conflict++
		} else {
			t.Fatal(err)
		}
	}
	if success != 1 || conflict != 1 {
		t.Fatalf("empty calendar lock failed: success=%d conflict=%d", success, conflict)
	}
}

func TestScheduleManagedMeetingCannotBeMovedOrDeleted(t *testing.T) {
	item := api.ScheduleItemDTO{MeetingProposalID: ptr(uuid.New()), Status: "planned"}
	start := time.Now()
	if !managedChange(item, api.UpdateScheduleItemRequest{StartAt: &start}) {
		t.Fatal("managed meeting can be moved")
	}
	status := api.ScheduleStatus(engine.StatusCompleted)
	if managedChange(item, api.UpdateScheduleItemRequest{Status: &status}) {
		t.Fatal("completing own meeting must remain allowed")
	}
}

func ptr[T any](v T) *T { return &v }

// Commit on another connection after the visible list is read, before the
// baseline lookup. The second item is outside the list but inside the baseline.
type baselineEditTracer struct {
	once sync.Once
	edit func()
}

func (tr *baselineEditTracer) TraceQueryStart(ctx context.Context, _ *pgx.Conn, data pgx.TraceQueryStartData) context.Context {
	if strings.HasPrefix(data.SQL, "SELECT timezone FROM users") {
		tr.once.Do(tr.edit)
	}
	return ctx
}
func (*baselineEditTracer) TraceQueryEnd(context.Context, *pgx.Conn, pgx.TraceQueryEndData) {}

func TestListWithBaselineUsesSameSnapshot(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	id := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Test','hash','Asia/Shanghai')", id, id.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	service := NewService(pool)
	from := time.Date(2026, 12, 26, 16, 0, 0, 0, time.UTC)
	for _, h := range []time.Duration{1, 25} {
		start := from.Add(h * time.Hour)
		if _, err := service.Create(ctx, id, api.CreateScheduleItemRequest{Title: "Snapshot", Category: "deep_work", CognitiveLoad: "high", Flexibility: "hard_locked", StartAt: start, EndAt: start.Add(time.Hour)}); err != nil {
			t.Fatal(err)
		}
	}
	_, before, err := service.Baseline(ctx, id, from)
	if err != nil {
		t.Fatal(err)
	}
	cfg := pool.Config()
	cfg.ConnConfig.Tracer = &baselineEditTracer{edit: func() {
		if _, err := pool.Exec(ctx, "UPDATE schedule_items SET title='Edited', updated_at=updated_at+interval '1 second' WHERE user_id=$1", id); err != nil {
			t.Fatal(err)
		}
	}}
	reader, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		t.Fatal(err)
	}
	defer reader.Close()
	result, err := NewService(reader).ListWithBaseline(ctx, id, from, from.Add(24*time.Hour), false)
	if err != nil {
		t.Fatal(err)
	}
	if len(result.Items) != 1 || result.Items[0].Title != "Snapshot" || result.BaselineLocalDay != "2026-12-27" || result.BaselineVersion != before {
		t.Fatalf("inconsistent list: %+v", result)
	}
	_, after, err := service.Baseline(ctx, id, from)
	if err != nil || after == before {
		t.Fatalf("edit not visible after read: %v", err)
	}
}

func TestOvernightMoveRejectsStaleVersionAndKeepsHalfOpenDays(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	id := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Test','hash','Asia/Shanghai')", id, id.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	svc := NewService(pool)
	midnight := time.Date(2027, 1, 30, 16, 0, 0, 0, time.UTC)
	row, err := svc.Create(ctx, id, api.CreateScheduleItemRequest{Title: "Overnight", Category: "deep_work", CognitiveLoad: "high", Flexibility: "flexible", StartAt: midnight.Add(-30 * time.Minute), EndAt: midnight.Add(30 * time.Minute)})
	if err != nil {
		t.Fatal(err)
	}
	checkDay := func(from time.Time, count int) {
		t.Helper()
		result, err := svc.ListWithBaseline(ctx, id, from, from.Add(24*time.Hour), false)
		if err != nil || len(result.Items) != count {
			t.Fatalf("day %v: %v, %v", from, result.Items, err)
		}
		if count == 1 && (result.Items[0].DurationMinutes != 60 || result.Items[0].ID != row.ID) {
			t.Fatalf("wrong item: %+v", result.Items)
		}
	}
	checkDay(midnight.Add(-24*time.Hour), 1)
	checkDay(midnight, 1)
	end := midnight.Add(time.Hour)
	_, err = svc.UpdateIfUnmodified(ctx, id, row.ID, &row.UpdatedAt, api.UpdateScheduleItemRequest{StartAt: &midnight, EndAt: &end})
	if err != nil {
		t.Fatal(err)
	}
	_, err = svc.UpdateIfUnmodified(ctx, id, row.ID, &row.UpdatedAt, api.UpdateScheduleItemRequest{StartAt: &row.StartAt, EndAt: &row.EndAt})
	if !errors.Is(err, ErrStale) {
		t.Fatalf("stale move: %v", err)
	}
	checkDay(midnight.Add(-24*time.Hour), 0)
	checkDay(midnight, 1)
}

func TestFoldInstantsSurviveTimezoneChangeAndIndependentEdit(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash,timezone) VALUES($1,$2,'Test','hash','America/New_York')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	service := NewService(pool)
	var rows []api.ScheduleItemDTO
	for _, offset := range []string{"-04:00", "-05:00"} {
		at, err := time.Parse(time.RFC3339Nano, "2026-11-01T01:15:00.123456"+offset)
		if err != nil {
			t.Fatal(err)
		}
		row, err := service.Create(ctx, user, api.CreateScheduleItemRequest{Title: "Same title", Category: "deep_work", CognitiveLoad: "high", Flexibility: "flexible", StartAt: at, EndAt: at.Add(30 * time.Minute)})
		if err != nil {
			t.Fatal(err)
		}
		if !row.StartAt.Equal(at) {
			t.Fatalf("lost offset: %v vs %v", row.StartAt, at)
		}
		rows = append(rows, row)
	}
	if _, err := pool.Exec(ctx, "UPDATE users SET timezone='Asia/Shanghai' WHERE id=$1", user); err != nil {
		t.Fatal(err)
	}
	title := "Second only"
	if _, err := service.UpdateIfUnmodified(ctx, user, rows[1].ID, &rows[1].UpdatedAt, api.UpdateScheduleItemRequest{Title: &title}); err != nil {
		t.Fatal(err)
	}
	from := time.Date(2026, 10, 31, 16, 0, 0, 0, time.UTC)
	result, err := service.ListWithBaseline(ctx, user, from, from.Add(24*time.Hour), false)
	if err != nil || result.BaselineLocalDay != "2026-11-01" || len(result.Items) != 2 {
		t.Fatalf("results: %+v %v", result, err)
	}
	first, second := result.Items[0], result.Items[1]
	if first.ID != rows[0].ID || second.ID != rows[1].ID || first.Title != rows[0].Title || second.Title != title || second.StartAt.Sub(first.StartAt) != time.Hour || !second.EndAt.Equal(rows[1].EndAt) {
		t.Fatal("the two occurrences were conflated")
	}
}

func TestStaleFocusCompletionCannotReopenCancelledItem(t *testing.T) {
	pool := testutil.Postgres(t)
	ctx := context.Background()
	user := uuid.New()
	if _, err := pool.Exec(ctx, "INSERT INTO users(id,email,display_name,password_hash) VALUES($1,$2,'Test','hash')", user, user.String()+"@example.com"); err != nil {
		t.Fatal(err)
	}
	service := NewService(pool)
	at := time.Now().UTC().Truncate(time.Minute)
	row, err := service.Create(ctx, user, api.CreateScheduleItemRequest{Title: "Focus", Category: "deep_work", CognitiveLoad: "high", Flexibility: "flexible", StartAt: at, EndAt: at.Add(time.Hour)})
	if err != nil {
		t.Fatal(err)
	}
	running, done := api.ScheduleStatus("in_progress"), api.ScheduleStatus("completed")
	active, err := service.UpdateIfUnmodified(ctx, user, row.ID, &row.UpdatedAt, api.UpdateScheduleItemRequest{Status: &running})
	if err != nil {
		t.Fatal(err)
	}
	if err = service.DeleteIfUnmodified(ctx, user, row.ID, &active.UpdatedAt); err != nil {
		t.Fatal(err)
	}
	_, err = service.UpdateIfUnmodified(ctx, user, row.ID, &active.UpdatedAt, api.UpdateScheduleItemRequest{Status: &done})
	if !errors.Is(err, ErrStale) {
		t.Fatalf("expected stale completion, got %v", err)
	}
	current, err := service.Get(ctx, user, row.ID)
	if err != nil || current.Status != "cancelled" {
		t.Fatalf("cancelled item changed: %v, %v", current.Status, err)
	}
}
